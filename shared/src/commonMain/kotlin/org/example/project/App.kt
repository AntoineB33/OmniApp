package org.example.project

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContentPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.math.abs
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.example.project.scheduler.domain.AlarmDomain
import org.example.project.scheduler.domain.ChronoDomain
import org.example.project.scheduler.domain.CalendarLockDomain
import org.example.project.scheduler.domain.CalendarNotifications
import org.example.project.scheduler.ui.CalendarGoTo
import org.example.project.scheduler.ui.LocalCalendarGoTo
import org.example.project.ui.EditMenuItem
import org.example.project.ui.LocalTaskIdentityRow
import org.example.project.ui.TaskIdentityRow
import org.example.project.scheduler.domain.TaskPathsDomain
import org.example.project.scheduler.model.ChronoEntry
import org.example.project.scheduler.domain.CalendarElements
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.RestrictivePeriod
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.TimerDomain
import org.example.project.scheduler.domain.TreeConstraints
import org.example.project.scheduler.engine.AppSchedulerHost
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.AlarmEntry
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.CellListId
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.ScreenBreak
import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.domain.PeriodKindConfig
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.SchedulerStore
import org.example.project.scheduler.persistence.ActiveSessionStore
import org.example.project.scheduler.persistence.DeviceSleepGapStore
import org.example.project.scheduler.persistence.DeclaredAwayStore
import org.example.project.scheduler.persistence.SleepScanCheckpointStore
import org.example.project.scheduler.persistence.SyncMetaStore
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.persistence.WindowPlacement
import org.example.project.scheduler.persistence.WindowPlacementStore
import org.example.project.scheduler.debug.TimeLink
import org.example.project.scheduler.debug.startTimeLink
import org.example.project.scheduler.persistence.createDefaultSchedulerStore
import org.example.project.scheduler.platform.Diagnostics
import org.example.project.scheduler.platform.currentDeviceKind
import org.example.project.scheduler.platform.deviceLockedIntervals
import org.example.project.scheduler.platform.GlobalHotkeys
import org.example.project.scheduler.platform.GlobalShortcut
import org.example.project.scheduler.platform.ShortcutBinding
import org.example.project.scheduler.platform.installGlobalHotkeys
import org.example.project.scheduler.platform.installPauseCuePushBridge
import org.example.project.scheduler.platform.installPlatformActivityListener
import org.example.project.scheduler.platform.localPauseCueDeliveryPlatform
import org.example.project.scheduler.platform.ringAlarmPlatform
import org.example.project.scheduler.platform.scheduleLocalPauseCuePlatform
import org.example.project.scheduler.sync.RemoteSnapshotClient
import org.example.project.scheduler.sync.SchedulerSyncEngine
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.ui.calendarDragPointer
import org.example.project.ui.undoRedoIntentFor
import org.example.project.ui.CustomMenuButton
import org.example.project.ui.CustomMenuButtons
import org.example.project.ui.LocalMenuButtonHost
import org.example.project.ui.MenuButtonHost
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import org.example.project.scheduler.state.defaultSubtreePriorities
import org.example.project.scheduler.state.projectDefaultSubtree
import org.example.project.scheduler.state.selectionHolding
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.ExternalKeys
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.PriorityWeightWindow
import org.example.project.scheduler.ui.RelativePriorityWindow
import org.example.project.scheduler.ui.OnlineWindow
import org.example.project.scheduler.ui.syncStatusLabel
import org.example.project.scheduler.ui.TaskSchedulerScreen
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.scheduler.ui.TaskEditWindow
import org.example.project.scheduler.ui.DeepCopyWindow
import org.example.project.scheduler.platform.writeSystemClipboardText
import org.example.project.time.AppClock
import org.example.project.time.SimAppClock
import org.example.project.time.SystemAppClock
import org.example.project.ui.AlarmWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import org.example.project.ui.LocalHeadObstacle
import org.example.project.ui.REMINDER_EDIT_FRAME_ID
import org.example.project.ui.windowInstanceId
import org.example.project.ui.WindowInstance
import org.example.project.ui.WindowCopy
import org.example.project.ui.LocalWindowInstance
import org.example.project.ui.ObjectWindowKey
import org.example.project.ui.ALARM_DEFAULTS_FRAME_ID
import org.example.project.ui.CATEGORY_EDIT_FRAME_ID
import org.example.project.scheduler.ui.TASK_EDIT_FRAME_ID
import org.example.project.scheduler.ui.PRIORITY_WEIGHTS_FRAME_ID
import org.example.project.scheduler.ui.RELATIVE_PRIORITY_FRAME_ID
import org.example.project.scheduler.ui.DEEP_COPY_FRAME_ID
import org.example.project.ui.DEFAULT_CONFIGURATION_ROW_ID
import org.example.project.ui.REMINDER_DEFAULTS_FRAME_ID
import org.example.project.scheduler.domain.NewElementDefaults
import org.example.project.ui.ObjectWindowMemory
import org.example.project.ui.ObjectWindows
import org.example.project.ui.ObjectWindowsHost
import org.example.project.ui.TreeObject
import org.example.project.ui.COPY_CASCADE_PX
import org.example.project.ui.AlarmWindowSubject
import org.example.project.ui.CONFIGURATION_SEARCH_FRAME_ID
import org.example.project.ui.ADDED_CONFIGURATION_FRAME_ID
import org.example.project.ui.AddedElementsConfigurationWindow
import org.example.project.ui.AddedActionHandlers
import org.example.project.ui.ReminderConstraintEditWindow
import org.example.project.ui.SearchRowOpeners
import org.example.project.ui.TransientPopupLayer
import org.example.project.ui.ReminderEditSeed
import org.example.project.ui.EDIT_LABEL_ALARM
import org.example.project.ui.EDIT_LABEL_REMINDER
import org.example.project.ui.EDIT_LABEL_SLEEP_SCHEDULE
import org.example.project.ui.EDIT_LABEL_TASK
import org.example.project.ui.EDIT_LABEL_TIMER
import org.example.project.ui.LocalPeriodRefusal
import org.example.project.ui.CALENDAR_CHAIN_LOOKAHEAD_MILLIS
import org.example.project.ui.CalendarPiece
import org.example.project.ui.CalendarRecord
import org.example.project.ui.calendarChainWantsPiece
import org.example.project.ui.calendarPieceAt
import org.example.project.ui.extendCalendarChain
import org.example.project.ui.ChoresManagerWindow
import org.example.project.ui.HistoryManagerWindow
import org.example.project.ui.IconMenuButton
import org.example.project.ui.raiseOnPress
import org.example.project.ui.LateralMenu
import org.example.project.ui.TaskRelationsWindow
import org.example.project.ui.CalendarElementsMode
import org.example.project.ui.CalendarElementsWindow
import org.example.project.ui.calendarElementDrafts
import org.example.project.ui.ManualEntryEditWindow
import org.example.project.ui.CategoriesWindow
import org.example.project.ui.CategoryEditWindow
import org.example.project.ui.MessagePopup
import org.example.project.ui.PeriodEditWindow
import org.example.project.ui.LocalPeriodKindConfig
import org.example.project.ui.PlacedRecord
import org.example.project.ui.ReminderEditWindow
import org.example.project.ui.SimPauseScope
import org.example.project.ui.ShortcutsWindow
import org.example.project.ui.SleepWindow
import org.example.project.ui.DefaultSubtreeWindow
import org.example.project.ui.SearchWindow
import org.example.project.ui.ScreenPoint
import org.example.project.ui.TaskPickerMenu
import org.example.project.ui.TaskPickerOverlay
import org.example.project.ui.globalPointerLocation
import org.example.project.ui.TaskPalette
import org.example.project.ui.rememberTaskHues
import org.example.project.perf.Perf
import org.example.project.ui.PerfOverlay
import org.example.project.ui.TimeSimPanel
import org.example.project.ui.LocalTransientMenuHost
import org.example.project.ui.LocalWindowChromeMemory
import org.example.project.ui.LocalWindowFrameHost
import org.example.project.ui.WindowChrome
import org.example.project.ui.WindowChromeMemory
import org.example.project.ui.WindowFill
import org.example.project.ui.WindowHalf
import org.example.project.ui.MINIMIZED_BAR_HEIGHT
import org.example.project.ui.WindowBar
import org.example.project.ui.TransientMenuHost
import org.example.project.ui.WindowFrameHost
import org.example.project.ui.transientMenuDismissRoot

enum class OmniPage(val searchPage: String) {
    TaskScheduler(""),
    /**
     * Search in Claude Code's history logs (user rule 2026-10-18): the Task Scheduler page's frame — its lateral menu, its
     * window bar, its Search window — over the logs' kinds ([SearchDomain.CLAUDE_KINDS]).
     */
    ClaudeLogs(SearchDomain.CLAUDE_LOGS_PAGE),

    /**
     * The app's settings (user rule 2026-11-01): the same page again — its own lateral menu, window bar and Search window
     * — over the settings' kind ([SearchDomain.SETTINGS_KINDS]), each listed setting edited by its actions.
     */
    Settings(SearchDomain.SETTINGS_PAGE),
    ;

    /** The name every list of the pages reads ([SearchDomain.FEATURE_PAGES]). */
    val label: String get() = SearchDomain.FEATURE_PAGES.first { it.id == searchPage }.label
}

/** The page a Search window's configuration names. */
private fun pageOfSearch(name: String): OmniPage = OmniPage.entries.firstOrNull { it.searchPage == name } ?: OmniPage.TaskScheduler

/**
 * The lateral-menu windows. Where each sits in the app's one stacking order is
 * [WindowFrameHost.stackOrder], keyed by the enum's own name — which is also that window's frame id.
 *
 * [title] is what the window's head reads, for the one place that names a window while it is NOT open: the
 * Search window's "window" rows ([SearchDomain.WindowEntry]). An open window is named by its head itself.
 */
/** The calendar's layer bands as last drawn ([kindsAt]: the kinds of those covering an instant). */
private class CalendarLayersHolder {
    var records: List<CalendarRecord> = emptyList()

    /** The account's rules, the task panels the user placed and its tasks — what the bands are read through. */
    var config: PeriodKindConfig = PeriodKindConfig.DEFAULT
    var placed: List<TaskPanel> = emptyList()
    var tasks: Map<TaskId, Task> = emptyMap()

    /** The screen breaks as drawn (banked behind the line, predicted ahead): each span and the kind it is. */
    var breaks: List<Pair<TaskTimeRange, String>> = emptyList()

    /**
     * Every PERIOD the calendar draws — the Sleep bands, the hours before bed, the period boxes, the breaks — each
     * over the span it is DRAWN over: a period that gave way to a line at a screen is cut where it gave way, behind
     * the line and at it. [span] is what the calendar shows; outside it nothing was derived.
     */
    var periods: List<Pair<TaskTimeRange, String>> = emptyList()
    var span: TaskTimeRange? = null

    /**
     * The kinds of the periods the calendar draws at [atMillis] — or null outside what it shows, where only the stored
     * panels can answer ([SearchDomain.calendarKindsAt]).
     */
    fun periodKindsAt(atMillis: Long): Set<String>? {
        val shown = span ?: return null
        if (atMillis < shown.startEpochMillis || atMillis >= shown.endEpochMillis) return null
        return periods.filter { it.first.startEpochMillis <= atMillis && atMillis < it.first.endEpochMillis }.mapTo(HashSet()) { it.second }
    }

    /**
     * The layer kinds at [atMillis] with what the rules derive from them ("no screen" under both layers) — or none
     * where a task panel placed by hand lies that a derived kind refuses: the layers give way to it there
     * ([SchedulerDomain.layerRetractionCuts], asked at the one instant).
     */
    fun kindsAt(atMillis: Long): Set<String> {
        // A screen break there: its kind, what it carries and "no screen" — and the layers it lays, read where the
        // break is rather than at the minute the right-click was rounded to.
        val hit = SearchDomain.calendarBreaksAt(breaks, atMillis)
        val breakKinds = hit.flatMapTo(HashSet()) { SearchDomain.calendarBreakKinds(it.second, config) }
        val instants = (listOf(atMillis) + hit.map { maxOf(atMillis, it.first.startEpochMillis) }).distinct()
        return breakKinds + instants.flatMapTo(HashSet()) { layerKindsAt(it) }
    }

    private fun layerKindsAt(atMillis: Long): Set<String> {
        val layers =
            records
                .filter { it.range.startEpochMillis <= atMillis && atMillis < it.range.endEpochMillis }
                .mapNotNullTo(HashSet()) { record ->
                    record.layer?.let { if (record.layerFake) PeriodKinds.fakeLayerKind(it) else PeriodKinds.layerKind(it) }
                }
        if (layers.isEmpty()) return layers
        val here = listOf(TaskTimeRange(atMillis, atMillis + 1))
        val regions = layers.associateWith { here }
        val cuts =
            SchedulerDomain.layerRetractionCuts(
                regions,
                placed.filter { it.startEpochMillis <= atMillis && atMillis < it.endEpochMillis }
                    .map { it.taskId to TaskTimeRange(it.startEpochMillis, it.endEpochMillis) },
                config,
            ) { taskId, kind -> SchedulerDomain.periodRefuses(tasks, taskId, kind) }
        if (cuts.isNotEmpty()) return emptySet()
        return layers + SchedulerDomain.kindsDerivedFromLayers(regions, config).keys
    }
}

/** The placement rows that are not a window's layout: they are recorded by what they hold, or not at all. */
private val VIEW_ROWS: Set<String> =
    setOf(
        CustomMenuButtons.PLACEMENT_ID, CustomMenuButtons.TAB_TITLES_PLACEMENT_ID, CustomMenuButtons.WINDOW_COLORS_PLACEMENT_ID,
        CustomMenuButtons.WINDOW_SECTIONS_PLACEMENT_ID, org.example.project.ui.WindowShortcuts.PLACEMENT_ID, "AppWindow",
        CustomMenuButtons.GLOBAL_WINDOWS_PLACEMENT_ID,
        org.example.project.claudelogs.ClaudeLogsSettings.PLACEMENT_ID, CustomMenuButtons.CLAUDE_LOGS_PLACEMENT_ID,
        CustomMenuButtons.SETTINGS_PLACEMENT_ID, CustomMenuButtons.TAB_ORDER_PLACEMENT_ID, CustomMenuButtons.BUTTON_WINDOWS_PLACEMENT_ID,
        CustomMenuButtons.BUTTON_OPENED_LAYOUTS_PLACEMENT_ID,
        org.example.project.ui.AppViewState.PLACEMENT_ID,
        org.example.project.ui.PopupMemory.PLACEMENT_ID,
        org.example.project.ui.WindowIds.PLACEMENT_ID,
    )

/**
 * User rule 2026-12-16 (`persistence.md` § *State*): **what this device publishes of its windows** to the account — one
 * [org.example.project.scheduler.domain.DeviceWindow] per OPEN window (a closed one is no window on screen: its row is
 * taken out, so the rows are bounded by what is open) and per view row ([VIEW_ROWS]: the names, colours and sections of
 * windows, the global windows, the lateral menu, the app's own window…), plus the device's own row (its kind). Of the
 * `AppView` row, the stacking order is left out: it changes at every click from one window to another, and a row
 * rewritten that often would cost the account's egress what nobody acts on (`server-quota.md`). Null: this device does
 * not sync (no tag).
 */
internal fun publishedDeviceWindows(placements: Map<String, WindowPlacement>, atMillis: Long): List<org.example.project.scheduler.domain.DeviceWindow>? {
    val tag = SchedulerState.deviceIdTag().ifEmpty { return null }
    val rows = ArrayList<org.example.project.scheduler.domain.DeviceWindow>()
    rows += org.example.project.scheduler.domain.DeviceWindow(
        org.example.project.scheduler.domain.DeviceWindows.idOf(tag, org.example.project.scheduler.domain.DeviceWindows.DEVICE_ROW),
        visible = true, config = currentDeviceKind().name, atMillis = atMillis,
    )
    for ((id, p) in placements) {
        if (!p.visible && id !in VIEW_ROWS) continue
        val config =
            if (id == org.example.project.ui.AppViewState.PLACEMENT_ID) {
                org.example.project.ui.AppViewState.decode(p.config).copy(windowOrder = emptyList()).encode()
            } else {
                p.config
            }
        rows += org.example.project.scheduler.domain.DeviceWindow(
            org.example.project.scheduler.domain.DeviceWindows.idOf(tag, id),
            // A view row is no window on screen, whatever its flag says: only a window's row reads as open.
            p.x, p.y, p.width, p.height, p.visible && id !in VIEW_ROWS, p.fillWidth, p.fillHeight, p.minimized, config, atMillis,
        )
    }
    return rows
}

private const val MENU_KEY: String = org.example.project.scheduler.state.ExternalKeys.MENU
private const val SEARCH_KEY: String = org.example.project.scheduler.state.ExternalKeys.SEARCH
private const val SEARCH_TEXT_KEY: String = ExternalKeys.SEARCH_TEXT
private const val WINDOW_KEY: String = org.example.project.scheduler.state.ExternalKeys.WINDOW

/** A window's layout as its unit holds it ([WindowLayoutText], the one statement of it). */
private fun layoutText(p: WindowPlacement): String = org.example.project.scheduler.persistence.WindowLayoutText.write(p)

private fun layoutOf(text: String): WindowPlacement? = org.example.project.scheduler.persistence.WindowLayoutText.read(text)

/** What a window's layout change was, as the History window names it ([WindowChange], what its filter reads too). */
private fun layoutChangeLabel(before: WindowPlacement, after: WindowPlacement): String =
    org.example.project.scheduler.persistence.WindowChange.of(before, after).unitLabel

/** What a Search window's configuration change was, as the History window names it. */
private fun searchChangeLabel(before: SearchDomain.Config, after: SearchDomain.Config): String =
    when {
        before.added != after.added ->
            when {
                after.added.isEmpty() -> "Clear added elements"
                after.added.size > before.added.size -> "Add to the added elements"
                else -> "Remove from the added elements"
            }
        before.query != after.query -> "Search text"
        before.kinds != after.kinds -> "Search types"
        before.filters != after.filters -> "Search filter"
        before.sorts != after.sorts -> "Search sorting"
        before.actionQuery != after.actionQuery -> "Actions filter"
        else -> "Search configuration"
    }

/**
 * PRD §6 (user rule 2026-10-01): the History Units of what `App` keeps outside the state. [record] dispatches one
 * ([SchedulerIntent.RecordExternal]) unless the start-up is still settling ([enabled]) or an undo is being put back
 * ([applying]); [onLayout] is a window row's change, and a close first hands the focus on ([focusAfterClose]) so the
 * unit is stamped with the window the close can be undone from.
 */
private class ViewHistoryRecorder {
    var enabled: Boolean = false
    private var applyingDepth: Int = 0
    var dispatch: (SchedulerIntent) -> Unit = {}
    var focusAfterClose: (String) -> Unit = {}

    fun applying(block: () -> Unit) {
        applyingDepth++
        try {
            block()
        } finally {
            applyingDepth--
        }
    }

    fun record(
        key: String,
        before: String?,
        after: String?,
        label: String,
        coalesceKey: String? = null,
        /** Where it was made, when that is not the focused window. */
        madeIn: org.example.project.scheduler.state.HistoryWindow? = null,
        /** ...and in which copy of it: `""` for the original, `"#2"` for the second. */
        madeInInstance: String = "",
        /** [SchedulerIntent.RecordExternal.runStart]. */
        runStart: Boolean = false,
    ) {
        if (!enabled || applyingDepth > 0 || before == after) return
        val intent = SchedulerIntent.RecordExternal(key, before, after, label, coalesceKey, runStart)
        dispatch(if (madeIn != null) SchedulerIntent.MadeIn(madeIn, madeInInstance, intent) else intent)
    }

    fun onLayout(id: String, previous: WindowPlacement, next: WindowPlacement) {
        if (!enabled || applyingDepth > 0) return
        val before = layoutText(previous)
        val after = layoutText(next)
        if (before == after) return
        if (previous.visible && !next.visible) focusAfterClose(id)
        if (groupDepth > 0) {
            // Within a group: the window's layout before the group's first change of it, and after its last.
            val first = grouped[id]
            grouped[id] = Triple(first?.first ?: before, after, first?.third ?: layoutChangeLabel(previous, next))
            return
        }
        record(WINDOW_KEY + id, before, after, layoutChangeLabel(previous, next))
    }

    // Anomaly 2026-11-04: the window bar's Reset closed every window and reopened the page's own, one History Unit per
    // window — so Ctrl+Z took back the last of them (the calendar reopened: it closed) instead of the Reset. **One
    // action on several windows is ONE unit**: what changes their layouts inside [beginGroup]/[endGroup] is gathered and
    // recorded as one ([ExternalKeys.WINDOWS], app-wide); a group that changed one window records that window's own unit.
    private var groupDepth: Int = 0
    private var groupLabel: String = ""
    private val grouped = LinkedHashMap<String, Triple<String?, String?, String>>()

    fun beginGroup(label: String) {
        if (groupDepth == 0) {
            groupLabel = label
            grouped.clear()
        }
        groupDepth++
    }

    fun endGroup() {
        if (groupDepth == 0) return
        groupDepth--
        if (groupDepth > 0) return
        val changes = grouped.filterValues { it.first != it.second }
        grouped.clear()
        when (changes.size) {
            0 -> {}
            1 -> changes.entries.single().let { (id, change) -> record(WINDOW_KEY + id, change.first, change.second, change.third) }
            else ->
                record(
                    org.example.project.scheduler.state.ExternalKeys.WINDOWS,
                    windowsText(changes.mapValues { it.value.first }),
                    windowsText(changes.mapValues { it.value.second }),
                    groupLabel,
                )
        }
    }
}

/** Several windows' layouts ([layoutText]) by frame id, as one [ExternalKeys.WINDOWS] value. */
private fun windowsText(layouts: Map<String, String?>): String = org.example.project.scheduler.persistence.WindowLayoutText.writeMany(layouts)

/** [windowsText]'s reverse; empty for nothing readable. */
private fun windowsOf(text: String?): Map<String, String?> = org.example.project.scheduler.persistence.WindowLayoutText.readMany(text)

/** How many frames a group of window changes stays open after its action ([WindowFrameHost.grouped]). */
private const val GROUP_FRAMES: Int = 3

/** How many frames a folder's click leaves between two of its buttons: what a window takes to register. */
private const val FOLDER_CLICK_FRAMES: Int = 3

/** How many frames a ☆ button's click waits for the window it creates to register, to give its tab the button's name. */
private const val TAB_TITLE_FRAMES: Int = 10

/**
 * **Whether the app has the focus**, as the PLATFORM says it — injected by the entry point (`docs/PLATFORMS.md`: a
 * platform difference is an injected seam, never a question about which build this is). Null where the entry point
 * injects nothing: the window's own `isWindowFocused` is then read, which also turns false while a menu or a
 * drop-down inside the app holds the keyboard.
 */
val LocalAppInFocus = androidx.compose.runtime.compositionLocalOf<Boolean?> { null }

/**
 * **A key struck while nothing in the app holds the focus** reaches no modifier of the composition (anomaly 2026-11-01),
 * so the history chords would go nowhere. An entry point whose window sees every key hands them to [onKey] first, and
 * `App` answers only while nothing inside it would (`docs/PLATFORMS.md`: an injected seam). Null where none is injected.
 */
class AppKeyFallback {
    var onKey: (androidx.compose.ui.input.key.KeyEvent) -> Boolean = { false }
}

val LocalAppKeyFallback = androidx.compose.runtime.compositionLocalOf<AppKeyFallback?> { null }

private enum class FloatingWindow(val title: String) {
    Calendar("Calendar"),
    History("History"),
    Sleep("Sleep"),
    Alarms("Alarms"),
    TaskRelations("Task relations"),
    Categories("Categories"),
    DefaultSubtree("Default sub-tree"),
    Shortcuts("Keyboard shortcuts"),
    Search("Search"),
    /** PRD §5: status, work offline and the account — what the top-right chip and button used to be. */
    Online("Online"),
    /** Opened from the Search window; its name is its frame id ([CONFIGURATION_SEARCH_FRAME_ID]). */
    ConfigSearch("Search configurations"),
    /** Opened from the Search window's actions; its name is its frame id ([ADDED_CONFIGURATION_FRAME_ID]). */
    AddedConfig("Added elements configurations"),
    TimeSim("Time simulation"),
}

/** The lateral-menu window a frame id names: its own name, or a copy's (`Search#2`); null for anything else. */
/**
 * What a tree drawing's `onSet…Window(id)` asks of the windows of one kind, from the tree [template] names: open
 * the window on [id] (or bring it back), or — `null`, which the tree sends when one of its cells enters Edit
 * Mode — close every window of that kind open on an object of that tree.
 */
private fun <T> ObjectWindows<TreeObject<T>>.setFrom(template: Boolean, id: T?) {
    if (id == null) closeAll { it.template == template } else open(TreeObject(id, template))
}

private fun lateralWindowOf(id: String): FloatingWindow? {
    val base = id.substringBefore('#')
    val suffix = id.substringAfter('#', "")
    if (id.contains('#') && suffix.toIntOrNull() == null) return null
    return FloatingWindow.entries.firstOrNull { it.name == base && it != FloatingWindow.TimeSim }
}

// Debug "simulate pause + leap": pressing a break chip INSTANTLY jumps the sim clock forward by the whole
// break ([SimAppClock.leap]) — the now-line leaps to the break's end rather than gliding there over ~1 real
// second. This mirrors the real logic: a break is time in which the device's heartbeat (which runs on a
// fixed REAL cadence, so it never fires during an instant sim jump) simply observes no activity — i.e. pure
// inactivity — exactly the second inactivity path (the first being a heartbeat gap the running app detects).
// The engine's own release loops then live the jumped-over window as they would in production: the selected
// device(s) read as screen-inactive across it (finalizing their active session at the walk-away instant),
// and the post-leap teardown talks to the server to publish those sessions and re-derive the Inactivity bands.

// Real ms to let the forced-inactivity state settle around the instant jump: (1) before the leap, long enough
// for a linked phone to receive one pre-leap inactive frame (> the 250 ms time-link frame interval) and
// finalize its session at the walk-away instant, not after the jump; (2) after the leap, long enough for the
// engine's cue sweep to scan the jumped-over window while the screen still reads inactive (suppressing the
// look-away cues the user "slept through") before the session reopens. The clock's `reconfigured` bump wakes
// those loops within a display frame, so this is a comfortable margin, not a tight race.
private const val SIM_PAUSE_LEAP_SETTLE_MILLIS: Long = 350

// The DISPLAY now-line is not resampled on a timer: it is resampled when the SET OF RULES says the picture
// changes ([SchedulerDomain.displayResampleDelayMillis]) — the next boundary any derived panel names, or, for
// the one thing that follows the line affinely (a pose the line drags, the panel growing behind it, a live
// band ending at it), the moment it would have moved by one pixel. Between those the app sleeps: nothing in
// the past is a function of the line, and nothing in the future is either until a boundary is crossed.
//
// These two only bound that answer. The FLOOR keeps a boundary one millisecond away (a dragged pose starts at
// `t_p + 1`) from becoming a busy loop, and is finer under acceleration because the sim clock covers a
// boundary's worth of ground in a fraction of the real time. The CEILING is the safety net: it is the engine's
// own production cadence, so however wrong the boundary set turns out to be, no derivation here can go staler
// than it did when this was driven by the engine's tick — and one that is wrong costs a late redraw, never a
// wrong answer.
private const val DISPLAY_RESAMPLE_FLOOR_MILLIS: Long = 250
private const val DISPLAY_RESAMPLE_FLOOR_ACCEL_MILLIS: Long = 50
private const val DISPLAY_RESAMPLE_CEILING_MILLIS: Long = 30_000

// What the calendar's temporal resolution falls back to with no calendar open to report one: a whole minute
// per pixel, i.e. coarser than the ceiling, so nothing on screen is pinned to the line and the boundary alone
// governs.
private const val DEFAULT_NOW_LINE_MILLIS_PER_PIXEL: Long = 60_000

/**
 * The REAL milliseconds to sleep before the display is re-derived, from the answer
 * [SchedulerDomain.displayResampleDelayMillis] gave in the (possibly accelerated) clock's own time base.
 */
/** How long a new chain is left alone before anything is read ahead of the line ([CalendarChain]): a hand dragging a block rebuilds it on every step. */
private const val CALENDAR_CHAIN_SETTLE_MILLIS: Long = 300

/** The real time between two pieces read ahead of the line: one derivation pair per frame at most. */
private const val CALENDAR_CHAIN_READ_GAP_MILLIS: Long = 16

/** The REAL milliseconds the app clock takes to run [appMillis] of its own — a time simulation runs it at anything. */
private fun AppClock.realMillisFor(appMillis: Long): Long {
    val speed = (this as? SimAppClock)?.speed ?: 1.0
    return if (speed > 0.0) (appMillis / speed).toLong() else DISPLAY_RESAMPLE_CEILING_MILLIS
}

private fun displaySleepMillis(clock: AppClock, simDelayMillis: Long): Long {
    val speed = (clock as? SimAppClock)?.speed ?: 1.0
    val floor = if (speed != 1.0) DISPLAY_RESAMPLE_FLOOR_ACCEL_MILLIS else DISPLAY_RESAMPLE_FLOOR_MILLIS
    val real = if (speed > 0.0) (simDelayMillis / speed).toLong() else DISPLAY_RESAMPLE_CEILING_MILLIS
    return real.coerceIn(floor, DISPLAY_RESAMPLE_CEILING_MILLIS)
}

@Composable
@Preview
fun App(store: SchedulerStore? = createDefaultSchedulerStore(), host: AppSchedulerHost? = null) {
    MaterialTheme {
        // Perf: every pass through this body re-runs the whole display derivation below, so how often it runs
        // is half of what the derivation costs. The counter is what turns "the app feels heavy" into a number
        // — a display resample is ~1/s at the default zoom, so anything materially above that is a state read
        // in THIS scope being written by something that is not the clock (ADR 0009).
        Perf.count("recompose.App")

        // PRD §5 cross-device sync: when the local store can also hold sync bookkeeping (the SQLite store
        // implements SyncMetaStore), build the Supabase-backed engine. Web's localStorage store does not yet,
        // so sync is simply disabled there.
        val syncEngine =
            remember(store) {
                (store as? SyncMetaStore)?.let {
                    SchedulerSyncEngine(
                        // The server this device chose on its Settings page, else the built-in one (docs/SERVER_SETUP.md).
                        RemoteSnapshotClient(config = org.example.project.scheduler.sync.SupabaseConfig.chosen(store)),
                        it,
                        activeSessionStore = store as? ActiveSessionStore,
                        networkModeStore = store as? org.example.project.scheduler.persistence.NetworkModeStore,
                        startOffline = org.example.project.scheduler.sync.startOfflineRequested(),
                    )
                }
            }

        // The scheduler view-model is hoisted here so the floating calendar can read the Task Tree's
        // records (PRD §8) while the Task Scheduler screen drives the same state.
        val vm: TaskSchedulerViewModel =
            host?.vm ?: viewModel { TaskSchedulerViewModel(store = store, syncEngine = syncEngine) }
        val liveSchedulerState by vm.state.collectAsState()
        // Read as a pop-up is placed, outside any composition too.
        androidx.compose.runtime.SideEffect { org.example.project.ui.PopupPlacementSwitch.farFromBottomRight = liveSchedulerState.popupsFarFromBottomRight }
        // `docs/scheduler/scheduler_requirements.md` l. 114: while a calculation runs behind the display (the launch's walk
        // through the stretch the app was closed, [TaskSchedulerViewModel.holdDisplay]), the window shows the line as it
        // was when it began, going on with the clock, and then its result at once.
        val heldDisplay by vm.held.collectAsState()
        val schedulerState = heldDisplay?.state ?: liveSchedulerState
        // PRD §6/§9: the History window's scheduler-engine rows — this session's runs of the scheduler and
        // the rule set each one read. RAM-only (see [TaskSchedulerViewModel.schedulerRuns]).
        val schedulerRuns by vm.schedulerRuns.collectAsState()

        // Floating-window geometry/visibility, persisted on the device (never a History Unit of the state); published to the
        // account as this device's windows (`publishDeviceWindows`, user rule 2026-12-16), shown there, never applied.
        // Absent on stores without the capability (e.g. web's localStorage) — placement then stays in-memory.
        // Loaded once; the open flags below seed their initial visibility from it, offsets persist on drag-end.
        val placementStore = remember(store) { store as? WindowPlacementStore }
        val initialPlacements = remember(placementStore) {
            val loaded = placementStore?.loadPlacements().orEmpty()
            // User rule 2026-11-12: the calendar windows an older build left open come back as Search windows showing the
            // calendar ([org.example.project.ui.CalendarWindowMigration]), written once.
            val migrated = org.example.project.ui.CalendarWindowMigration.migrate(loaded)
            migrated.forEach { (id, row) -> placementStore?.savePlacement(id, row) }
            loaded + migrated
        }
        fun savedOffset(id: FloatingWindow, default: Offset): Offset =
            initialPlacements[id.name]?.let { Offset(it.x, it.y) } ?: default
        // The size the window was last left at. `Size.Zero` on either axis means "never resized", which is
        // what makes the window open at its own default size ([AppWindowFrame]).
        fun savedSize(id: FloatingWindow): Size =
            initialPlacements[id.name]?.let { Size(it.width, it.height) } ?: Size.Zero
        fun savedVisible(id: FloatingWindow): Boolean = initialPlacements[id.name]?.visible == true
        // Every window's row as last written, so a write about ONE thing (the geometry, the chrome state, the
        // Search window's configuration) keeps the others: the store's upsert replaces the whole row. The one
        // funnel every placement write goes through. Plain, not Compose state — nothing is drawn from it.
        val placements = remember(placementStore) { initialPlacements.toMutableMap() }
        // User rule 2026-10-31: what the app was showing when it closed ([org.example.project.ui.AppViewState]).
        val leftView = remember(placementStore) { org.example.project.ui.AppViewState.decode(placements[org.example.project.ui.AppViewState.PLACEMENT_ID]?.config) }
        var page by remember { mutableStateOf(OmniPage.entries.firstOrNull { it.name == leftView.page } ?: OmniPage.TaskScheduler) }
        // Lateral-menu collapse: when true the whole menu (the page-nav dropdown and all) is not rendered — it
        // has slid fully off to the left; only the bookmark toggle remains, at the far-left edge, to pull it back.
        var menuCollapsed by remember { mutableStateOf(leftView.menuCollapsed) }
        // User rule 2026-10-18: **the windows set global** — drawn on every feature page, their tabs in the window bar of
        // every page — by frame id, in the order they were set so. Local-only, on a row of its own; one that came back
        // closed after a restart is none. A global window stays composed across a change of page, so its tab keeps its
        // place among the other global tabs on every page while each page's own tabs stand between them.
        val globalWindows =
            remember(placements) {
                androidx.compose.runtime.mutableStateListOf<String>().apply {
                    addAll(
                        CustomMenuButtons.decodeGlobalWindows(placements[CustomMenuButtons.GLOBAL_WINDOWS_PLACEMENT_ID]?.config)
                            .filter { placements[it]?.visible == true },
                    )
                }
            }
        // PRD §6 (user rule 2026-10-01): what `App` keeps — a window's layout, a Search window's configuration, the
        // menu's buttons — recorded as History Units ([SchedulerIntent.RecordExternal]) and put back when one is undone.
        val viewHistory = remember { ViewHistoryRecorder() }
        // User rule 2026-11-12: each Search window's view of the calendar element, by frame id (Compose-only). A window
        // opened under an id is a new window: its view is dropped there ([openWindowOnItsPage]).
        val calendarViews = remember { HashMap<String, org.example.project.ui.CalendarElementView>() }
        // docs/general/window_row.md § user edit errors: the row a refused change was made from, its parent red ([org.example.project.ui.EditRefusals]).
        val editRefusals = remember(vm) {
            org.example.project.ui.EditRefusals(read = { vm.state.value }, dismissNotice = { vm.dispatch(SchedulerIntent.DismissCategoryRuleError) })
        }
        // How a change made on the calendar a Search window draws is made from the row holding it there, by that window.
        val calendarRows = remember { HashMap<String, (() -> Unit) -> Unit>() }
        // The calendar's layer bands as last drawn — the hatch read off the lock history, which is not in the state —
        // for the Search window's "is on the calendar at" filter.
        val calendarLayers = remember { CalendarLayersHolder() }
        // Every framed WINDOW registers here, which is what draws the bar of reduced windows along the
        // bottom of the app and what answers "does the tree still own the keyboard?" (see `WindowFrame.kt`).
        // Until the start-up has put the windows back, none of them claims the focus by opening (below).
        val windowFrames =
            remember {
                WindowFrameHost().also {
                    it.claimOnOpen = false
                    it.restoreOrder(leftView.windowOrder)
                }
            }
        // Keyed by the window's FRAME id: the lateral-menu window's name, or a copy's (`Search#2`).
        // User rule 2026-10-07, a menu button's "Update": the window each button (by id) last opened or brought back
        // (by frame id), the layout that window had then — the reference for a button that kept none — and the lines
        // between the sections of the windows that have some, which those windows tell here. Compose-only.
        val menuButtonWindows = remember { androidx.compose.runtime.mutableStateMapOf<String, String>() }
        val menuButtonOpenedLayouts = remember { androidx.compose.runtime.mutableStateMapOf<String, org.example.project.ui.WindowLayout>() }
        // Kept across a restart (anomaly 2026-11-19): loaded once, for the windows that come back; written as it changes.
        remember(placementStore) {
            menuButtonWindows.putAll(
                CustomMenuButtons.decodeButtonWindows(placements[CustomMenuButtons.BUTTON_WINDOWS_PLACEMENT_ID]?.config)
                    .filterValues { placements[it]?.visible == true },
            )
            // …and the layout each of those windows had when its button opened it: what "Update" holds them against.
            menuButtonOpenedLayouts.putAll(
                CustomMenuButtons.decodeOpenedLayouts(placements[CustomMenuButtons.BUTTON_OPENED_LAYOUTS_PLACEMENT_ID]?.config)
                    .filterKeys { it in menuButtonWindows },
            )
            true
        }
        val searchSplits = remember { androidx.compose.runtime.mutableStateMapOf<String, org.example.project.ui.SearchSplits>() }
        // Anomaly 2026-11-25: the rows a Search window was given as the menu it was (a menu's entries), by window id —
        // in memory alone: what a menu's entries do lives with the app that drew it.
        val givenSearchRows = remember { androidx.compose.runtime.mutableStateMapOf<String, androidx.compose.runtime.State<org.example.project.ui.SearchOptions>>() }
        // Anomaly 2026-11-04: the Online window, opened on the Task Scheduler page, was asked for again from the settings
        // page's menu — and only brought back where it was, on a page not shown, so nothing opened. A window no page owns
        // (any but a Search window and its configurations windows, whose page is their configuration's) is on the page
        // it was last ASKED from (`openNewWindow`), a copy on its original's; until then, the Task Scheduler's.
        // Compose-only: a launch puts them back on the Task Scheduler page.
        val windowsAskedOn = remember { androidx.compose.runtime.mutableStateMapOf<String, OmniPage>() }
        // A calendar copy's sections, by frame id: the original's are [calendarConfigurationWidth], [calendarSectionsHidden].
        val calendarCopySections = remember { androidx.compose.runtime.mutableStateMapOf<String, org.example.project.ui.WindowSections>() }
        var calendarConfigurationWidth by remember { mutableStateOf<Float?>(null) }
        var calendarSectionsHidden by remember { mutableStateOf<List<Boolean>?>(null) }
        // Anomaly 2026-11-19: the cells open in the sub-trees of the Search window [id] ([SchedulerState.searchExpanded]
        // under its id) as it opens — its kept open rows, or a button's — or closes (none). View state: no History Unit.
        fun seedSubtreeCells(id: String, cells: Set<String>) {
            vm.dispatch(SchedulerIntent.SetSearchExpanded(id, cells.mapTo(HashSet()) { org.example.project.scheduler.model.CellId(it) }))
        }
        // User rule 2026-11-27 (*"The caller is not the same if it is in a window that got closed"*): what a Search window
        // closing forgets of the pop-ups that were open inside it — set below, once the windows' configurations are known.
        val searchWindowClosed = remember { arrayOf<(String) -> Unit>({}) }
        // User rule 2026-12-16: this device's windows are the account's to see — every placement row mirrored into the
        // synced state ([org.example.project.scheduler.domain.DeviceWindow]), published at the one write below, so the
        // push it asks for is the usual edit push (debounced; a drag writes at its end only).
        fun publishDeviceWindows() {
            val rows = publishedDeviceWindows(placements, SystemAppClock.nowMillis())
            if (rows != null) vm.dispatch(SchedulerIntent.PublishDeviceWindows(rows, whole = true))
        }
        fun updatePlacementById(id: String, change: (WindowPlacement) -> WindowPlacement) {
            val previous = placements[id] ?: WindowPlacement(x = 0f, y = 0f, visible = false)
            val next = change(previous)
            if (next == previous && id in placements) return
            placements[id] = next
            placementStore?.savePlacement(id, next)
            publishDeviceWindows()
            val closing = previous.visible && !next.visible && id !in VIEW_ROWS
            // …and with them, ONE History Unit (anomaly 2026-11-04): the close, and the closes it takes with it.
            if (closing) viewHistory.beginGroup("Close window")
            // A window that closes takes the windows opened from it with it (user rule 2026-10-06) — here, the one
            // write every close makes, and before the close hands the focus on (`onLayout`).
            if (closing) {
                windowFrames.closeOpenedFrom(id)
                windowFrames.windowClosed(id)
            }
            // A closed window is no button's any more: its frame id may be another window's tomorrow.
            if (previous.visible && !next.visible) {
                menuButtonWindows.entries.filter { it.value == id }.forEach {
                    menuButtonWindows.remove(it.key)
                    menuButtonOpenedLayouts.remove(it.key)
                }
                // …and its lines are not the next window's under that id, nor its actions section's parts, nor the cells its
                // sub-trees had open (anomaly 2026-11-19).
                searchSplits.remove(id)
                seedSubtreeCells(id, emptySet())
                searchSplits.keys.filter { it.startsWith("$id/") }.forEach { searchSplits.remove(it) }
                calendarCopySections.remove(id)
                searchWindowClosed[0](id)
            }
            if (id !in VIEW_ROWS) viewHistory.onLayout(id, previous, next)
            if (closing) viewHistory.endGroup()
            // A closed window is global no more: its frame id may be another window's tomorrow.
            if (previous.visible && !next.visible && globalWindows.remove(id)) {
                updatePlacementById(CustomMenuButtons.GLOBAL_WINDOWS_PLACEMENT_ID) {
                    it.copy(config = CustomMenuButtons.encodeGlobalWindows(globalWindows.toList()))
                }
            }
        }
        // …and again whenever the state's rows are new ones (the start-up's load, a pull, another account's partition):
        // a pull never takes this device's rows from the server, but a state loaded or switched to may lack them.
        // Read on a change of the list alone, never on a tick.
        LaunchedEffect(vm) {
            var last: List<org.example.project.scheduler.domain.DeviceWindow>? = null
            vm.state.collect { s ->
                if (s.deviceWindows !== last) {
                    publishDeviceWindows()
                    last = vm.state.value.deviceWindows
                }
            }
        }
        fun updatePlacement(id: FloatingWindow, change: (WindowPlacement) -> WindowPlacement) =
            updatePlacementById(id.name, change)
        fun persistPlacement(id: FloatingWindow, offset: Offset, size: Size, visible: Boolean) =
            updatePlacement(id) {
                it.copy(
                    x = offset.x,
                    y = offset.y,
                    width = size.width,
                    height = size.height,
                    visible = visible,
                    // A CLOSED window is not reduced: opening it again from the lateral menu shows it. Its
                    // filled axes are kept — the window reopens full width if it was left full width.
                    minimized = it.minimized && visible,
                )
            }
        // Written as it changes, so a close of any kind finds it there. Only a window that closed leaves the order.
        LaunchedEffect(Unit) {
            androidx.compose.runtime.snapshotFlow {
                org.example.project.ui.AppViewState(page.name, menuCollapsed, windowFrames.rememberedOrder.toList())
            }.collect { view ->
                val order =
                    view.windowOrder.filter { placements[it]?.visible != false }.takeLast(org.example.project.ui.AppViewState.MAX_WINDOW_ORDER)
                updatePlacementById(org.example.project.ui.AppViewState.PLACEMENT_ID) { it.copy(config = view.copy(windowOrder = order).encode()) }
            }
        }
        // The Claude Code logs' directory: local-only view state on a row of its own, never a History Unit (VIEW_ROWS).
        var claudeLogsSettings by remember(placementStore) {
            mutableStateOf(
                org.example.project.claudelogs.ClaudeLogsSettings.decode(
                    placements[org.example.project.claudelogs.ClaudeLogsSettings.PLACEMENT_ID]?.config,
                ),
            )
        }
        fun setClaudeLogsSettings(next: org.example.project.claudelogs.ClaudeLogsSettings) {
            claudeLogsSettings = next
            updatePlacementById(org.example.project.claudelogs.ClaudeLogsSettings.PLACEMENT_ID) {
                it.copy(config = org.example.project.claudelogs.ClaudeLogsSettings.encode(next))
            }
        }
        // The Claude Code logs the account keeps — what the Search windows of their page list ([SearchDomain.CLAUDE_KINDS]),
        // handed in like `App`'s windows. Read off the UI thread, one read at a time, and only when asked: the page shown
        // the first time, the directory set, Refresh, the account switched — never on a timer. A refresh re-reads only the
        // files that changed. User rule 2026-10-19: what the folder gave stays in the account's memory (the keeper), and
        // goes to the server for the account's other devices.
        val claudeLogIndex = remember { org.example.project.claudelogs.ClaudeLogIndex() }
        val claudeLogKeeper =
            remember(store) { org.example.project.claudelogs.ClaudeLogKeeper(store as? org.example.project.scheduler.persistence.ClaudeLogStore) }
        val claudeLogsAccount = vm.account?.collectAsState()?.value?.userId
        val claudeLogLock = remember { kotlinx.coroutines.sync.Mutex() }
        var claudeLogs by remember { mutableStateOf(org.example.project.claudelogs.ClaudeLogCatalog.EMPTY) }
        var claudeLogRefreshes by remember { mutableIntStateOf(0) }
        var claudeLogsWanted by remember { mutableStateOf(false) }
        if (page == OmniPage.ClaudeLogs) claudeLogsWanted = true
        // Where Claude Code keeps its logs on this device: the directory field's suggestion, and — the first time the page
        // is shown with no directory defined — the directory itself, once (a directory the user empties stays empty).
        val claudeLogsDefault = remember { org.example.project.claudelogs.defaultClaudeLogsDirectory() }
        LaunchedEffect(claudeLogsWanted) {
            if (claudeLogsWanted && claudeLogsDefault != null && !claudeLogsSettings.defaultAdopted && claudeLogsSettings.directory.isBlank()) {
                setClaudeLogsSettings(claudeLogsSettings.copy(directory = claudeLogsDefault, defaultAdopted = true))
            }
        }
        val claudeLogDirectory = claudeLogsSettings.directory.trim()
        // Each kind's rows made with the catalog, off the UI thread, rather than at the first search.
        fun claudeCatalog(sessions: List<org.example.project.claudelogs.ClaudeLogSession>, readable: Boolean) =
            org.example.project.claudelogs.ClaudeLogCatalog(
                claudeLogDirectory, sessions, suggestion = claudeLogsDefault, folderReadable = readable, working = claudeLogIndex.working,
            )
                .also { catalog -> SearchDomain.CLAUDE_KINDS.forEach { SearchDomain.claudeResults(it, "", catalog) } }
        LaunchedEffect(claudeLogDirectory, claudeLogRefreshes, claudeLogsWanted, claudeLogsAccount) {
            if (!claudeLogsWanted) {
                claudeLogs = org.example.project.claudelogs.ClaudeLogCatalog(claudeLogDirectory, null, suggestion = claudeLogsDefault)
                return@LaunchedEffect
            }
            // What was shown stays listed while the logs are read again.
            val shown = claudeLogs.sessions
            claudeLogs =
                org.example.project.claudelogs.ClaudeLogCatalog(
                    claudeLogDirectory, shown, loading = true, suggestion = claudeLogsDefault, folderReadable = claudeLogs.folderReadable,
                    working = claudeLogs.working,
                )
            var read: org.example.project.claudelogs.ClaudeLogCatalog? = null
            var account: String? = null
            try {
                read =
                    withContext(Dispatchers.Default) {
                        claudeLogLock.withLock {
                            val kept = claudeLogKeeper.activeAccount().also { account = it }
                            val readsFolder = claudeLogDirectory.isNotEmpty() && org.example.project.claudelogs.claudeLogFilesSupported
                            // Null: no folder, or not readable — the account's logs are shown as kept.
                            val folder = if (readsFolder) claudeLogIndex.refresh(claudeLogDirectory) else null
                            claudeCatalog(claudeLogKeeper.absorb(kept, folder), readable = !readsFolder || folder != null)
                        }
                    }
            } finally {
                claudeLogs =
                    read ?: org.example.project.claudelogs.ClaudeLogCatalog(claudeLogDirectory, shown, suggestion = claudeLogsDefault, working = claudeLogs.working)
            }
            // Then the server: what this device read goes up (the newest it keeps), what the other devices read comes down.
            val kept = account ?: return@LaunchedEffect
            val (batches, cursor) =
                withContext(Dispatchers.Default) { claudeLogLock.withLock { claudeLogKeeper.pushBatches(kept) to claudeLogKeeper.cursor(kept) } }
            val synced = vm.syncClaudeLogs(batches, cursor) ?: return@LaunchedEffect
            val updated =
                withContext(Dispatchers.Default) {
                    claudeLogLock.withLock { claudeLogKeeper.applySync(synced)?.let { claudeCatalog(it, read?.folderReadable ?: true) } }
                }
            if (updated != null) claudeLogs = updated
        }
        // User rule 2026-12-09: an account's md elements are one folder on the device, in step with the app both ways
        // (`MdFolderHandle`): written again whenever what its files say may have changed, read back on the system's event
        // as the Claude Code logs are — no timer. Opened only for the account the state was loaded from (`stateAccount`),
        // so a switch never writes one account's notes into another's folder, nor reads them back into it.
        LaunchedEffect(vm) {
            vm.stateAccount.collectLatest { account ->
                if (account == null) return@collectLatest
                val external = kotlinx.coroutines.channels.Channel<List<org.example.project.scheduler.domain.MdDomain.FolderChange>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
                val folder =
                    withContext(Dispatchers.Default) { org.example.project.scheduler.platform.openMdFolder(account) { external.trySend(it) } }
                        ?: return@collectLatest
                try {
                    val wanted = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
                    launch {
                        for (changes in external) {
                            if (vm.stateAccount.value == account) vm.dispatch(SchedulerIntent.ApplyMdFolderChanges(changes))
                            wanted.trySend(Unit)
                        }
                    }
                    launch {
                        vm.state.map { s ->
                            listOf(s.mdElements, s.elementLinks, s.categories, s.tasks, s.lists, s.cells, s.alarms, s.timers, s.chronos, s.quotas, s.chores, s.workplaceSetups)
                        }.distinctUntilChanged { a, b -> a.indices.all { a[it] === b[it] } }.collect { wanted.trySend(Unit) }
                    }
                    for (w in wanted) {
                        val files = withContext(Dispatchers.Default) { org.example.project.scheduler.domain.MdDomain.folderFiles(vm.state.value) }
                        if (vm.stateAccount.value == account) folder.write(files)
                    }
                } finally {
                    folder.close()
                }
            }
        }
        // User rule 2026-11-01: while the app is open, what Claude Code writes on this device is in the archive and in the
        // lists at once, on the system's event, whatever page is shown (anomaly 2026-11-01: it reached the archive 5 s
        // later and no list until a Refresh). A burst is folded by the conflated channel: a read runs after the one
        // before it, never on a timer. It goes up at most once per window ([ClaudeLogArchive.PUSH_WINDOW_MILLIS]), in one
        // request and with no pull. Offline, nothing is lost: it is what the next send finds not on the server.
        LaunchedEffect(claudeLogDirectory, claudeLogsAccount) {
            if (claudeLogDirectory.isEmpty()) return@LaunchedEffect
            val written = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
            val toSend = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
            val watch =
                withContext(Dispatchers.Default) { org.example.project.claudelogs.watchClaudeLogs(claudeLogDirectory) { written.trySend(Unit) } }
                    ?: return@LaunchedEffect
            launch {
                for (first in toSend) {
                    delay(org.example.project.claudelogs.ClaudeLogArchive.PUSH_WINDOW_MILLIS)
                    toSend.tryReceive()
                    var kept = ""
                    val batches =
                        withContext(Dispatchers.Default) {
                            claudeLogLock.withLock {
                                kept = claudeLogKeeper.activeAccount()
                                claudeLogKeeper.pushBatches(kept)
                            }
                        }
                    if (batches.isEmpty()) continue
                    val cursor = withContext(Dispatchers.Default) { claudeLogLock.withLock { claudeLogKeeper.cursor(kept) } }
                    val synced = vm.syncClaudeLogs(batches, cursor, pull = false) ?: continue
                    withContext(Dispatchers.Default) { claudeLogLock.withLock { claudeLogKeeper.applySync(synced) } }
                }
            }
            try {
                for (first in written) {
                    val listed = claudeLogsWanted
                    val readable = claudeLogs.folderReadable
                    val updated =
                        withContext(Dispatchers.Default) {
                            claudeLogLock.withLock {
                                val kept = claudeLogKeeper.activeAccount()
                                val before = claudeLogIndex.working
                                val moved = claudeLogKeeper.absorbChanged(kept, claudeLogIndex.changed(claudeLogDirectory).orEmpty())
                                // A reply ending writes no entry, but makes its last text the answer.
                                val turned = claudeLogIndex.working != before
                                // Nobody has asked for the logs yet: they are in the archive, the page's first read lists them.
                                if ((moved || turned) && listed) claudeCatalog(claudeLogKeeper.sessions(kept), readable) else null
                            }
                        }
                    if (updated != null) claudeLogs = updated
                    toSend.trySend(Unit)
                }
            } finally {
                watch.close()
            }
        }
        fun setClaudeLogsDirectory(directory: String) = setClaudeLogsSettings(claudeLogsSettings.copy(directory = directory))
        // How loud Claude Code's own sounds are: the file the hook reads is the one store of it (`readClaudeSoundsVolume`).
        var claudeSoundsVolume by remember { mutableStateOf(org.example.project.claudelogs.readClaudeSoundsVolume()) }
        fun putClaudeSoundsVolume(volume: Double) {
            org.example.project.claudelogs.writeClaudeSoundsVolume(volume)
            claudeSoundsVolume = volume
        }
        fun setClaudeSoundsVolume(volume: Double) {
            val before = claudeSoundsVolume ?: return
            if (before == volume) return
            putClaudeSoundsVolume(volume)
            viewHistory.record(
                org.example.project.scheduler.state.ExternalKeys.CLAUDE_SOUNDS, before.toString(), volume.toString(), "Claude Code sounds volume",
                madeIn = org.example.project.scheduler.state.HistoryWindow.Menu,
            )
        }
        fun refreshClaudeLogs() { claudeLogRefreshes++ }
        // The lateral-menu windows come back filled and reduced as they were left, across a close and a
        // restart (popups.md, *Geometry is local-only view state*) — and so do the per-object windows kept
        // across restarts (below).
        val windowChromeMemory =
            remember(placements) {
                object : WindowChromeMemory {
                    // A lateral-menu window or one of its copies (`Search#2`), or a per-object window whose row
                    // names its object (`TaskEdit#3`) — never one that lives for the session only.
                    private fun isLateral(id: String) =
                        lateralWindowOf(id) != null || placements[id]?.config?.let(ObjectWindowKey::decode) != null

                    override fun saved(id: String): WindowChrome? =
                        if (!isLateral(id)) null
                        else placements[id]?.let { WindowChrome(WindowFill.of(it.fillWidth, it.fillHeight), it.minimized) }

                    override fun save(id: String, chrome: WindowChrome) {
                        if (!isLateral(id)) return
                        updatePlacementById(id) {
                            it.copy(
                                fillWidth = chrome.fill.fillsWidth,
                                fillHeight = chrome.fill.fillsHeight,
                                minimized = chrome.minimized,
                            )
                        }
                    }
                }
            }

        // User rule 2026-11-22 ([org.example.project.ui.WindowIds]): a window's id is never reused. The first number above
        // every one [bases] has had on this device — the floor on its row, every placement row, every frame id this
        // device's history names — written back as the new floor, so it stays taken once the window is closed.
        fun allocateWindowNumber(floorKey: String, first: Int, bases: Collection<String>): Int {
            val ids = org.example.project.ui.WindowIds
            val floors = ids.decode(placements[ids.PLACEMENT_ID]?.config)
            val me = SchedulerReducer.deviceId()
            val state = vm.state.value
            val named = org.example.project.scheduler.state.HistoryCategory.entries.asSequence()
                .flatMap { state.histories.forCategory(it).units.asSequence() }
                .filter { it.ownedBy(me) }
                .mapNotNull { unit -> unit.window?.let { ids.frameIdOf(it, unit.instance) } }
            val n = ids.next(floorKey, floors, (placements.keys.asSequence() + named).asIterable(), first, bases)
            updatePlacementById(ids.PLACEMENT_ID) { it.copy(config = ids.encode(floors + (floorKey to n))) }
            return n
        }

        // The per-object windows about an object with a stable id are kept across restarts on a placement row of
        // their own, by frame id (`TaskEdit#3`), naming their object in `config` ([ObjectWindowKey]); the ones
        // open when the app stopped are reopened at startup, further down. Local-only, never synced.
        val objectWindowMemory =
            remember(placements) {
                object : ObjectWindowMemory {
                    override fun placement(frameId: String): Pair<Offset, Size>? =
                        placements[frameId]?.takeIf { it.visible }?.let { Offset(it.x, it.y) to Size(it.width, it.height) }

                    override fun opened(frameId: String, menuKey: String, offset: Offset) =
                        updatePlacementById(frameId) {
                            val priorConfig = it.config?.let(ObjectWindowKey::decode)?.searchConfig
                            val key = ObjectWindowKey.decode(menuKey)?.let { opened ->
                                opened.copy(searchConfig = opened.searchConfig ?: priorConfig)
                            }
                            WindowPlacement(
                                x = offset.x,
                                y = offset.y,
                                visible = true,
                                config = key?.encode() ?: menuKey,
                            )
                        }

                    override fun duplicated(frameId: String, sourceFrameId: String, menuKey: String, offset: Offset) =
                        updatePlacementById(frameId) {
                            val searchConfig =
                                placements[sourceFrameId]?.config?.let(ObjectWindowKey::decode)?.searchConfig
                            val key = ObjectWindowKey.decode(menuKey)?.copy(searchConfig = searchConfig)
                            WindowPlacement(
                                x = offset.x,
                                y = offset.y,
                                visible = true,
                                config = key?.encode() ?: menuKey,
                            )
                        }

                    override fun retargeted(frameId: String, menuKey: String) =
                        updatePlacementById(frameId) {
                            val priorConfig = it.config?.let(ObjectWindowKey::decode)?.searchConfig
                            val key = ObjectWindowKey.decode(menuKey)?.let { opened ->
                                opened.copy(searchConfig = opened.searchConfig ?: priorConfig)
                            }
                            it.copy(config = key?.encode() ?: menuKey)
                        }

                    override fun moved(frameId: String, offset: Offset, size: Size) =
                        updatePlacementById(frameId) {
                            it.copy(x = offset.x, y = offset.y, width = size.width, height = size.height)
                        }

                    // As a lateral-menu window's close: a closed window is not reduced.
                    override fun closed(frameId: String) =
                        updatePlacementById(frameId) { it.copy(visible = false, minimized = false) }

                    // One count over every per-object window, whatever its base (`WindowIds.OBJECTS`).
                    override fun newNumber(atLeast: Int): Int =
                        allocateWindowNumber(
                            org.example.project.ui.WindowIds.OBJECTS, atLeast,
                            ObjectWindowKey.Kind.entries.map { it.frameBase }.distinct(),
                        )
                }
            }

        // The head's ⧉ on a lateral-menu window (popups.md, *Duplicating a window*): the copies open now, by
        // frame id (`Search#2`). A copy is its own placement row — position, size, chrome, its own configuration
        // — so it comes back at startup exactly like the original. Closing one clears its row's `visible`.
        val windowCopies = remember(placements) {
            mutableStateListOf<String>().apply {
                addAll(
                    placements.filter { (id, row) -> '#' in id && row.visible && lateralWindowOf(id) != null }
                        .keys.sortedWith(compareBy({ it.substringBefore('#') }, { it.substringAfter('#').toIntOrNull() ?: 0 })),
                )
            }
        }

        // PRD §7: the buttons the user made at the bottom of the lateral menu, one per window (its head's ☆).
        // Local-only, on a placement row of their own — they name windows of this device, copies included, and
        // per-object windows by their object ([ObjectWindowKey]).
        // User rule 2026-10-18: each feature page has its own list, on a row of its own ([CustomMenuButtons.placementIdOf]).
        // Held for both pages in one map, and read through the page as it is NOW: the callbacks a window keeps from an
        // earlier pass (the head's ☆) then add to the menu of the page it is on.
        val menuButtonLists = remember(placements) { androidx.compose.runtime.mutableStateMapOf<String, List<CustomMenuButton>>() }
        // As stored, read once — every page's, with the global items as the Task Scheduler's menu has them on all of them
        // (a page whose menu was never written has its defaults, and the user's global items too).
        val menuListsLoaded =
            remember(placements) {
                val decoded =
                    CustomMenuButtons.PAGES.associateWith { p ->
                        CustomMenuButtons.decode(placements[CustomMenuButtons.placementIdOf(p)]?.config, CustomMenuButtons.defaultsOf(p))
                    }
                CustomMenuButtons.withGlobalsPropagated(decoded, "", decoded.getValue(""))
            }
        fun menuButtonsOfPage(menuPage: String): List<CustomMenuButton> =
            menuButtonLists[menuPage] ?: menuListsLoaded[menuPage] ?: CustomMenuButtons.defaultsOf(menuPage)
        fun menuListsNow(): Map<String, List<CustomMenuButton>> = CustomMenuButtons.PAGES.associateWith(::menuButtonsOfPage)
        val menuButtons: List<CustomMenuButton> by kotlin.properties.ReadOnlyProperty { _, _ -> menuButtonsOfPage(page.searchPage) }
        // The ones drawn. A button whose window this build no longer has ("All tasks" and the list of reminders,
        // removed 2026-09-25) or whose object is gone is not shown — but kept, so an undo brings it back.
        // What an item that is a Search action needs to be drawn ([org.example.project.ui.MenuActionItem]): the
        // actions' handlers and the rows' openers, which are made further down, where the windows they embed are —
        // told here once made, at every pass (they close over the state of that pass).
        val menuActionContext =
            remember { mutableStateOf<Pair<AddedActionHandlers, (SearchDomain.Result) -> Unit>?>(null) }
        // The builder of the Search windows drawn inside something ([embeddedSearchOf]), told here once made, as the
        // context above is: the left-side menu is one of them (anomaly 2026-11-19).
        val menuSearch =
            remember { mutableStateOf<(@Composable (org.example.project.ui.EmbeddedSearchRequest, Modifier) -> Unit)?>(null) }
        fun menuButtonShown(button: CustomMenuButton): Boolean =
            if (button.folder) true
            else if (button.action != null) SearchDomain.AddedAction.entries.any { it.name == button.action }
            else if (button.control != null) org.example.project.ui.MenuControl.of(button.control) != null
            else ObjectWindowKey.decode(button.windowId)?.exists(schedulerState) ?: (lateralWindowOf(button.windowId) != null)
        // User rule 2026-10-08, the menu's "Customize": while on, a right-click on a control of the app that can stand
        // in the menu adds it there ([org.example.project.ui.MenuAddable]). Compose-only.
        val menuCustomizer = remember { org.example.project.ui.MenuCustomizer() }
        // The one whose title is being typed: a new button opens so, and so does "Rename". Compose-only.
        var editingMenuButton by remember { mutableStateOf<String?>(null) }
        // Bumped when a button is added at the menu's end: the menu's list brings its end into view
        // (a frame after it is added — the end is not laid out before).
        var menuButtonAdded by remember { mutableIntStateOf(0) }
        // Every page's menu at once (user rule 2026-10-18: a global item stands in all of them): the rows that changed are
        // written, and ONE History Unit holds them all, so an undo puts every page back together.
        // [record] off: no History Unit (user rule 2026-11-19: a window's rows opened and closed, kept by its button, are no
        // change the user makes to the menu — as opening a row is none).
        fun setMenuLists(next: Map<String, List<CustomMenuButton>>, renameOnly: Boolean = false, record: Boolean = true) {
            val before = menuListsNow()
            if (next == before) return
            for ((p, list) in next) {
                if (list == before[p]) continue
                menuButtonLists[p] = list
                updatePlacementById(CustomMenuButtons.placementIdOf(p)) { it.copy(config = CustomMenuButtons.encode(list)) }
            }
            if (!record) return
            viewHistory.record(
                MENU_KEY + "*", CustomMenuButtons.encodePages(before), CustomMenuButtons.encodePages(next),
                if (renameOnly) "Rename a menu button" else "Menu buttons",
                coalesceKey = if (renameOnly) "menu/rename" else null,
                // The menu is no window: undone from whichever one has the focus (user rule 2026-11-01).
                madeIn = org.example.project.scheduler.state.HistoryWindow.Menu,
            )
        }
        fun setMenuButtonsOf(menuPage: String, list: List<CustomMenuButton>) {
            val before = menuButtonsOfPage(menuPage)
            // A rename is typed: one unit for the run of its keystrokes.
            val renameOnly = before.map { it.id } == list.map { it.id } && before.map { it.copy(title = "") } == list.map { it.copy(title = "") }
            setMenuLists(CustomMenuButtons.withGlobalsPropagated(menuListsNow(), menuPage, list), renameOnly)
        }
        fun setMenuButtons(list: List<CustomMenuButton>) = setMenuButtonsOf(page.searchPage, list)
        // The menu's right-click "Reset": the page it is pressed on. One History Unit, so an undo puts the menu back.
        fun resetMenuButtons() = setMenuLists(CustomMenuButtons.withPageReset(menuListsNow(), page.searchPage))

        // PRD §5 Persistence: flush any pending debounced write when the app/composition is torn down,
        // so a change made within the debounce window survives a normal close.
        DisposableEffect(vm) {
            onDispose { vm.flush() }
        }

        // Time source: a virtual clock when the debug time-sim flag is on (so deadlines, the calendar
        // now-line and day rollovers can be exercised in seconds), else the real wall clock.
        val simClock = remember { SimAppClock() }
        val clock: AppClock = if (DebugFlags.TIME_SIMULATION) simClock else SystemAppClock
        // Debug time-link (docs/PAUSE_CUE_DELIVERY.md "Testing C"): on the desktop under time-sim, stream this
        // accelerated clock to a plugged-in phone (adb) so both share one `now`. Null off desktop / when
        // sim is off; `linkedCount` (-1 = no server) drives the panel's "phone link" status.
        var timeLink by remember { mutableStateOf<TimeLink?>(null) }
        DisposableEffect(Unit) {
            val link = if (DebugFlags.TIME_SIMULATION) startTimeLink(simClock) else null
            timeLink = link
            onDispose { link?.close(); timeLink = null }
        }
        val timeLinkCount = timeLink?.linkedCount?.collectAsState()?.value ?: -1
        // Debug "simulate pause + leap": the in-flight leap (see the TimeSimPanel below); clicks while one is
        // running are ignored so two leaps never fight over the clock speed / forced-inactivity flags.
        var pauseLeapJob by remember { mutableStateOf<Job?>(null) }
        // PRD §6: History Units are timestamped from the same clock the rest of the app reads, so under
        // time simulation their times match the (accelerated) calendar.
        SideEffect {
            SchedulerReducer.clock = clock
            // Flag changes made while the debug clock is diverged from real time (accelerated, paused or
            // leaped) so the next app start reverts them. Production (no time-sim) is never tainted.
            SchedulerReducer.debugTainting = {
                DebugFlags.TIME_SIMULATION &&
                    (simClock.speed != 1.0 ||
                        abs(simClock.nowMillis() - SystemAppClock.nowMillis()) > 1_000L)
            }
        }
        val tz = remember { TimeZone.currentSystemDefault() }

        // The scheduling engine owns the advancing `now` and drives the §9 reschedules and the
        // §11/§13/§15 notifications / voice cues. On Android the foreground service supplies an
        // already-started engine via [host] (so the service is the single source of truth); on
        // desktop/web/iOS it is created here and started for the composition's lifetime.
        val engineScope = rememberCoroutineScope()
        val engine: SchedulerEngine = remember(host) {
            host?.engine
                ?: SchedulerEngine(
                    vm = vm,
                    clock = clock,
                    scope = engineScope,
                    // [engineScope] is the composition's, i.e. the frame loop. Everything the engine does
                    // there is a cheap edge except the fill inside a re-plan, which is 25-80 ms and used to
                    // drop four frames every time a rule change settled; that one job goes to a background
                    // dispatcher (see SchedulerEngine.planDispatcher).
                    planDispatcher = Dispatchers.Default,
                    // R86: the big scheduler on threads of a lower priority (SchedulerEngine.stepDispatcher).
                    stepDispatcher = org.example.project.scheduler.platform.bigSchedulerDispatcher,
                    // `docs/scheduler_score.md` § *Degradation*: spend what the progressive pace leaves on reaching
                    // the best score (SchedulerEngine.planSearch).
                    planSearch = true,
                    planReachByWork = true,
                    autoPlanResources = true,
                    tz = tz,
                    sleepGapStore = store as? DeviceSleepGapStore,
                    sleepScanCheckpoint = store as? SleepScanCheckpointStore,
                    declaredAwayStore = store as? DeclaredAwayStore,
                    frozenBreakStore = store as? org.example.project.scheduler.persistence.FrozenScreenBreakStore,
                    activeSessionStore = store as? ActiveSessionStore,
                    // The OS record of locks and unlocks counts as activity of the account the device was associated with then.
                    recordOsUnlocks = true,
                    accountLogStore = store as? org.example.project.scheduler.persistence.DeviceAccountLogStore,
                    pauseCue = vm.pauseCue,
                    // `docs/invariants/scheduler.md` § *One device plans*: the account's broadcast channel.
                    schedulerPeers = vm.schedulerPeers,
                    // PRD §15: the OS-scheduled local cue seam for the engine App() builds itself (iOS delivers
                    // via UNUserNotificationCenter; desktop/web are inert). Android does not reach here — it
                    // injects an AlarmManager seam via SchedulerHolder.
                    scheduleLocalPauseCue = ::scheduleLocalPauseCuePlatform,
                    localPauseCueDelivery = localPauseCueDeliveryPlatform,
                    // PRD §18 Alarms: ring on this device too. The desktop has no OS alarm clock, so the
                    // engine rings from its now-line sweep and this seam plays the sound (Android does not
                    // reach here — SchedulerHolder injects AlarmRingService instead).
                    ringAlarm = { armed ->
                        // PRD §11: the row's own sound channel decides whether there is a sound at all, and
                        // which one — a ring with it off is the vibration alone (nothing, on a desktop).
                        ringAlarmPlatform(
                            armed.label,
                            armed.soundSeconds,
                            armed.alert.tone.takeIf { armed.alert.sound },
                            armed.alert.vibrate,
                        )
                    },
                )
        }
        LaunchedEffect(engine) { if (host == null) engine.start() }
        // PRD §15: hook this device's platform activity signal (desktop OS session lock/unlock) so the engine
        // re-samples presence the moment it flips, instead of at the next minute beat. No-op on Android (the
        // service wires it directly) and iOS/web (no such signal).
        LaunchedEffect(engine) { installPlatformActivityListener { engine.onPlatformActivityChanged() } }
        // `docs/scheduler/scheduler_requirements.md`: "user action" is at the chip while the user acts on this device. On
        // Windows the platform's hooks see every input; elsewhere what reaches the app's own window does (below).
        val inputActivity = org.example.project.ui.LocalInputActivity.current
        DisposableEffect(engine, inputActivity) {
            inputActivity?.onAction = { engine.userAction() }
            onDispose { inputActivity?.onAction = null }
        }
        // PRD §7 the task picker: the standing request to have the menu on screen, or null while it is not.
        // A flow rather than plain Compose state because the only thing that ever writes it is the hot-key
        // callback below, which runs on the claim's own dispatch thread and not on the frame loop.
        val taskPickerRequest = remember { MutableStateFlow<TaskPickerRequest?>(null) }
        val taskPicker by taskPickerRequest.collectAsState()
        // PRD §7/§15: the system-wide chords (Ctrl+Shift+Alt+A "Ping this time", Ctrl+Shift+Alt+E "Look away now",
        // Ctrl+Shift+Alt+Z "Switch task", Ctrl+Shift+Alt+T "Choose the task to do now"), driving exactly the
        // same engine seams the left-menu buttons do.
        // Claimed from the OS rather than handled in Compose because they are pressed precisely when OmniApp
        // is NOT the focused window — the user is walking away from, resting their eyes in the middle of, or
        // deciding they want off the current task inside whatever they were working in — and a focus-scoped
        // handler would only ever fire when the button is already one click away. The
        // claim swallows the chord so no other application acts on the same press. Desktop-only; inert on
        // Android/iOS.
        // Keyed on the bindings too (PRD §7): rebinding a chord in the keyboard-shortcuts window has to reach
        // the OS claim without a restart, and the seam's later calls are exactly the re-registration path.
        // User rule 2026-10-12: the chords the user mapped to a window ([org.example.project.ui.WindowShortcuts]) —
        // frame id → chord, local-only like the windows' places, kept on a placement row of its own. Claimed with the
        // shortcuts below; a press brings the app to the front (the platform's side) and asks for the window here.
        // The ask is a flow because the callback runs on the claim's own dispatch thread, not on the frame loop.
        var windowShortcuts by remember(placementStore) {
            mutableStateOf(org.example.project.ui.WindowShortcuts.decode(placements[org.example.project.ui.WindowShortcuts.PLACEMENT_ID]?.config))
        }
        fun saveWindowShortcuts(next: List<org.example.project.ui.WindowShortcut>) {
            windowShortcuts = next
            updatePlacementById(org.example.project.ui.WindowShortcuts.PLACEMENT_ID) {
                it.copy(config = org.example.project.ui.WindowShortcuts.encode(next))
            }
        }
        val windowChordPresses = remember { kotlinx.coroutines.flow.MutableSharedFlow<ShortcutBinding>(extraBufferCapacity = 8) }
        val windowChordSet = org.example.project.ui.WindowShortcuts.chordsOf(windowShortcuts)
        LaunchedEffect(engine, schedulerState.shortcutBindings, windowChordSet) {
            installGlobalHotkeys(
                schedulerState.shortcutBindings,
                windowChords = windowChordSet,
                onWindowChord = { windowChordPresses.tryEmit(it) },
            ) { shortcut ->
                // The receipt FIRST, and unconditionally: the chord is struck with another window in front, so
                // without it "OmniApp never got the press" and "OmniApp got it and had nothing to do" look
                // identical from where the user is sitting. It is posted here, at the OS seam, and not inside
                // the engine seams below — the lateral-menu buttons drive those same seams, and a click the
                // user just made in a window they are looking at needs no confirming.
                engine.announceShortcutReceived(shortcut)
                when (shortcut) {
                    GlobalShortcut.ToggleAway -> engine.userAction()
                    GlobalShortcut.LookAwayNow -> engine.restartLookAway()
                    GlobalShortcut.SwitchTask -> engine.forceTaskSwitch()
                    // PRD §7: the picker. The pointer is read HERE, at the press, and not when the menu
                    // composes — the two are a frame or more apart and the hand does not stop moving in
                    // between. Re-striking the chord while the menu stands re-anchors it at the new
                    // pointer, which is why the request carries the instant as well: it is what makes the
                    // second press a different value.
                    GlobalShortcut.PickTask ->
                        taskPickerRequest.value =
                            TaskPickerRequest(globalPointerLocation(), clock.nowMillis())
                    // PRD §11: the same lever as the lateral menu's Notifications switch. Struck from
                    // whatever window the notification just interrupted, which is why it is system-wide.
                    GlobalShortcut.ToggleNotifications ->
                        engine.setNotificationsEnabled(!vm.state.value.notificationsEnabled, fromChord = true)
                }
            }
        }
        // PRD §15 / ARCHITECTURE.md §8 (iOS APNs, reqs #2/#6): give the platform's native push layer its two
        // callbacks — publish this phone's APNs token, and route a received pause-cue push into the engine.
        // A no-op off iOS (Android uses its FirebaseMessagingService instead; desktop/web have no push layer).
        LaunchedEffect(engine) {
            installPauseCuePushBridge(
                registerApnsToken = { token ->
                    engineScope.launch { vm.pauseCue?.registerPushToken("phone", "apns", token) }
                },
                onRemotePush = { action, dueAtIso, voiceCue ->
                    val dueMillis =
                        dueAtIso?.takeIf { it.isNotBlank() }
                            ?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() }
                    engine.onPauseCuePush(action, dueMillis, voiceCue)
                },
                // PRD §15 scenario #3: the phone became active — re-claim the account's last phone (the DB
                // trigger then cancels the previous phone's cue). No-op off iOS.
                onForegrounded = { engine.onAppForegrounded() },
            )
        }
        // The instant the DISPLAY is derived at. Everything below that is a function of the clock — the sleep
        // and screen-break projections, the derived grey bands, the layer regions, the reminder horizon,
        // $t_goal$ — reads THIS value and is re-derived on every new one, so how often it moves is how often
        // this composable does an O(visible window) pass (ADR 0009).
        //
        // It does not move on a timer. It moves when the set of rules says the picture changes — see the
        // sampler at the bottom of this body, which is where the next value comes from and why.
        //
        // What MOVES between two of those instants is not re-derived either. The now-line is one number, and
        // every edge that follows it (a pose the line drags, the panel growing behind it) is read ONCE as
        // following it ([withLineMotion]); the calendar moves all of them on its own frame clock, in the layout
        // and draw phases (`rememberFrameNowMillis`, `timelineSpan`), so they glide however seldom this runs.
        var nowMillis by remember(clock) { mutableLongStateOf(clock.nowMillis()) }
        // PRD §15 device-sleep gaps: past pauses drawn as greyed "Inactivity" bands (display-only; see the engine).
        val inactivityGaps by engine.inactivityGaps.collectAsState()
        // PRD §15/§17: start of this device's open active session (null while inactive) — carves the "Sleep" band
        // to the now-line as the user keeps working through a scheduled sleep window (display-only, non-syncing).
        val activeSince by engine.activeSince.collectAsState()
        // PRD §15: end of this device's last finalized session — the locally-observed start of a pause the
        // derived gaps don't cover yet. Unioned in below so the "Inactivity" band grows live behind an
        // advancing now-line (display-only, non-syncing; see SchedulerDomain.displayInactivityGaps).
        val inactiveSince by engine.inactiveSince.collectAsState()
        // PRD §15: every stored active session (this device's own + the peers' rows pulled by the Sync button) —
        // the full unclipped session history. Used both to segment past task panels by which devices were open
        // (hover bubble + dashed separators) and to re-derive the display Inactivity bands over any focused past
        // week (PRD §12/§15 — the engine's own [inactivityGaps] only reaches back 168h).
        val activeSessions by engine.activeSessions.collectAsState()
        // Where this device was associated with the account: its own OS record counts for the account's layer there.
        val ownAssociated by engine.ownAssociated.collectAsState()
        // User rule 2026-11-27: a history unit's "Device" fact names the device's kind ("phone"), read off its sessions.
        androidx.compose.runtime.LaunchedEffect(engine) {
            SearchDomain.deviceKinds = {
                engine.activeSessions.value.filter { it.kind.isNotBlank() }.associate { it.deviceId to it.kind }
            }
        }
        // `side-dev/README.md` § *$t_p$ 3 modes*, as the DEVICES report it — the engine's one reading, on the clock
        // ([SchedulerEngine.devicesTpMode]). Never re-derived here at the display's `nowMillis`: that instant is
        // resampled only at the calendar's next boundary, so it can sit inside a pause the clock has already left.
        val devicesTpMode by remember(engine) { engine.devicesTpMode }.collectAsState(initial = remember(engine) { engine.devicesTpModeNow() })
        // PRD §8 + the same section: the stretches this device's button was ON for. The OS log cannot show
        // them (the machine stays unlocked while the user is away from it), so they are the only source there
        // is for the layer over a declared absence — and a stretch where every device of the account is either
        // locked or declared away IS mode 3, which the calendar has to draw as a stretch carrying both layers.
        val declaredAwaySpans by engine.declaredAwaySpans.collectAsState()
        // the screen breaks the line has banked — the calendar
        // draws the past from them and every placement continues from their front.
        val liveFrozenBreaks by engine.frozenBreaks.collectAsState()
        // R114: while the launch's walk runs behind the display, the breaks the line held when it began.
        val frozenBreaks = heldDisplay?.frozenBreaks ?: liveFrozenBreaks
        // PRD §7/§15: what claim the OS granted the system-wide chords — shown in the keyboard-shortcuts window,
        // since a chord another application already owns is otherwise indistinguishable from a broken app.
        val globalHotkeyClaim by GlobalHotkeys.claim.collectAsState()

        // PRD §7 calendar state, hoisted so the lateral menu (month grid) and the popup week view
        // stay in sync. "today" follows the (possibly simulated) clock so day rollovers are testable.
        val today = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(tz).date
        // Bumped by the sampler at the bottom of this body, purely so its own effect restarts: the clock can
        // legitimately hand back the same instant (a paused sim clock), and a key that did not move would
        // leave the loop with nothing to wake it.
        var displayResampleTick by remember(clock) { mutableIntStateOf(0) }
        // How many milliseconds the now-line takes to cross ONE PIXEL at the calendar's current zoom — the
        // display's own temporal resolution, reported up by the grid because the zoom is Compose-only state
        // that lives there. It is what bounds the resample rate for whatever is pinned to the line: at the
        // default zoom the line crosses a pixel every ~75 s, at the ceiling every ~0.6 s, and redrawing more
        // often than that redraws the picture already on screen.
        var nowLineMillisPerPixel by remember { mutableLongStateOf(DEFAULT_NOW_LINE_MILLIS_PER_PIXEL) }
        // Every right-click MENU registers here: the host keeps at most one open and closes it on the first
        // press outside it. Windows do not — nothing takes a window away any more (see `PopupWindows.kt`).
        val transientMenus = remember { TransientMenuHost() }
        // User rule 2026-11-22 (*"fold them in"*): the keyboard going to a pop-up of a ▾ tree is a History Unit, a position
        // like a move of the focus — where it is, read off the history.
        val popupFocus = remember {
            org.example.project.ui.PopupFocus(
                holder = { SchedulerReducer.popupHolder(vm.state.value) },
                record = { before, after, label ->
                    vm.dispatch(SchedulerIntent.RecordExternal(org.example.project.scheduler.state.ExternalKeys.POPUP, before, after, label))
                },
            )
        }
        // The one answer to the chords that walk every window's positions, from a pop-up too. Whether [intent] was one
        // of them (then taken).
        fun walkPositions(intent: SchedulerIntent?): Boolean {
            if (intent != SchedulerIntent.UndoPosition && intent != SchedulerIntent.RedoPosition) return false
            // A right-click menu is a question about where the user was: a walk elsewhere closes it (user rule 2026-11-22).
            transientMenus.closeMenus()
            vm.dispatch(intent)
            return true
        }
        val menuKeyForward: (androidx.compose.ui.input.key.Key, Boolean, Boolean, Boolean) -> Boolean = { key, ctrl, shift, alt ->
            walkPositions(undoRedoIntentFor(key, keyDown = true, ctrlOrMeta = ctrl, shift = shift, alt = alt))
        }
        val cellEditPopups = remember { org.example.project.ui.CellEditPopupHost() }
        androidx.compose.runtime.SideEffect { cellEditPopups.contextDefaults = org.example.project.scheduler.domain.ContextDomain.effectiveDefaults(schedulerState) }
        val fieldSearchPopups = remember { org.example.project.ui.FieldSearchPopupHost() }
        // The window bar's tab names (user rule 2026-10-01): loaded once, keeping only the windows that come back —
        // a row the user closed since is not visible — and written whenever a button names a tab.
        remember(placementStore) {
            val visible = CustomMenuButtons.decodeTabTitles(placements[CustomMenuButtons.TAB_TITLES_PLACEMENT_ID]?.config)
                .filterKeys { placements[it]?.visible == true }
            windowFrames.tabTitles.putAll(visible)
            true
        }
        LaunchedEffect(placementStore) {
            androidx.compose.runtime.snapshotFlow { menuButtonWindows.toMap() to menuButtonOpenedLayouts.toMap() }.collect { (links, layouts) ->
                updatePlacementById(CustomMenuButtons.BUTTON_WINDOWS_PLACEMENT_ID) {
                    it.copy(config = CustomMenuButtons.encodeButtonWindows(links))
                }
                updatePlacementById(CustomMenuButtons.BUTTON_OPENED_LAYOUTS_PLACEMENT_ID) {
                    it.copy(config = CustomMenuButtons.encodeOpenedLayouts(layouts))
                }
            }
        }
        fun saveTabTitles() =
            updatePlacementById(CustomMenuButtons.TAB_TITLES_PLACEMENT_ID) {
                it.copy(config = CustomMenuButtons.encodeTabTitles(windowFrames.tabTitles.toMap()))
            }
        // A window renamed from its head (user rule 2026-10-15) keeps the name like a menu button's.
        windowFrames.onTabTitlesChanged = { saveTabTitles() }
        // The order the tabs were dragged into (user rule 2026-11-01): loaded once, for the windows that come back.
        remember(placementStore) {
            windowFrames.tabOrder =
                CustomMenuButtons.decodeGlobalWindows(placements[CustomMenuButtons.TAB_ORDER_PLACEMENT_ID]?.config)
                    .filter { placements[it]?.visible == true }
            true
        }
        fun saveTabOrder() =
            updatePlacementById(CustomMenuButtons.TAB_ORDER_PLACEMENT_ID) {
                it.copy(config = CustomMenuButtons.encodeGlobalWindows(windowFrames.tabOrder))
            }
        windowFrames.onTabOrderChanged = { before, after ->
            saveTabOrder()
            viewHistory.record(
                org.example.project.scheduler.state.ExternalKeys.TAB_ORDER,
                CustomMenuButtons.encodeGlobalWindows(before), CustomMenuButtons.encodeGlobalWindows(after), "Reorganize tabs",
                // The bar is no window: undone from whichever one has the focus, as the left-side menu is.
                madeIn = org.example.project.scheduler.state.HistoryWindow.Menu,
            )
        }
        // Anomaly 2026-11-04: one action on several windows is ONE History Unit ([ViewHistoryRecorder.beginGroup]). The
        // group ends a few frames later: a reduce or a restore writes its window's row from the frame it is drawn in.
        windowFrames.grouped = { label, block ->
            viewHistory.beginGroup(label)
            try {
                block()
            } finally {
                engineScope.launch {
                    repeat(GROUP_FRAMES) { withFrameNanos { } }
                    viewHistory.endGroup()
                }
            }
        }
        windowFrames.onRenamed = { id, before, after ->
            viewHistory.record(org.example.project.scheduler.state.ExternalKeys.WINDOW_TITLE + id, before, after, "Rename window")
        }
        // The windows' colours (user rule 2026-10-06; [WindowFrameHost.colors]): loaded once, for the windows that
        // come back — so each comes back in its colour — and written whenever a window that opens is given one.
        remember(placementStore) {
            val visible = CustomMenuButtons.decodeWindowColors(placements[CustomMenuButtons.WINDOW_COLORS_PLACEMENT_ID]?.config)
                .filterKeys { placements[it]?.visible == true }
            windowFrames.colors.putAll(visible)
            windowFrames.onColorAssigned = {
                updatePlacementById(CustomMenuButtons.WINDOW_COLORS_PLACEMENT_ID) {
                    it.copy(config = CustomMenuButtons.encodeWindowColors(windowFrames.colors.toMap()))
                }
            }
            true
        }
        // The windows' sections (anomaly 2026-10-08; [org.example.project.ui.WindowSections]): the lines between them
        // and which are retracted, loaded once for the windows that come back and written whenever one is changed.
        remember(placementStore) {
            CustomMenuButtons.decodeWindowSections(placements[CustomMenuButtons.WINDOW_SECTIONS_PLACEMENT_ID]?.config)
                .forEach { (id, kept) ->
                    if (id == FloatingWindow.Calendar.name) {
                        kept.splits.firstOrNull()?.let { calendarConfigurationWidth = it }
                        if (kept.hidden.isNotEmpty()) calendarSectionsHidden = kept.hidden
                    } else if (
                        id != org.example.project.ui.LATERAL_MENU_ID &&
                        placements[org.example.project.ui.PopupMemory.windowOf(id)]?.visible != true
                    ) {
                        // Closed since: nothing of it is the next window's under that id — nor of a Search window drawn
                        // inside it (its actions section, `<window>/actions`). The left-side menu is no window that closes.
                    } else if (id.startsWith(FloatingWindow.Calendar.name + "#")) {
                        calendarCopySections[id] = kept
                    } else if (kept.splits.size == 2) {
                        searchSplits[id] =
                            org.example.project.ui.SearchSplits.of(kept.splits[0], kept.splits[1], kept.hidden).copy(
                                expandedResults = kept.expanded.toSet(), expandedAdded = kept.expandedAdded.toSet(),
                                expandedElements = kept.expandedElements.toSet(), expandedCells = kept.expandedCells.toSet(),
                                scrolls = kept.scrolls,
                            )
                    }
                }
            true
        }
        fun saveWindowSections() =
            updatePlacementById(CustomMenuButtons.WINDOW_SECTIONS_PLACEMENT_ID) {
                val search =
                    searchSplits.mapValues { (_, s) ->
                        org.example.project.ui.WindowSections(
                            listOf(s.left, s.topRight), s.hiddenFlags,
                            s.expandedResults.sorted(), s.expandedAdded.sorted(), s.expandedElements.sorted(),
                            expandedCells = s.expandedCells.sorted(), scrolls = s.scrolls,
                        )
                    }
                val calendar =
                    org.example.project.ui.WindowSections(listOfNotNull(calendarConfigurationWidth), calendarSectionsHidden.orEmpty())
                        .takeIf { it.splits.isNotEmpty() || it.hidden.isNotEmpty() }
                it.copy(
                    config =
                        CustomMenuButtons.encodeWindowSections(
                            search + calendarCopySections +
                                listOfNotNull(
                                    calendar?.let { c -> FloatingWindow.Calendar.name to c },
                                ),
                        ),
                )
            }
        // Anomaly 2026-11-15: the pop-ups left open — a field's window, a pinned configurations tree — come back after a
        // restart ([org.example.project.ui.PopupMemory]); those of windows no longer open are dropped as it is read.
        val popupMemory = remember(placementStore) {
            org.example.project.ui.PopupMemory(
                read = {
                    org.example.project.ui.PopupMemory.kept(placements[org.example.project.ui.PopupMemory.PLACEMENT_ID]?.config) { frameId ->
                        frameId == org.example.project.ui.LATERAL_MENU_ID || placements[frameId]?.visible == true
                    }
                },
                write = { text ->
                    updatePlacementById(org.example.project.ui.PopupMemory.PLACEMENT_ID) { it.copy(config = text) }
                },
            )
        }
        // Anomaly 2026-11-14: the parts shown by the Search windows drawn inside the app — the left-side menu, each actions
        // section — are kept where the windows' own are, by their id.
        // What is selected in each Search window's sections (docs/general/window_row.md § Row selection), kept while its page is not the one shown.
        val sectionSelections = remember { org.example.project.ui.SectionSelections() }
        val searchPartsStore = remember {
            org.example.project.ui.SearchPartsStore(
                read = { searchSplits[it] },
                write = { id, parts ->
                    if (searchSplits[id] != parts) {
                        searchSplits[id] = parts
                        saveWindowSections()
                    }
                },
                forgetInside = { id ->
                    val inside = searchSplits.keys.filter { it.startsWith("$id/") || it.startsWith(id + org.example.project.ui.ArrowSearches.ARROW) }
                    if (inside.isNotEmpty()) {
                        inside.forEach(searchSplits::remove)
                        saveWindowSections()
                    }
                },
                forgetPopupsInside = { id ->
                    val inside = searchSplits.keys.filter {
                        (it.startsWith("$id/") || it.startsWith(id + org.example.project.ui.ArrowSearches.ARROW)) &&
                            SearchDomain.isPopupInside(it.removePrefix(id))
                    }
                    if (inside.isNotEmpty()) {
                        inside.forEach(searchSplits::remove)
                        saveWindowSections()
                    }
                },
            )
        }
        // The per-object windows (`popups.md`): each is about ONE object, and each kind is the list of its open
        // windows ([ObjectWindows]) — opening one on another object opens a second window, and the first stays.
        // All are hoisted here so they draw on the top layer, above whichever window stands over the tree. The
        // ones a TREE cell opens carry which tree the object is in ([TreeObject]): the account's or the default
        // sub-tree's, where the same id means something else — it decides the state they read and where their
        // intents go. Each kind whose object has a stable id gives its windows a ☆ ([ObjectWindowKey]).
        fun <T> treeKey(kind: ObjectWindowKey.Kind, id: (T) -> String): (TreeObject<T>) -> String =
            { ObjectWindowKey(kind, id(it.id), it.template).encode() }
        // PRD §5: a sub-list's priority-weight table (a click on a percentage) and a cell's relative-priority
        // window (the percentage's right-click menu).
        val weightWindows = remember {
            ObjectWindows(treeKey<CellListId>(ObjectWindowKey.Kind.PriorityWeights) { it.value }, objectWindowMemory)
        }
        val relativeWindows = remember {
            ObjectWindows(treeKey<CellId>(ObjectWindowKey.Kind.RelativePriority) { it.value }, objectWindowMemory)
        }
        // PRD §13: a task's "edit task" window — the DEFAULT SUB-TREE's tasks only since 2026-10-01 (an account task is
        // edited from a Search window: `openElementSearch`) — and a cell's "deep copy" window.
        val taskEditWindows = remember {
            ObjectWindows(treeKey<TaskId>(ObjectWindowKey.Kind.TaskEdit) { it.value }, objectWindowMemory)
        }
        val deepCopyWindows = remember {
            ObjectWindows(treeKey<CellId>(ObjectWindowKey.Kind.DeepCopy) { it.value }, objectWindowMemory)
        }
        // PRD §5: a category's own window — the default sub-tree's only (its rules are scoped in the template's cells);
        // an account category is edited from a Search window.
        val categoryWindows = remember {
            ObjectWindows(treeKey<CategoryId>(ObjectWindowKey.Kind.CategoryEdit) { it.value }, objectWindowMemory)
        }
        // User rule 2026-10-01: an element's own edit window is a Search window holding that element alone — its
        // actions are that window's. Set once `openNewWindow` exists (below); the ☆ buttons reach it through
        // [openObjectWindow], which is declared before it.
        var openElementSearch: (SearchDomain.Kind, String) -> Unit = { _, _ -> }
        // User rule 2026-11-25 (*"the search window is the only window of the app"*): the account's deep copy, weight table
        // and relative priority are Search windows on the tasks, the row of what was asked pinned. Set with
        // [openElementSearch]. The default sub-tree's keep their windows: a Search window acts on the account's tree.
        var openDeepCopySearch: (CellId) -> Unit = {}
        var openWeightSearch: (CellListId) -> Unit = {}
        var openRelativeSearch: (CellId) -> Unit = {}
        // The default configuration of a new alarm, timer or reminder: a Search window on that kind's creation row, its
        // group pinned — the creation row's actions ARE that configuration (user rule 2026-11-25).
        var openDefaultsSearch: (ObjectWindowKey.Kind) -> Unit = {}
        // A calendar block's editors are the "Checked blocks" group of its element's Search window (user rule 2026-11-25).
        var openBlocksSearch: (owner: String, blockIds: List<String>) -> Unit = { _, _ -> }
        // A per-object window named by its key: opened on its object (or brought back when one is open on it) — or,
        // at startup, reopened under the [number] it had. The one reading of a key, for the ☆ buttons and the
        // restore alike.
        fun openObjectWindow(key: ObjectWindowKey, number: Int? = null) {
            fun <T : Any> ObjectWindows<T>.openOn(subject: T) {
                if (number != null) {
                    restore(number, subject)
                    return
                }
                open(subject)
                val config = key.searchConfig?.let(SearchDomain.Config::decode) ?: return
                val opened = open.firstOrNull { it.subject == subject } ?: return
                val frameId = opened.frameId ?: return
                updatePlacementById(frameId) { placement ->
                    val objectKey = placement.config?.let(ObjectWindowKey::decode) ?: key
                    placement.copy(config = objectKey.copy(searchConfig = config.encode()).encode())
                }
            }
            // An element's own window is gone (user rule 2026-10-01): its ☆ opens the Search window holding it, and a
            // window of it that was open when the app last stopped does not come back.
            fun search(kind: SearchDomain.Kind) { if (number == null) openElementSearch(kind, key.id) }
            when (key.kind) {
                ObjectWindowKey.Kind.TaskEdit ->
                    if (key.template) taskEditWindows.openOn(TreeObject(TaskId(key.id), true)) else search(SearchDomain.Kind.Task)
                ObjectWindowKey.Kind.CategoryEdit ->
                    if (key.template) categoryWindows.openOn(TreeObject(CategoryId(key.id), true)) else search(SearchDomain.Kind.Category)
                ObjectWindowKey.Kind.PeriodKindEdit -> search(SearchDomain.Kind.RestrictivePeriod)
                ObjectWindowKey.Kind.PriorityWeights ->
                    if (key.template) weightWindows.openOn(TreeObject(CellListId(key.id), true)) else if (number == null) openWeightSearch(CellListId(key.id))
                ObjectWindowKey.Kind.RelativePriority ->
                    if (key.template) relativeWindows.openOn(TreeObject(CellId(key.id), true)) else if (number == null) openRelativeSearch(CellId(key.id))
                ObjectWindowKey.Kind.DeepCopy ->
                    if (key.template) deepCopyWindows.openOn(TreeObject(CellId(key.id), true)) else if (number == null) openDeepCopySearch(CellId(key.id))
                ObjectWindowKey.Kind.Alarm -> search(SearchDomain.Kind.Alarm)
                ObjectWindowKey.Kind.Timer -> search(SearchDomain.Kind.Timer)
                ObjectWindowKey.Kind.Chrono -> search(SearchDomain.Kind.Chrono)
                ObjectWindowKey.Kind.Reminder -> search(SearchDomain.Kind.Reminder)
                ObjectWindowKey.Kind.AlarmDefaults, ObjectWindowKey.Kind.TimerDefaults, ObjectWindowKey.Kind.ReminderDefaults ->
                    if (number == null) openDefaultsSearch(key.kind)
            }
        }
        // Startup: the per-object windows open when the app last stopped come back, on their objects, under their
        // numbers — so where they stood and how they were left (their rows) come back with them. One whose object
        // is gone since closes itself as it draws, as it would have while open.
        remember(placements) {
            placements.entries
                .filter { (_, row) -> row.visible }
                .mapNotNull { (frameId, row) ->
                    val key = row.config?.let(ObjectWindowKey::decode) ?: return@mapNotNull null
                    val number = frameId.removePrefix(key.kind.frameBase + "#").toIntOrNull() ?: return@mapNotNull null
                    Triple(key, number, frameId)
                }
                .sortedBy { it.second }
                .forEach { (key, number, _) -> openObjectWindow(key, number) }
        }
        // The one message the app has to say back to a gesture it could not carry out — today only PRD §8's
        // "go to task tree" on a panel whose task no cell holds. One notice at a time.
        var appMessage by remember { mutableStateOf<String?>(null) }
        // PRD §5: the account tree's weight and relative-priority windows close when any of its cells enters
        // Edit Mode (their sub-list typing context is gone).
        LaunchedEffect(schedulerState.editSession) {
            if (schedulerState.editSession != null) {
                weightWindows.closeAll { !it.template }
                relativeWindows.closeAll { !it.template }
            }
        }
        // PRD §5/§6 History Manager: whether the floating history window is open (local UI state).
        var historyManagerOpen by remember { mutableStateOf(savedVisible(FloatingWindow.History)) }
        // Sleep schedule window: whether the floating sleep-settings window is open (local UI state).
        var sleepWindowOpen by remember { mutableStateOf(savedVisible(FloatingWindow.Sleep)) }
        // PRD §18 Alarms: whether the floating alarms window is open (local UI state; the alarms themselves
        // are authoritative synced state).
        var alarmWindowOpen by remember { mutableStateOf(savedVisible(FloatingWindow.Alarms)) }
        // PRD §5 Task relations: whether the list of (task, relational target) pairs is open (local UI
        // state; the pairs the user has kept or struck off are authoritative synced state).
        var taskRelationsWindowOpen by
            remember { mutableStateOf(savedVisible(FloatingWindow.TaskRelations)) }
        // PRD §5 Categories: whether the account's list of categories is open (local UI state; the
        // categories and their rules are authoritative synced state).
        var categoriesWindowOpen by remember { mutableStateOf(savedVisible(FloatingWindow.Categories)) }
        // PRD §7 Search: whether the search window is open (local UI state).
        var searchWindowOpen by remember { mutableStateOf(savedVisible(FloatingWindow.Search)) }
        // Where the lateral menu's collapse toggle stands — the one thing drawn over every window's head.
        val menuToggleBounds = remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
        // PRD §5: the Online window, and what it and its menu button read — the sync state, the account and the
        // device's "work offline" choice (null where this build has no sync).
        var onlineWindowOpen by remember { mutableStateOf(savedVisible(FloatingWindow.Online)) }
        var onlineOffset by remember { mutableStateOf(savedOffset(FloatingWindow.Online, Offset(140f, -60f))) }
        var onlineSize by remember { mutableStateOf(savedSize(FloatingWindow.Online)) }
        LaunchedEffect(onlineWindowOpen) {
            persistPlacement(FloatingWindow.Online, onlineOffset, onlineSize, onlineWindowOpen)
        }
        val syncStateValue = vm.syncState?.collectAsState()?.value
        val accountValue = vm.account?.collectAsState()?.value
        // User rule 2026-11-03: the project usage the Settings page shows, as last read by its refresh button.
        val projectUsageValue = vm.projectUsage.collectAsState().value
        val projectUsageMissValue = vm.projectUsageMiss.collectAsState().value
        val serverChoiceValue = vm.serverChoice.collectAsState().value
        val serverChangePendingValue = vm.serverChangePending?.collectAsState()?.value == true
        val serverVersionValue = vm.serverVersion?.collectAsState()?.value
        val offlineValue = vm.offline?.collectAsState()?.value
        // User rule 2026-11-11: there is no task tree window any more — the tree is looked through in Search windows
        // (a task row and its sub-tree), and a task's own Search window is where "go to task tree" leads.
        // PRD §7 Search: the query, the checked kinds and the filters, kept here rather than in the window —
        // the Configuration Search window edits the same configuration, and it outlives both windows — and on
        // this device's placement row, so they outlive the app. Local-only view state.
        // One per Search window — the original and each copy, by frame id — decoded from its row on first read.
        val searchConfigs = remember { mutableStateMapOf<String, SearchDomain.Config>() }
        // The configuration each Search window OPENED with — what its Reset goes back to, after cancelling it all
        // (`SearchDomain.resetConfig`). Compose-only: a window still open at a restart opened with what it held then.
        val searchOpenedConfigs = remember { mutableStateMapOf<String, SearchDomain.Config>() }
        // The logs are read once they are wanted: on their page, or by a Search window that checks one of their kinds, on
        // any page (user rule 2026-10-31: the window is the same on both). Off the composition, which a keystroke must not redo.
        LaunchedEffect(Unit) {
            androidx.compose.runtime.snapshotFlow { searchConfigs.values.any { config -> SearchDomain.CLAUDE_KINDS.any { it in config.searchedKinds } } }
                .first { it }
            claudeLogsWanted = true
        }
        fun searchConfigOf(id: String): SearchDomain.Config =
            // A window opened takes its configuration's default sorting while it follows it (user rule 2026-10-30).
            // User rule 2026-11-25: a window opened on nothing takes its context's default ([ContextDomain.SEARCH_WINDOW]).
            searchConfigs[id] ?: SearchDomain.withDefaultSort(
                SearchDomain.Config.decode(
                    placements[id]?.config?.let(ObjectWindowKey::decode)?.searchConfig ?: placements[id]?.config,
                )
                    ?: org.example.project.scheduler.domain.ContextDomain.configOf(vm.state.value, org.example.project.scheduler.domain.ContextDomain.SEARCH_WINDOW),
            )
                .also {
                    searchConfigs[id] = it
                    searchOpenedConfigs[id] = it
                }
        fun storeSearchConfig(id: String, config: SearchDomain.Config) {
            updatePlacementById(id) { placement ->
                val objectKey = placement.config?.let(ObjectWindowKey::decode)
                placement.copy(config = objectKey?.copy(searchConfig = config.encode())?.encode() ?: config.encode())
            }
        }
        // User rule 2026-11-20: by bar ([ExternalKeys.searchText]), whether the user did something else than typing in it
        // since its last keystroke (pressed or scrolled anywhere, moved the caret, left the bar, walked its history).
        // Absent reads as yes: a press or a scroll anywhere empties it ([TransientMenuHost.onActivity]). Not state: the
        // keystroke after it carries it, persisted ([SchedulerIntent.RecordExternal.runStart]).
        val searchRunEnded = remember { mutableMapOf<String, Boolean>() }
        // User rule 2026-11-21: by bar (its key without a caller), the caller of the field's window it is drawn in, as the
        // bar said when found ([searchBarPin]): its keystrokes and its pin are that caller's ([ExternalKeys.searchText]).
        val barCallers = remember { mutableMapOf<String, String>() }
        fun barKey(root: String, owner: String): String =
            ExternalKeys.searchText(root, owner, barCallers[ExternalKeys.searchText(root, owner)].orEmpty())
        transientMenus.onActivity = { searchRunEnded.clear() }
        // One keystroke of the bar [key]: a unit of its text alone, starting a run if the user did something else since.
        fun recordKeystroke(key: String, before: String, after: String, label: String) {
            viewHistory.record(key, before, after, label, runStart = searchRunEnded.put(key, false) != false)
        }
        // [follow]: the default sorting is followed (`SearchDomain.withDefaultSortFollowed`) — by every edit, never by an
        // undo, which puts back what was.
        fun setSearchConfig(id: String, edited: SearchDomain.Config, follow: Boolean = true) {
            val before = searchConfigOf(id)
            // User rule 2026-11-21: a field's window is lost with its caller, the group it stands in.
            val config = SearchDomain.withLostCallersDropped(if (follow) SearchDomain.withDefaultSortFollowed(before, edited) else edited)
            if (config == before) return
            searchConfigs[id] = config
            storeSearchConfig(id, config)
            // User rule 2026-11-20: each change of the bar's text alone is a unit of its own — Ctrl+Z goes back a
            // character at a time — holding that text and nothing else of the window, so the bar's pin (↑ / ↓ in it,
            // `SchedulerReducer.searchTextStep`) moves the text alone. It starts a run when the user did something else
            // since the bar's last keystroke ([searchRunEnded]).
            if (config == before.copy(query = config.query)) {
                recordKeystroke(barKey(id, id), before.query, config.query, searchChangeLabel(before, config))
                return
            }
            // Anomaly 2026-11-21: so is the bar of its actions section, whose text is the window's `actionSearch`
            // ([SearchDomain.actionsBarOf]) — the bar the section's Search window walks the pin of.
            if (config == before.copy(actionSearch = config.actionSearch)) {
                recordKeystroke(
                    barKey(id, id + "/" + SearchDomain.ACTIONS_SECTION_PART),
                    before.actionSearch, config.actionSearch, "Search an action",
                )
                return
            }
            // The other text fields are typed: one unit for the run of a field's keystrokes.
            val typed =
                when (config) {
                    before.copy(actionQuery = config.actionQuery) -> "actions"
                    else -> null
                }
            viewHistory.record(
                SEARCH_KEY + id, before.encode(), config.encode(), searchChangeLabel(before, config),
                coalesceKey = typed?.let { SEARCH_KEY + id + "/" + it },
            )
        }
        // User rule 2026-11-27: a Search window closed, the pop-ups that were open inside it — fields' windows, drop-downs'
        // lists, ▾ windows — are forgotten ([SearchDomain.withPopupsClosed]): opened again, theirs is another caller, and
        // they are their default windows. In the close's History Unit: Ctrl+Z brings the window back with them.
        searchWindowClosed[0] = { id ->
            val before = searchConfigs[id]
            val after = before?.let(SearchDomain::withPopupsClosed)
            if (before != null && after != before) {
                searchConfigs[id] = after!!
                updatePlacementById(id) { it.copy(config = after.encode()) }
                viewHistory.record(SEARCH_KEY + id, before.encode(), after.encode(), "Close the pop-ups inside " + id)
            }
        }
        // User rule 2026-11-20: the pin of the bar of the Search window [owner], stored by the window [root] — every Search
        // window's, found by the window itself ([org.example.project.ui.LocalSearchBarPins]): ↑ / ↓ in it walk its
        // keystroke units. It moves only while the bar holds the text its pin stands at: a bar whose text no unit holds
        // (a drop-down's list, which starts empty at each opening) keeps ↓ into its list.
        fun searchBarPin(owner: String, root: String, caller: String): org.example.project.ui.SearchBarPin {
            barCallers[ExternalKeys.searchText(root, owner)] = caller
            val key = ExternalKeys.searchText(root, owner, caller)
            return org.example.project.ui.SearchBarPin(
                step = { back, shown ->
                    val moves = SchedulerReducer.searchTextStep(vm.state.value, key, back, shown) != null
                    if (moves) vm.dispatch(SchedulerIntent.WalkSearchText(key, back, shown))
                    moves
                },
                runEnded = { searchRunEnded[key] = true },
            )
        }
        // One value for the composition: what it reads (the view model, [searchRunEnded]) is remembered already.
        val searchBarPins: (String, String, String) -> org.example.project.ui.SearchBarPin =
            remember { { owner, root, caller -> searchBarPin(owner, root, caller) } }
        // User rule 2026-11-13: the ▾ windows, by id. Each one's configuration is kept WITH the Search window it hangs
        // from (`SearchDomain.Config.inside`), on that window's placement row: it comes back with the window after a
        // restart, and a menu button's "Update" keeps it. So is the own configuration of a field's list and of a
        // drop-down's (`SearchDomain.Config.inside`). User rule 2026-11-13: each change is a History Unit — a run of
        // keystrokes in one of their bars one unit, as in the Search window's own bar.
        fun setSearchInside(id: String, inside: Map<String, String>) {
            val before = searchConfigOf(id)
            if (before.inside == inside) return
            // User rule 2026-11-21: a field's window is lost with its caller — a window inside changed its added elements too.
            val config = SearchDomain.withLostCallersDropped(before.copy(inside = inside))
            if (config == before) return
            searchConfigs[id] = config
            storeSearchConfig(id, config)
            val typedIn = SearchDomain.insideTypedIn(before.inside, inside)
            // User rule 2026-11-20: a keystroke in the bar of a window drawn inside is a unit of its text alone, as in
            // the window's own bar (one code for every Search window's bar).
            if (typedIn != null) {
                fun textOf(entry: String?) = SearchDomain.Config.decode(entry)?.query.orEmpty()
                recordKeystroke(
                    barKey(id, id + typedIn), textOf(before.inside[typedIn]), textOf(inside[typedIn]),
                    "Search text inside " + id,
                )
                return
            }
            // And in the bar of the actions section of a window drawn inside ([SearchDomain.actionsBarOf]).
            val actionsTypedIn = SearchDomain.insideActionsTypedIn(before.inside, inside)
            if (actionsTypedIn != null) {
                fun textOf(entry: String?) = SearchDomain.Config.decode(entry)?.actionSearch.orEmpty()
                recordKeystroke(
                    barKey(id, id + actionsTypedIn + "/" + SearchDomain.ACTIONS_SECTION_PART),
                    textOf(before.inside[actionsTypedIn]), textOf(inside[actionsTypedIn]), "Search an action inside " + id,
                )
                return
            }
            viewHistory.record(SEARCH_KEY + id, before.encode(), config.encode(), "Search configuration inside " + id)
        }
        val arrowSearches = remember {
            org.example.project.ui.ArrowSearches(read = { searchConfigOf(it).inside }, write = { id, inside -> setSearchInside(id, inside) })
        }
        // User rule 2026-11-12: **there is no calendar window** — "the calendar" is every Search window holding the
        // calendar element ([SearchDomain.showsCalendar]), which draws it in its actions section.
        fun calendarWindowIds(): List<String> =
            (listOfNotNull(FloatingWindow.Search.name.takeIf { searchWindowOpen }) +
                windowCopies.filter { lateralWindowOf(it) == FloatingWindow.Search })
                .filter { SearchDomain.showsCalendar(searchConfigOf(it)) }
        // User rule 2026-10-13: **each calendar window's own configuration** — the notifications it shows as chips
        // ([CalendarNotifications.WindowConfig]) — by frame id, on the window's placement row like a Search window's.
        // Local-only view state.
        val calendarConfigs = remember { mutableStateMapOf<String, CalendarNotifications.WindowConfig>() }
        fun calendarConfigOf(id: String): CalendarNotifications.WindowConfig =
            calendarConfigs[id] ?: CalendarNotifications.WindowConfig.decode(placements[id]?.config).also { calendarConfigs[id] = it }
        fun setCalendarConfig(id: String, config: CalendarNotifications.WindowConfig, record: Boolean = true) {
            val before = calendarConfigOf(id)
            if (config == before) return
            calendarConfigs[id] = config
            updatePlacementById(id) { it.copy(config = config.encode().ifEmpty { null }) }
            if (record) {
                viewHistory.record(org.example.project.scheduler.state.ExternalKeys.CALENDAR + id, before.encode(), config.encode(), "Calendar window configuration")
            }
        }
        // The Configuration Search window: open or not, and — per window, by frame id — its OWN configuration
        // (which configurations it lists, and which Search window it edits).
        var configSearchWindowOpen by remember { mutableStateOf(savedVisible(FloatingWindow.ConfigSearch)) }
        // The Added elements configurations window: open or not. Its own configuration is a ConfigurationSearch
        // too (which actions it lists, and which Search window's added elements they act on), kept alike.
        var addedConfigWindowOpen by remember { mutableStateOf(savedVisible(FloatingWindow.AddedConfig)) }
        val configSearches = remember { mutableStateMapOf<String, SearchDomain.ConfigurationSearch>() }
        fun configSearchOf(id: String): SearchDomain.ConfigurationSearch =
            configSearches[id] ?: (SearchDomain.ConfigurationSearch.decode(placements[id]?.config)
                ?: SearchDomain.ConfigurationSearch()).also { configSearches[id] = it }
        fun setConfigSearch(id: String, own: SearchDomain.ConfigurationSearch) {
            if (own == configSearches[id]) return
            val before = configSearchOf(id)
            configSearches[id] = own
            updatePlacementById(id) { it.copy(config = own.encode()) }
            viewHistory.record(
                org.example.project.scheduler.state.ExternalKeys.CONFIG_SEARCH + id, before.encode(), own.encode(), "Search configurations",
            )
        }
        // PRD §4 Default sub-tree: whether the floating template window is open (local UI state; the template
        // and the "is it applied" switch are authoritative synced state).
        var defaultSubtreeWindowOpen by remember { mutableStateOf(savedVisible(FloatingWindow.DefaultSubtree)) }
        // PRD §7 Keyboard shortcuts: whether the floating reference list of every chord is open (local UI state).
        var shortcutsWindowOpen by remember { mutableStateOf(savedVisible(FloatingWindow.Shortcuts)) }

        // The windows are siblings in one Box, so their paint order would be their declaration order. The
        // stacking order that overrides it is [WindowFrameHost.stackOrder] — ONE order for every window of
        // the app, lateral-menu and per-object alike, raised when a window opens and on every press inside
        // it. Each framed window applies its own place in it (`AppWindowFrame`), so the only thing left
        // here is the debug time-sim panel, which wears no frame.
        // PRD §6/§7: the window of the app a floating window IS — the one the focus lands on when the user
        // presses in it, and so the one every change made there is stamped with and every history chord in it
        // is relative to. The one place the mapping lives, so a window added to the app is added to both
        // enums or to neither.
        fun historyWindowOf(id: FloatingWindow): HistoryWindow? = when (id) {
            FloatingWindow.Calendar -> HistoryWindow.Calendar
            FloatingWindow.History -> HistoryWindow.History
            FloatingWindow.Sleep -> HistoryWindow.Sleep
            FloatingWindow.Alarms -> HistoryWindow.Alarms
            FloatingWindow.TaskRelations -> HistoryWindow.TaskRelations
            FloatingWindow.Categories -> HistoryWindow.Categories
            FloatingWindow.DefaultSubtree -> HistoryWindow.DefaultSubtree
            FloatingWindow.Shortcuts -> HistoryWindow.Shortcuts
            FloatingWindow.Search -> HistoryWindow.Search
            FloatingWindow.ConfigSearch -> HistoryWindow.ConfigSearch
            FloatingWindow.AddedConfig -> HistoryWindow.AddedConfig
            FloatingWindow.Online -> HistoryWindow.Online
            // The debug time-simulation panel is not a window of the app and commits nothing.
            FloatingWindow.TimeSim -> null
        }
        // PRD §6 (user rule 2026-10-01): the window a frame id IS, for the stamp — a lateral-menu window (or a copy of
        // one) by its own mapping, every other window by its frame id's base. Null for what is not a window of the app
        // (the debug panel). The instance is what follows the base (`#2`, a task tree's `/id`).
        fun historyWindowOfFrame(frameId: String): Pair<HistoryWindow, String>? {
            lateralWindowOf(frameId)?.let { lateral ->
                return historyWindowOf(lateral)?.let { it to frameId.removePrefix(lateral.name) }
            }
            return org.example.project.ui.WindowIds.objectWindowOfFrame(frameId)
        }
        // PRD §6 (user rule 2026-10-01): the units of what `App` keeps — recorded once the start-up has settled (the
        // writes that restore the windows are not the user's), never while an undo or redo is being put back.
        viewHistory.dispatch = { vm.dispatch(it) }
        viewHistory.focusAfterClose = { closing ->
            // A window that closes with the focus hands it to the one the user was in before it, which is where its
            // close is undone from.
            windowFrames.focusHeirOf(closing)?.let { windowFrames.focus(it) }
        }
        LaunchedEffect(Unit) {
            repeat(3) { withFrameNanos { } }
            viewHistory.enabled = true
        }
        // A press in ANY window moves the focus to it, synchronously, before the press commits anything — the
        // lateral-menu windows' own `onRaise` already did; this is what covers every other window. A no-op when the
        // focus is already there.
        windowFrames.onFocus = { frameId ->
            historyWindowOfFrame(frameId)?.let { (window, instance) -> vm.dispatch(SchedulerIntent.FocusWindow(window, instance)) }
        }
        // PRD §6: every History Unit is stamped with the window it was made in, which is the focused one
        // ([SchedulerState.focusedWindow]) — every window claims the focus, so there is one answer to "where is
        // the user", held by the state, and not a second one here beside it.
        SideEffect { SchedulerReducer.stampsWindow = true }
        fun bringWindowToFront(id: FloatingWindow) {
            windowFrames.raise(id.name)
        }
        fun isWindowOpen(id: FloatingWindow): Boolean = when (id) {
            FloatingWindow.Calendar -> calendarWindowIds().isNotEmpty()
            FloatingWindow.History -> historyManagerOpen
            FloatingWindow.Sleep -> sleepWindowOpen
            FloatingWindow.Alarms -> alarmWindowOpen
            FloatingWindow.TaskRelations -> taskRelationsWindowOpen
            FloatingWindow.Categories -> categoriesWindowOpen
            FloatingWindow.DefaultSubtree -> defaultSubtreeWindowOpen
            FloatingWindow.Shortcuts -> shortcutsWindowOpen
            FloatingWindow.Search -> searchWindowOpen
            FloatingWindow.ConfigSearch -> configSearchWindowOpen
            FloatingWindow.AddedConfig -> addedConfigWindowOpen
            FloatingWindow.Online -> onlineWindowOpen
            FloatingWindow.TimeSim -> DebugFlags.TIME_SIMULATION
        }
        // [isWindowOpen]'s other half, for the one caller that opens a window by name: the focus following a
        // walked-back move (below). The debug panel is not a window of the app and has no switch here.
        fun setWindowOpen(id: FloatingWindow, open: Boolean) {
            when (id) {
                // No calendar window opens any more: one is a Search window ([openWindowOnItsPage]).
                FloatingWindow.Calendar -> Unit
                FloatingWindow.History -> historyManagerOpen = open
                FloatingWindow.Sleep -> sleepWindowOpen = open
                FloatingWindow.Alarms -> alarmWindowOpen = open
                FloatingWindow.TaskRelations -> taskRelationsWindowOpen = open
                FloatingWindow.Categories -> categoriesWindowOpen = open
                FloatingWindow.DefaultSubtree -> defaultSubtreeWindowOpen = open
                FloatingWindow.Shortcuts -> shortcutsWindowOpen = open
                FloatingWindow.Search -> searchWindowOpen = open
                FloatingWindow.ConfigSearch -> configSearchWindowOpen = open
                FloatingWindow.AddedConfig -> addedConfigWindowOpen = open
                FloatingWindow.Online -> onlineWindowOpen = open
                FloatingWindow.TimeSim -> Unit
            }
        }
        // The FRONT window: the very top of the one stacking order, when that is a lateral-menu window.
        //
        // It has to be the top of the WHOLE stack, per-object windows included, and not the topmost
        // lateral-menu one: with the Alarms window open and the priority-weight table standing over it,
        // Alarms is still the topmost lateral-menu window, and reading it that way had the Alarms menu
        // button answer "you are already here" and CLOSE the window the user was asking to come back to.
        // The table on top means the answer is null, which is what sends that button down the "bring it
        // back to the front" branch instead.
        fun focusedWindow(): FloatingWindow? =
            windowFrames.frontId
                ?.let { id -> FloatingWindow.entries.firstOrNull { it.name == id } }
                ?.takeIf { isWindowOpen(it) }
        // PRD §7 window navigation: raise [id] to the top layer AND move scheduler focus onto it, which
        // clears the tree selection, forcibly exits tree Edit Mode, and records a WindowNav history unit.
        // A copy of [kind] made from the window [fromId] (the original's name or another copy's): the first free
        // number, the source's row with its own configuration, set off so it does not sit exactly over it, and
        // not reduced. It opens on top and takes the focus, like any window that opens.
        fun duplicateWindow(kind: FloatingWindow, fromId: String) {
            val id = kind.name + "#" + allocateWindowNumber(kind.name, 2, listOf(kind.name))
            val from = placements[fromId] ?: WindowPlacement(x = 0f, y = 0f, visible = true)
            updatePlacementById(id) {
                from.copy(x = from.x + COPY_CASCADE_PX, y = from.y + COPY_CASCADE_PX, visible = true, minimized = false)
            }
            // The configurations held in memory follow the row they were decoded from.
            searchOpenedConfigs.remove(id)
            searchConfigs[fromId]?.let {
                searchConfigs[id] = it
                searchOpenedConfigs[id] = it
            }
            configSearches[fromId]?.let { configSearches[id] = it }
            calendarConfigs.remove(id)
            calendarConfigs[fromId]?.let { calendarConfigs[id] = it }
            windowsAskedOn[fromId]?.let { windowsAskedOn[id] = it }
            windowCopies.add(id)
            windowFrames.focus(id)
        }
        fun closeWindowCopy(id: String) {
            // The row first: it closes the windows opened from this one, which name it only while it is a copy
            // (`configTargetOf`).
            updatePlacementById(id) { it.copy(visible = false, minimized = false) }
            windowCopies.remove(id)
        }
        // An undone or redone change to what `App` keeps, put back — three-way: only while it is still as the unit
        // left it.
        var restoredSeq by remember { mutableStateOf(0L) }
        // One window's layout put back — three-way: only while it is still [from] — opening or closing it as it must.
        fun restoreWindowLayout(id: String, from: String?, toText: String?) {
            val current = placements[id]?.let(::layoutText)
            val to = toText?.let(::layoutOf)
            if (current != from || to == null) return
            updatePlacementById(id) {
                it.copy(
                    x = to.x, y = to.y, width = to.width, height = to.height, visible = to.visible,
                    fillWidth = to.fillWidth, fillHeight = to.fillHeight, minimized = to.minimized,
                )
            }
            val registration = windowFrames.registrations.firstOrNull { it.id == id }
            val kind = lateralWindowOf(id)
            when {
                kind != null && id == kind.name -> setWindowOpen(kind, to.visible)
                kind != null -> if (to.visible) { if (id !in windowCopies) windowCopies.add(id) } else closeWindowCopy(id)
                !to.visible -> registration?.onClose()
                registration == null ->
                    placements[id]?.config?.let(ObjectWindowKey::decode)?.let { key ->
                        openObjectWindow(key, id.substringAfter('#', "").toIntOrNull())
                    }
            }
            if (to.visible) {
                registration?.state?.applyLayout(
                    Offset(to.x, to.y), Size(to.width, to.height),
                    org.example.project.ui.WindowFill.of(to.fillWidth, to.fillHeight), to.minimized,
                )
            }
        }
        LaunchedEffect(schedulerState.externalRestores) {
            for (restore in schedulerState.externalRestores) {
                if (restore.seq <= restoredSeq) continue
                restoredSeq = restore.seq
                viewHistory.applying {
                    when {
                        // Every page's menu at once (2026-10-18).
                        // Not three-way, unlike the others below: the menu is this device's alone and its units are
                        // walked in order from every window, so nothing can have come between — while the list can
                        // differ from the unit by what the app gave it itself (a button's configuration, frozen at the
                        // next start), and that must not leave an undo doing nothing.
                        restore.key == "$MENU_KEY*" -> CustomMenuButtons.decodePages(restore.to)?.let { setMenuLists(it) }
                        // A unit of one page's menu, recorded before the menus were one (2026-10-18).
                        restore.key == MENU_KEY || restore.key.startsWith("$MENU_KEY/") -> {
                            val menuPage = restore.key.removePrefix(MENU_KEY).removePrefix("/")
                            if (CustomMenuButtons.encode(menuButtonsOfPage(menuPage)) == restore.from) {
                                setMenuButtonsOf(menuPage, CustomMenuButtons.decode(restore.to, CustomMenuButtons.defaultsOf(menuPage)))
                            }
                        }
                        restore.key.startsWith(org.example.project.scheduler.state.ExternalKeys.CALENDAR) -> {
                            val id = restore.key.removePrefix(org.example.project.scheduler.state.ExternalKeys.CALENDAR)
                            if (calendarConfigOf(id).encode() == restore.from) {
                                setCalendarConfig(id, CalendarNotifications.WindowConfig.decode(restore.to), record = false)
                            }
                        }
                        restore.key.startsWith(org.example.project.scheduler.state.ExternalKeys.CONFIG_SEARCH) -> {
                            val id = restore.key.removePrefix(org.example.project.scheduler.state.ExternalKeys.CONFIG_SEARCH)
                            if (configSearchOf(id).encode() == restore.from) {
                                SearchDomain.ConfigurationSearch.decode(restore.to)?.let { setConfigSearch(id, it) }
                            }
                        }
                        restore.key.startsWith(org.example.project.scheduler.state.ExternalKeys.WINDOW_TITLE) -> {
                            val id = restore.key.removePrefix(org.example.project.scheduler.state.ExternalKeys.WINDOW_TITLE)
                            if (windowFrames.tabTitles[id] == restore.from) {
                                val to = restore.to
                                if (to == null) windowFrames.tabTitles.remove(id) else windowFrames.tabTitles[id] = to
                                saveTabTitles()
                            }
                        }
                        restore.key == org.example.project.scheduler.state.ExternalKeys.GLOBAL_WINDOWS ->
                            if (CustomMenuButtons.encodeGlobalWindows(globalWindows.toList()) == restore.from) {
                                globalWindows.clear()
                                globalWindows.addAll(CustomMenuButtons.decodeGlobalWindows(restore.to))
                                updatePlacementById(CustomMenuButtons.GLOBAL_WINDOWS_PLACEMENT_ID) {
                                    it.copy(config = CustomMenuButtons.encodeGlobalWindows(globalWindows.toList()))
                                }
                            }
                        // User rule 2026-11-22: the keyboard brought back to a pop-up, or from it to its window. Not
                        // three-way: where the keyboard is is read off the history itself (`popupHolder`).
                        restore.key == org.example.project.scheduler.state.ExternalKeys.POPUP -> popupFocus.restore(restore.from, restore.to)
                        restore.key == org.example.project.scheduler.state.ExternalKeys.TAB_ORDER -> {
                            windowFrames.tabOrder = CustomMenuButtons.decodeGlobalWindows(restore.to)
                            saveTabOrder()
                        }
                        restore.key == org.example.project.scheduler.state.ExternalKeys.CLAUDE_SOUNDS ->
                            restore.to?.toDoubleOrNull()?.let { putClaudeSoundsVolume(it) }
                        // The bar's text alone: the rest of the window stays as it is now.
                        restore.key.startsWith(SEARCH_TEXT_KEY) -> {
                            val (id, relative) = ExternalKeys.searchTextOf(restore.key)!!
                            val to = restore.to.orEmpty()
                            val actionsOf = SearchDomain.actionsBarOf(relative)
                            if (actionsOf == "") {
                                // The bar of the window's own actions section: its `actionSearch`.
                                val current = searchConfigOf(id)
                                if (current.actionSearch == restore.from.orEmpty()) setSearchConfig(id, current.copy(actionSearch = to), follow = false)
                            } else if (relative.isEmpty()) {
                                val current = searchConfigOf(id)
                                if (current.query == restore.from) setSearchConfig(id, current.copy(query = to), follow = false)
                            } else {
                                // A window drawn inside: through the one funnel of its configuration, which knows what
                                // it opens with ([org.example.project.ui.ArrowSearches.setText]).
                                arrowSearches.setText(id, relative, from = restore.from.orEmpty(), to = to)
                            }
                            // A walk or an undo is something else than typing: the next keystroke starts a run.
                            searchRunEnded[restore.key] = true
                        }
                        restore.key.startsWith(SEARCH_KEY) -> {
                            val id = restore.key.removePrefix(SEARCH_KEY)
                            if (searchConfigOf(id).encode() == restore.from) {
                                setSearchConfig(id, SearchDomain.Config.decode(restore.to) ?: SearchDomain.Config(), follow = false)
                            }
                        }
                        restore.key.startsWith(WINDOW_KEY) ->
                            restoreWindowLayout(restore.key.removePrefix(WINDOW_KEY), restore.from, restore.to)
                        // Several windows changed by one action (the bar's Reset…): each put back, as one unit.
                        restore.key == org.example.project.scheduler.state.ExternalKeys.WINDOWS -> {
                            val from = windowsOf(restore.from)
                            for ((id, to) in windowsOf(restore.to)) restoreWindowLayout(id, from[id], to)
                        }
                    }
                }
            }
        }
        // **THE WINDOW THE APP WAS LEFT ON HAS THE FOCUS WHEN IT COMES BACK** (anomaly 2026-10-02: a redeploy
        // with the calendar focused came back with the Search window focused instead). The state remembers the
        // window ([SchedulerState.focusedWindow]) but the frames start with no focus, and two things then took
        // it from that window before the user did anything: every restored window that answers keystrokes
        // claimed it as it registered — the last one composed won, and the claim was RECORDED as a move — and
        // the calendar claimed it merely for being open. Neither is a request: nothing was opened, the app was
        // put back. So the claims are off while the windows register ([WindowFrameHost.claimOnOpen]), and this
        // hands the frame focus to the window the state named at launch. Not a move (the state is already
        // there, so the dispatch the frame makes is a no-op) and never a restore: a window left reduced stays
        // reduced, one closed since stays closed.
        val leftOn = remember { schedulerState.focusedWindow to schedulerState.focusedInstance }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            windowFrames.registrations.firstOrNull { historyWindowOfFrame(it.id) == leftOn }
                ?.takeIf { !it.state.minimized }
                ?.let { windowFrames.focus(it.id) }
            windowFrames.claimOnOpen = true
        }
        // Another feature page puts its windows back the way a launch does: nothing was opened, so none claims the focus
        // as it registers (a claim is recorded as a move — the claims are turned off by the page button, before the
        // windows compose), and the frame focus goes back to the window the state names when it is on this page.
        var pageSeen by remember { mutableStateOf(false) }
        LaunchedEffect(page) {
            if (!pageSeen) {
                pageSeen = true
                return@LaunchedEffect
            }
            withFrameNanos { }
            val on = schedulerState.focusedWindow to schedulerState.focusedInstance
            windowFrames.registrations.firstOrNull { historyWindowOfFrame(it.id) == on }
                ?.takeIf { !it.state.minimized }
                ?.let { windowFrames.focus(it.id) }
            windowFrames.claimOnOpen = true
        }
        fun focusWindow(id: FloatingWindow) {
            bringWindowToFront(id)
            // Moving to a window takes the focus, exactly as a press inside it would: this is the same
            // funnel the frame's own `raiseOnPress` uses ([WindowFrameHost.focus]). Raising without it
            // would leave the app believing the user was still in whatever window they had focused, so
            // the lateral-menu button below could never read as "you are already here".
            windowFrames.focus(id.name)
            historyWindowOf(id)?.let { vm.dispatch(SchedulerIntent.FocusWindow(it)) }
        }
        // PRD §5: `Shift+Alt+←/→` walks the moves of the focus, so the state can name a window the frames are not
        // on. Bring that window to the user — opened again if it was closed since — WITHOUT dispatching a move of
        // the focus: that would record a new one, and a new position drops the ones ahead of it. A press on a
        // window already has its frame focused by the time the state follows, so this does nothing then. The
        // first value is the one the app started on: it is not a move, and the window it names may be closed.
        var focusSeen by remember { mutableStateOf(false) }
        LaunchedEffect(schedulerState.focusedWindow, schedulerState.focusedInstance) {
            if (!focusSeen) {
                focusSeen = true
                return@LaunchedEffect
            }
            val kind = FloatingWindow.entries.firstOrNull { historyWindowOf(it) == schedulerState.focusedWindow }
                ?: return@LaunchedEffect
            val id = kind.name + schedulerState.focusedInstance
            if (windowFrames.focusedId == id) return@LaunchedEffect
            if (schedulerState.focusedInstance.isEmpty()) {
                if (!isWindowOpen(kind)) setWindowOpen(kind, true)
            } else if (id !in windowCopies) {
                // A copy closed since cannot be brought back: its configuration went with it.
                return@LaunchedEffect
            }
            windowFrames.present(id)
        }
        // User rule 2026-10-18: windows set global — on every page — or their page's own again; written down at once.
        fun setWindowsGlobal(ids: List<String>, on: Boolean, record: Boolean = false) {
            val before = globalWindows.toList()
            for (id in ids) if (on) { if (id !in globalWindows) globalWindows += id } else globalWindows.remove(id)
            if (globalWindows.toList() != before) {
                updatePlacementById(CustomMenuButtons.GLOBAL_WINDOWS_PLACEMENT_ID) {
                    it.copy(config = CustomMenuButtons.encodeGlobalWindows(globalWindows.toList()))
                }
                if (record) {
                    viewHistory.record(
                        org.example.project.scheduler.state.ExternalKeys.GLOBAL_WINDOWS,
                        CustomMenuButtons.encodeGlobalWindows(before), CustomMenuButtons.encodeGlobalWindows(globalWindows.toList()),
                        if (on) "Set windows global" else "Set windows to their page",
                    )
                }
            }
        }
        // **The feature page a window belongs to** (user rule 2026-10-18): a Search window's is the one its configuration
        // names, its configurations windows' that window's, and every other window is the Task Scheduler's. Set once the
        // functions it reads are declared (below).
        var windowPageOf: (String) -> OmniPage = { OmniPage.TaskScheduler }
        // A lateral-menu window and its copies (the head's ⧉). [content] is the window's ONE call site, drawn once
        // for the original (while [open]) and once per copy, each under its [WindowInstance]: a copy's frame id,
        // placement, close, geometry and raise are its own, and its view configuration is read by frame id
        // ([windowInstanceId]) — so a copy is an independent window, not a mirror.
        @Composable
        fun LateralWindow(kind: FloatingWindow, open: Boolean, content: @Composable () -> Unit) {
            // User rule 2026-10-18: a window is drawn on its feature page alone ([windowPageOf]).
            if (open && windowPageOf(kind.name) == page) {
                CompositionLocalProvider(
                    LocalWindowInstance provides WindowInstance("", { duplicateWindow(kind, kind.name) }, null),
                    content = content,
                )
            }
            for (copyId in windowCopies.filter { lateralWindowOf(it) == kind && windowPageOf(it) == page }) {
                key(copyId) {
                    val row = placements[copyId] ?: WindowPlacement(x = 0f, y = 0f, visible = true)
                    CompositionLocalProvider(
                        LocalWindowInstance provides WindowInstance(
                            suffix = copyId.removePrefix(kind.name),
                            onDuplicate = { duplicateWindow(kind, copyId) },
                            copy = WindowCopy(
                                initialOffset = Offset(row.x, row.y),
                                initialSize = Size(row.width, row.height),
                                onClose = { closeWindowCopy(copyId) },
                                onGeometryChange = { offset, size ->
                                    updatePlacementById(copyId) {
                                        it.copy(x = offset.x, y = offset.y, width = size.width, height = size.height)
                                    }
                                },
                                // The frame already raised and focused the copy itself; what is left is the
                                // app's own notion of where the user is (history stamping, keyboard routing).
                                onRaise = {
                                    historyWindowOf(kind)?.let {
                                        vm.dispatch(SchedulerIntent.FocusWindow(it, copyId.removePrefix(kind.name)))
                                    }
                                },
                            ),
                        ),
                        content = content,
                    )
                }
            }
        }
        // PRD §8/§13 "go to task tree": select the cell showing the task — [at] when the caller knows which one
        // (a Search row's path), else the first — expanding whatever hides it (RevealCell), and bring the TREE WINDOW to the user: opened if closed, back from the window bar if
        // reduced, on top, focused. "Going to" the tree is the tree becoming the focused surface, which is also
        // what re-arms its keyboard.
        //
        // Declared once because several surfaces offer the entry under that name: a calendar task panel's menu
        // (PRD §8) and the Search window's task rows (PRD §7). A panel outlives
        // the cell that laid it (panels are not per-tree, §7), so the task may be a detached parent, deleted, or
        // another task tree's — and a panel whose title never named a task has no id at all. All of those are the
        // same answer, said once, here.
        fun goToTaskTreeAt(taskId: TaskId?, title: String, at: SchedulerDomain.TaskOccurrence?) {
            val occurrence = at ?: taskId?.let { SchedulerDomain.firstTaskOccurrence(schedulerState, it) }
            if (occurrence == null) {
                val name = taskId?.let { schedulerState.tasks[it]?.title }?.ifEmpty { null }
                    ?: title.ifEmpty { null }
                appMessage =
                    if (name == null) {
                        "This panel's task is not in the task tree."
                    } else {
                        "\"$name\" is not in the task tree."
                    }
            } else {
                // User rule 2026-11-11: no task tree window — the task's own Search window, its sub-tree in it.
                val shown = schedulerState.cells[occurrence.cellId]?.taskId ?: taskId ?: return
                openElementSearch(SearchDomain.Kind.Task, shown.value)
            }
        }
        val goToTaskTree: (TaskId?, String) -> Unit = { taskId, title -> goToTaskTreeAt(taskId, title, null) }
        // PRD §7: the configuration a lateral-menu window keeps on its placement row, in its stored form — what a
        // ☆ saves on the button it makes. Only the Search window and the Configuration Search window have one.
        fun windowConfigOf(frameId: String): String? =
            when (lateralWindowOf(frameId)) {
                FloatingWindow.Search -> searchConfigOf(frameId).encode()
                FloatingWindow.ConfigSearch, FloatingWindow.AddedConfig -> configSearchOf(frameId).encode()
                FloatingWindow.Calendar -> calendarConfigOf(frameId).encode()
                else -> placements[frameId]?.config?.let(ObjectWindowKey::decode)?.searchConfig
            }
        // A button made before buttons kept a configuration (2026-09-26) is given one ONCE, here at startup, from
        // its window's row as it stands — and never again read off the live window. Reading it at every click (as
        // the first version did) made the button's "exact window" whatever its window had become, so it always
        // found the window it had opened, however that window had been changed since.
        remember(placements) {
            val frozen = CustomMenuButtons.withConfigsFrozen(menuButtons) { windowConfigOf(it) }
            if (frozen != menuButtons) setMenuButtons(frozen)
        }
        // [config] as [kind]'s window would hold it once opened with it — a missing one is the kind's default — so
        // two readings of one configuration compare equal. Null for a kind that has no configuration.
        fun normalizedWindowConfig(kind: FloatingWindow, config: String?): String? =
            when (kind) {
                FloatingWindow.Search -> (SearchDomain.Config.decode(config) ?: SearchDomain.Config()).encode()
                FloatingWindow.ConfigSearch, FloatingWindow.AddedConfig ->
                    (SearchDomain.ConfigurationSearch.decode(config) ?: SearchDomain.ConfigurationSearch()).encode()
                FloatingWindow.Calendar -> CalendarNotifications.WindowConfig.decode(config).encode()
                else -> null
            }
        // User rule 2026-11-04: **whether two windows of [kind] have the same "configurations"** — what a window button
        // brings back by, and what its "Update" compares. For a Search window, its search configurations
        // ([SearchDomain.searchConfigurations]: the search as the window holds it, never its added elements or its
        // actions' state); for the others, the configuration as the window would hold it. One answer for both callers:
        // compared whole and as written, a Search window that took its default sorting on opening was never found
        // again, and its button opened a new one at every press.
        fun sameWindowConfigurations(kind: FloatingWindow, a: String?, b: String?): Boolean =
            if (kind == FloatingWindow.Search) SearchDomain.sameSearchConfigurations(a, b)
            else normalizedWindowConfig(kind, a) == normalizedWindowConfig(kind, b)
        // User rule 2026-11-05: **whether a window's configuration is ALL that [b] holds** — for a Search window its whole
        // state ([SearchDomain.sameSearchWindowState]: its added elements by id, its actions'), for the others the
        // configuration as the window holds it. What "Update" is offered on, and what a "match the whole state" button
        // brings back by ([CustomMenuButtons.isSameWindow]).
        fun sameWindowState(kind: FloatingWindow, a: String?, b: String?): Boolean =
            if (kind == FloatingWindow.Search) SearchDomain.sameSearchWindowState(a, b)
            else normalizedWindowConfig(kind, a) == normalizedWindowConfig(kind, b)
        // Bring the open window [id] of [kind] back: out of the window bar, to the front, into the focus.
        // User rule 2026-10-07: **the state a menu button keeps of its window** — where the window stands and the
        // lines between its sections ([org.example.project.ui.WindowLayout]); its configuration is [windowConfigOf].
        // Read off the open window; null for one that is not open.
        fun windowLayoutOf(frameId: String): org.example.project.ui.WindowLayout? {
            val frame = windowFrames.registrations.firstOrNull { it.id == frameId }?.state ?: return null
            val search = searchSplits[frameId] ?: org.example.project.ui.SearchSplits()
            val (splits, hidden) =
                when (lateralWindowOf(frameId)) {
                    FloatingWindow.Search ->
                        listOf(search.left, search.topRight) to search.hiddenFlags
                    FloatingWindow.Calendar -> listOfNotNull(calendarConfigurationWidth) to calendarSectionsHidden.orEmpty()
                    else -> emptyList<Float>() to emptyList()
                }
            val scrolls = if (lateralWindowOf(frameId) == FloatingWindow.Search) search.scrolls else emptyList()
            return org.example.project.ui.WindowLayout(frame.offset.x, frame.offset.y, frame.size.width, frame.size.height, splits, hidden, scrolls)
        }
        // The window a button is about: the one it opened or brought back this session, else — a window that came back
        // at a restart — the open one of its kind that still carries the button's name on its tab
        // ([WindowFrameHost.tabTitles], kept across restarts), which is the window that button created.
        fun menuButtonWindowOf(button: CustomMenuButton): String? =
            menuButtonWindows[button.id]
                ?: windowFrames.registrations.firstOrNull { window ->
                    (windowFrames.tabTitles[window.id] == button.title ||
                        // The Task trees button was "Root" when it opened windows still open (user rule 2026-11-19).
                        (button.id == CustomMenuButtons.ROOT_SEARCH.id && windowFrames.tabTitles[window.id] == "Root")) &&
                        (ObjectWindowKey.decode(button.windowId)?.let { window.menuKey == button.windowId }
                            ?: (lateralWindowOf(window.id) != null && lateralWindowOf(window.id) == lateralWindowOf(button.windowId)))
                }?.id
        // User rule 2026-11-19: while [frameId]'s configuration says so ([SearchDomain.Config.buttonFollowsExpansion]), the
        // menu buttons that opened it keep its open rows as they are opened and closed, and nothing else of it. No History Unit.
        fun followMenuButtonExpansion(frameId: String, splits: org.example.project.ui.SearchSplits) {
            if (!searchConfigOf(frameId).buttonFollowsExpansion) return
            val ids = menuButtonWindows.filterValues { it == frameId }.keys
            if (ids.isEmpty()) return
            setMenuLists(CustomMenuButtons.withExpandedRows(menuListsNow(), ids, org.example.project.ui.ButtonExpandedRows.of(splits)), record = false)
        }
        // The button's "Update" is offered while the window it opened is open and is no longer what the button holds.
        fun menuButtonCanUpdate(pressed: CustomMenuButton): Boolean {
            // A button making an element at each press keeps no added element: its window is never what it should become.
            if (pressed.creates != null) return false
            val frameId = menuButtonWindowOf(pressed) ?: return false
            val kind = lateralWindowOf(frameId)
            // A global button's Search window is held against what it opened with on this page, its page included.
            val button =
                if (!pressed.global || kind != FloatingWindow.Search) pressed
                else pressed.copy(config = CustomMenuButtons.globalSearchConfig(pressed, page.searchPage))
            val current = kind?.let { windowConfigOf(frameId) }
            return CustomMenuButtons.needsUpdate(
                button,
                savedConfig = kind?.let { normalizedWindowConfig(it, button.config) },
                // The same state is no change ([sameWindowState]), however differently written; its added elements,
                // its actions' state, are (user rule 2026-11-05: whether or not the button matches the whole state).
                config = if (kind != null && sameWindowState(kind, current, button.config)) normalizedWindowConfig(kind, button.config) else current,
                layout = windowLayoutOf(frameId),
                opened = menuButtonOpenedLayouts[button.id],
            )
        }
        fun presentWindow(kind: FloatingWindow, id: String) {
            if (id == kind.name) focusWindow(kind)
            else historyWindowOf(kind)?.let { vm.dispatch(SchedulerIntent.FocusWindow(it, id.removePrefix(kind.name))) }
            windowFrames.present(id)
        }
        // PRD §7: what EVERY window button of the lateral menu does. It asks for a window of [kind] with [config] (a
        // ☆ button's snapshot) or the kind's default configuration. **When that exact window is open already** —
        // same kind, same configuration (any window of a kind that has none) — it is brought back and focused
        // instead; otherwise a NEW one opens: the original when it is not open (where it was left), else a copy set
        // off from it (`Search#2`, the head's ⧉ mechanism). Never closes one. The task tree exists once (`popups.md`,
        // *Not duplicable*): it is opened when closed and brought back when open. So is THE calendar when it is asked
        // for with no configuration (its menu button, a notification's click) — a second calendar window is one
        // asked for with the notifications it shows (user rule 2026-10-13), or the head's ⧉.
        // [asCopy]: never the original's own place, even while it is closed — a window the APP opens beside the
        // user's own (the calendar under the notifications window) must not take that one's row.
        // Returns the frame id of the window it opened or brought back.
        // [atBack]: the app opens it at the back, under the other windows and not focused (user rule 2026-10-18,
        // [WindowFrameHost.openAtBack]) — the notifications pair.
        // [matches]: which open window of [kind] is the one asked for — by default the same configurations
        // ([sameWindowConfigurations]); a "match the whole state" button's, its whole state ([CustomMenuButtons.isSameWindow]).
        // User rule 2026-11-25: the Search window a left-side menu window became — its kinds, and for the Sleep and Online
        // windows their element added and its action pinned ([SearchDomain.Config.pinnedActionRow]). Null: still a window.
        fun lateralAsSearch(kind: FloatingWindow): SearchDomain.Config? {
            fun pinnedOn(key: String, action: SearchDomain.AddedAction): SearchDomain.Config {
                val rows = SearchDomain.resolve(vm.state.value, listOf(key), { emptyMap() })
                val searched = SearchDomain.Kind.entries.first { key.startsWith(it.name + "/") }
                return SearchDomain.pinnedElementConfig(listOf(key), setOf(searched), SearchDomain.actionRowId(rows, action))
            }
            val config = when (kind) {
                // Newest first, as the History window listed them (checked on the desktop 2026-11-26: by name otherwise).
                FloatingWindow.History -> SearchDomain.contextDefault(SearchDomain.HISTORY_CONTEXT)
                FloatingWindow.Alarms -> SearchDomain.contextDefault(SearchDomain.ALARMS_CONTEXT)
                FloatingWindow.TaskRelations -> SearchDomain.contextDefault(SearchDomain.TASK_RELATIONS_CONTEXT)
                FloatingWindow.Categories -> SearchDomain.contextDefault(SearchDomain.CATEGORIES_CONTEXT)
                FloatingWindow.Shortcuts -> SearchDomain.contextDefault(SearchDomain.SHORTCUTS_CONTEXT)
                FloatingWindow.Sleep ->
                    pinnedOn(SearchDomain.Kind.RestrictivePeriod.name + "/" + PeriodKinds.SLEEP, SearchDomain.AddedAction.PeriodSleepSchedule)
                FloatingWindow.Online ->
                    pinnedOn(SearchDomain.Kind.AppSetting.name + "/" + SearchDomain.AppSettingEntry.Online.name, SearchDomain.AddedAction.OnlineControl)
                FloatingWindow.DefaultSubtree ->
                    pinnedOn(SearchDomain.Kind.AppSetting.name + "/" + SearchDomain.AppSettingEntry.DefaultSubtree.name, SearchDomain.AddedAction.DefaultSubtreeTree)
                else -> null
            }
            return config?.let { SearchDomain.withDefaultSort(it.copy(pageTypesOnly = false)) }
        }
        fun openWindowOnItsPage(
            kind: FloatingWindow,
            asked: String? = null,
            asCopy: Boolean = false,
            atBack: Boolean = false,
            matches: ((String) -> Boolean)? = null,
        ): String {
            // User rule 2026-11-27: a Search window opens with its context's defaults as the account has them, under what
            // the opening says ([org.example.project.scheduler.domain.ContextDomain.opened]) — the one funnel of a window.
            val config =
                if (kind != FloatingWindow.Search || asked == null) asked
                else SearchDomain.Config.decode(asked)
                    ?.let { org.example.project.scheduler.domain.ContextDomain.opened(org.example.project.scheduler.domain.ContextDomain.effectiveDefaults(vm.state.value), it) }
                    ?.encode() ?: asked
            // User rule 2026-11-25 (*"the search window is the only window of the app"*): these windows are Search windows
            // set for what they showed ([lateralAsSearch]) — the one open is brought back, else one opens.
            lateralAsSearch(kind)?.let { search ->
                if (search.added.isEmpty()) return openWindowOnItsPage(FloatingWindow.Search, search.encode(), atBack = atBack)
                // One holding an element (the Sleep period, the Online setting, the Default sub-tree) is matched by it — two
                // app settings' windows share their search (checked on the desktop 2026-11-26: Default sub-tree brought
                // back Online's) — and told the row it pins.
                val wanted = search.added.toSet()
                val id = openWindowOnItsPage(
                    FloatingWindow.Search, search.encode(), atBack = atBack,
                    matches = { open -> searchConfigOf(open).let { it.kinds == search.kinds && it.added.toSet() == wanted } },
                )
                val held = searchConfigOf(id)
                if (search.pinnedActionRow != null && held.pinnedActionRow != search.pinnedActionRow) {
                    setSearchConfig(id, held.copy(pinnedActionRow = search.pinnedActionRow))
                }
                return id
            }
            // User rule 2026-11-12: "the calendar" is a Search window holding the calendar element — asked for with no
            // configuration, the one open (the focused one first) is brought back, else one opens; asked for with a
            // view ([config]: what a calendar window held, the notifications it shows), the one showing that view.
            if (kind == FloatingWindow.Calendar) {
                val view = config.orEmpty()
                val calendars = calendarWindowIds()
                if (config == null && !atBack) {
                    // Not the notifications window: it shows the calendar beside the notifications it gathers, and is
                    // not "the calendar" (anomaly 2026-11-21: the Calendar button would have taken its sections off).
                    val plain = calendars.filterNot { SearchDomain.isNotificationsWindow(searchConfigOf(it)) }
                    val focused = plain.firstOrNull { historyWindowOfFrame(it) == (schedulerState.focusedWindow to schedulerState.focusedInstance) }
                    (focused ?: plain.firstOrNull())?.let { existing ->
                        presentWindow(FloatingWindow.Search, existing)
                        // User rule 2026-11-12: the calendar button's calendar is locked to now — brought back too.
                        calendarViews[existing]?.setLockNowLine(true) {}
                        return existing
                    }
                }
                // User rule 2026-11-12: the calendar button's opens on the day display ("Lock to now" is on by default).
                val calendar =
                    SearchDomain.calendarWindowConfig().copy(calendarView = view, calendarDayMode = true.takeIf { config == null })
                return openWindowOnItsPage(
                    FloatingWindow.Search, calendar.encode(), asCopy = true, atBack = atBack,
                    matches = { id -> id in calendars && searchConfigOf(id).calendarView == view },
                )
            }
            if (kind == FloatingWindow.TimeSim) {
                if (!isWindowOpen(kind)) setWindowOpen(kind, true)
                focusWindow(kind)
                windowFrames.present(kind.name)
                return kind.name
            }
            val wanted = normalizedWindowConfig(kind, config)
            val open = listOfNotNull(kind.name.takeIf { isWindowOpen(kind) }) + windowCopies.filter { lateralWindowOf(it) == kind }
            open.firstOrNull(matches ?: { sameWindowConfigurations(kind, windowConfigOf(it), wanted) })?.let { existing ->
                presentWindow(kind, existing)
                return existing
            }
            // User rule 2026-11-22: the original's id is given again only to the window it was — closed, and asked for
            // with the configuration it had — never to another window ([org.example.project.ui.WindowIds]).
            val reopensOriginal =
                !isWindowOpen(kind) && !asCopy &&
                    (placements[kind.name]?.config == null || sameWindowConfigurations(kind, windowConfigOf(kind.name), wanted))
            val id =
                if (reopensOriginal) kind.name
                else kind.name + "#" + allocateWindowNumber(kind.name, 2, listOf(kind.name))
            // The configuration held in memory is re-read from the row written here.
            searchConfigs.remove(id)
            searchOpenedConfigs.remove(id)
            configSearches.remove(id)
            calendarConfigs.remove(id)
            // A window closed under this id left its calendar's view behind (its locks released, its zoom): not this one's.
            calendarViews.remove(id)
            if (id == kind.name) {
                updatePlacementById(id) { it.copy(config = config, minimized = false) }
                if (atBack) windowFrames.openAtBack(id)
                setWindowOpen(kind, true)
                if (!atBack) focusWindow(kind)
                return id
            }
            val from = placements[kind.name] ?: WindowPlacement(x = 0f, y = 0f, visible = true)
            val step = COPY_CASCADE_PX * ((id.substringAfter('#').toInt() - 1) % 6)
            updatePlacementById(id) {
                from.copy(x = from.x + step, y = from.y + step, visible = true, minimized = false, config = config)
            }
            if (atBack) windowFrames.openAtBack(id)
            windowCopies.add(id)
            if (!atBack) {
                windowFrames.focus(id)
                historyWindowOf(kind)?.let { vm.dispatch(SchedulerIntent.FocusWindow(it, id.removePrefix(kind.name))) }
            }
            return id
        }
        // What every window button does ([openWindowOnItsPage]), on the page it is pressed on: a window no page owns
        // comes to that page ([windowsAskedOn]) — opened, or brought back from the page it was left on.
        fun openNewWindow(
            kind: FloatingWindow,
            config: String? = null,
            asCopy: Boolean = false,
            atBack: Boolean = false,
            matches: ((String) -> Boolean)? = null,
        ): String {
            val asked = page
            val id = openWindowOnItsPage(kind, config, asCopy, atBack, matches)
            if (kind != FloatingWindow.Search && kind != FloatingWindow.ConfigSearch && kind != FloatingWindow.AddedConfig &&
                kind != FloatingWindow.Calendar
            ) {
                windowsAskedOn[id] = asked
            }
            return id
        }
        // The Search window a configurations window ([FloatingWindow.ConfigSearch], [FloatingWindow.AddedConfig])
        // lists and edits: the one it was opened from — or the original, once that copy is closed.
        fun configTargetOf(configId: String): String =
            configSearchOf(configId).target.takeIf { target ->
                target in windowCopies || placements[target]?.config?.let(ObjectWindowKey::decode) != null
            } ?: FloatingWindow.Search.name
        // User rule 2026-10-18: **a Search window opened from a Search window is linked to it** — what a row opened, an
        // action's "New", "Search every element of the kind", "Blocks on the calendar", "Search its tasks" open. Which
        // window asked is SAID, never guessed: a Search window (and its Added elements configurations window) is handed
        // openers and handlers that run inside [askedFrom] its frame id (`SearchRowOpeners.askedThrough`,
        // `AddedActionHandlers.askedThrough`); the lateral menu's items get the plain ones, so nothing they open is linked.
        val searchAsk = remember { arrayOfNulls<String>(1) }
        // The group of actions a Search window is asked to show, by frame id, until it has taken the ask.
        val searchActionReveals = remember { mutableStateMapOf<String, String>() }
        fun askedFrom(source: String): (() -> Unit) -> Unit = { block ->
            val before = searchAsk[0]
            searchAsk[0] = source
            try { block() } finally { searchAsk[0] = before }
        }
        fun searchSource(): String? =
            searchAsk[0]?.takeIf { (it == FloatingWindow.Search.name && isWindowOpen(FloatingWindow.Search)) || it in windowCopies }
        // [config] opened as a Search window linked to the window it was asked from ([SearchDomain.linkedConfig]).
        fun openLinkedSearch(config: SearchDomain.Config): String {
            val linked = searchSource()?.let { source -> SearchDomain.linkedConfig(config, source, searchConfigOf(source)) } ?: config
            return openNewWindow(FloatingWindow.Search, linked.encode())
        }
        // User rule 2026-11-25: a Search window on [config]'s added elements, to show one of their rows (pinned) and the
        // blocks checked: the one open on those same elements is brought back and told them, else one opens. Matched by
        // its elements, not its search alone — two tasks' windows share their search and are two windows.
        fun openPinnedSearch(config: SearchDomain.Config): String {
            val linked = searchSource()?.let { source -> SearchDomain.linkedConfig(config, source, searchConfigOf(source)) } ?: config
            val wanted = config.added.toSet()
            val id = openNewWindow(
                FloatingWindow.Search, linked.encode(),
                matches = { open -> searchConfigOf(open).let { it.kinds == config.kinds && it.added.toSet() == wanted } },
            )
            val held = searchConfigOf(id)
            val told = held.copy(pinnedActionRow = config.pinnedActionRow ?: held.pinnedActionRow, pickedBlocks = config.pickedBlocks.ifEmpty { held.pickedBlocks })
            if (told != held) setSearchConfig(id, told)
            return id
        }
        windowPageOf = { frameId ->
            // A global window is on every page: the one shown (user rule 2026-10-18).
            if (frameId in globalWindows) page
            else when (lateralWindowOf(frameId)) {
                FloatingWindow.Search -> pageOfSearch(searchConfigOf(frameId).page)
                FloatingWindow.ConfigSearch, FloatingWindow.AddedConfig -> pageOfSearch(searchConfigOf(configTargetOf(frameId)).page)
                else -> windowsAskedOn[frameId] ?: OmniPage.TaskScheduler
            }
        }
        // **EACH Search window has its own configurations window** (anomaly 2026-10-06: two Search windows' buttons
        // led to one and the same window, which the last press re-pointed — the first Search window lost its own).
        // The button brings back the window of [kind] that is on [searchId]; when none is, it opens one — the
        // original where it is not open (keeping what its bar and types were left on), else a copy.
        // Returns the frame id of the window opened or brought back.
        fun openConfigurationsOf(kind: FloatingWindow, searchId: String): String {
            val open = listOfNotNull(kind.name.takeIf { isWindowOpen(kind) }) + windowCopies.filter { lateralWindowOf(it) == kind }
            open.firstOrNull { configTargetOf(it) == searchId }?.let { existing ->
                presentWindow(kind, existing)
                return existing
            }
            val own = if (isWindowOpen(kind)) SearchDomain.ConfigurationSearch() else configSearchOf(kind.name)
            return openNewWindow(kind, own.copy(target = searchId).encode())
        }
        // User rule 2026-11-15: **a ▾ configurations pop-up dragged by its head, or asked by one of its head's window
        // buttons, becomes its Search window's configurations window** ([org.example.project.ui.PopupDetacher]): opened
        // or brought back where the pop-up stood, at its size, then filled, reduced, maximized or duplicated as asked.
        // The window [id] of [kind], opened for a pop-up that became it: where the pop-up stood, at its size, then as asked.
        // The lateral menu's buttons, made further down: what a pop-up's ☆ adds a button for its window with.
        val menuButtonsLater = remember { arrayOfNulls<org.example.project.ui.MenuButtonHost>(1) }
        // [title]: the window's own; [name], what the pop-up's head was renamed to.
        fun placeDetached(
            kind: FloatingWindow,
            id: String,
            bounds: Rect,
            how: org.example.project.ui.DetachedAs,
            title: String,
            name: String?,
        ): org.example.project.ui.DetachedDrag {
            val size = Size(
                bounds.width.coerceAtLeast(org.example.project.ui.MIN_WINDOW_WIDTH_PX),
                bounds.height.coerceAtLeast(org.example.project.ui.MIN_WINDOW_HEIGHT_PX),
            )
            val dragged = how == org.example.project.ui.DetachedAs.Moved
            // Placed by its frame against its own container ([org.example.project.ui.WindowFrameState.placeTopLeftAt]);
            // its geometry kept at once for a button, at the drag's end for a drag.
            windowFrames.placeAt(id, bounds.topLeft, size, commit = !dragged) { frame ->
                when (how) {
                    org.example.project.ui.DetachedAs.FillWidth -> frame.setFillWidth(true)
                    org.example.project.ui.DetachedAs.FillHeight -> frame.setFillHeight(true)
                    org.example.project.ui.DetachedAs.Reduced -> frame.minimize()
                    org.example.project.ui.DetachedAs.Maximized -> frame.toggleMaximize()
                    org.example.project.ui.DetachedAs.Moved, org.example.project.ui.DetachedAs.Duplicated,
                    org.example.project.ui.DetachedAs.AddedToMenu -> Unit
                }
            }
            name?.let { windowFrames.rename(id, it, title) }
            if (how == org.example.project.ui.DetachedAs.AddedToMenu) {
                menuButtonsLater[0]?.takeIf { it.canAdd(id) }?.add(id, name ?: title, id)
            }
            if (how == org.example.project.ui.DetachedAs.Duplicated) duplicateWindow(kind, id)
            // The rest of the drag carries the window ([org.example.project.ui.DetachedDrag]).
            var topLeft = bounds.topLeft
            var shown = size
            return org.example.project.ui.DetachedDrag(
                moveBy = { delta ->
                    topLeft += delta
                    windowFrames.placeAt(id, topLeft, shown, commit = false)
                },
                done = { if (dragged) windowFrames.placeAt(id, topLeft, shown, commit = true) },
                // docs/general/window_row.md (*"Every window is resizable"*): the pop-up's edge stuck to its caller dragged — the window
                // it became, resized by that edge, the opposite one staying.
                resizeBy = { edge, d ->
                    val minW = org.example.project.ui.MIN_WINDOW_WIDTH_PX
                    val minH = org.example.project.ui.MIN_WINDOW_HEIGHT_PX
                    when (edge) {
                        org.example.project.ui.PopupEdge.Left -> {
                            val w = (shown.width - d.x).coerceAtLeast(minW)
                            topLeft = Offset(topLeft.x + shown.width - w, topLeft.y)
                            shown = Size(w, shown.height)
                        }
                        org.example.project.ui.PopupEdge.Top -> {
                            val h = (shown.height - d.y).coerceAtLeast(minH)
                            topLeft = Offset(topLeft.x, topLeft.y + shown.height - h)
                            shown = Size(shown.width, h)
                        }
                        org.example.project.ui.PopupEdge.Right -> shown = Size((shown.width + d.x).coerceAtLeast(minW), shown.height)
                        org.example.project.ui.PopupEdge.Bottom -> shown = Size(shown.width, (shown.height + d.y).coerceAtLeast(minH))
                    }
                    windowFrames.placeAt(id, topLeft, shown, commit = false)
                },
            )
        }
        val detachPopup = rememberUpdatedState { searchId: String, bounds: Rect, how: org.example.project.ui.DetachedAs, name: String? ->
            val id = openConfigurationsOf(FloatingWindow.ConfigSearch, searchId)
            placeDetached(FloatingWindow.ConfigSearch, id, bounds, how, FloatingWindow.ConfigSearch.title, name)
        }
        // A Search pop-up (a field's: the "List of parents") becomes a Search window of its own, beside the user's.
        val detachSearchPopup = rememberUpdatedState { config: SearchDomain.Config, bounds: Rect, how: org.example.project.ui.DetachedAs, name: String?, given: androidx.compose.runtime.State<org.example.project.ui.SearchOptions>?, parts: org.example.project.ui.SearchSplits? ->
            // Anomaly 2026-11-26 (*"must actually drag an exact copy of B, and the real B stays"*): always a NEW window —
            // never one already open with the same configuration, which was brought back and carried by the drag (an
            // actions section's copy is its window's configuration: the window itself was moved).
            val id = openNewWindow(FloatingWindow.Search, config.encode(), asCopy = true, matches = { false })
            // Anomaly 2026-11-25: a menu become a window lists the entries it was given, while the app runs.
            if (given != null) givenSearchRows[id] = given
            // User rule 2026-11-15: *"if the search bar was not in the window because taken care by the caller that was a
            // text field, then it must appear in the window"* — the window opens whole, its bar included, whatever a
            // window of that id was last left showing.
            // Anomaly 2026-11-25: what the pop-up showed, when it says (its bar shown, its head too); else the whole window.
            searchSplits[id] = parts?.copy(headerRemoved = false, barRemoved = false) ?: org.example.project.ui.SearchSplits()
            placeDetached(FloatingWindow.Search, id, bounds, how, SearchDomain.windowTitle(config), name)
        }
        val popupDetacher = remember {
            org.example.project.ui.PopupDetacher(
                canDetach = { lateralWindowOf(it) == FloatingWindow.Search },
                detach = { searchId, bounds, how, name -> detachPopup.value(searchId, bounds, how, name) },
                detachSearch = { config, bounds, how, name, parts -> detachSearchPopup.value(config, bounds, how, name, null, parts) },
                detachGiven = { config, options, bounds, how, name, parts -> detachSearchPopup.value(config, bounds, how, name, options, parts) },
            )
        }
        // The calendar's "add…" ([add]) or "edit…" at [atMillis]: the Search window a previous one opened, moved to
        // this right-click with the matching filter on and the other off — its added elements and the rest of its
        // configuration kept, its types those the filter is about — or a new one ([SearchDomain.calendarAddConfig],
        // [SearchDomain.calendarAtConfig]).
        // User rule 2026-10-04: **the notifications window.** A notification — written, spoken or both — that fires
        // while the app is NOT in focus brings up a Search window on the notifications posted since the app lost the
        // focus (`SearchDomain.notificationsConfig`), in front and focused, so it is what the user comes back to. The
        // window stays and goes on gathering until the user closes it; the next one starts at the next loss of focus.
        // "That window" is the one opened here, held by its frame id (after a restart: the one still open with that
        // kind of configuration) — closing another Search window that shows the same thing ends nothing.
        // Event-driven: the log growing and the focus changing are the only things that ask (never a timer). The
        // app counts as out of focus from its start until it first has the focus.
        var notificationsWindowId by remember { mutableStateOf<String?>(null) }
        var unfocusedSinceMillis by remember { mutableStateOf<Long?>(clock.nowMillis()) }
        var notificationAnsweredAtMillis by remember { mutableStateOf<Long?>(null) }
        // **Whether the APP has the focus is the platform's to say** (anomaly 2026-10-07: the window opened while the
        // user was on the calendar). `isWindowFocused` is not that: it turns false whenever something INSIDE the app
        // takes the keyboard off the main content — a right-click menu, a drop-down — so a menu left open made every
        // notification "one that fired while the app was out of focus". The entry point injects the real answer
        // ([LocalAppInFocus]: on the desktop, whether any window of the app is the active one); only where none is
        // injected is the window's own flag read.
        val appFocused = LocalAppInFocus.current ?: LocalWindowInfo.current.isWindowFocused
        val lastNotificationAtMillis = schedulerState.notificationLog.lastOrNull()?.timeMillis
        fun openSearchFrames(): List<String> =
            listOfNotNull(FloatingWindow.Search.name.takeIf { isWindowOpen(FloatingWindow.Search) }) +
                windowCopies.filter { lateralWindowOf(it) == FloatingWindow.Search }
        // A window closed forgets what was selected in it.
        val searchFramesOpen = openSearchFrames().toSet()
        LaunchedEffect(searchFramesOpen) { sectionSelections.keepOnly(searchFramesOpen) }
        val notificationsWindowOpen = notificationsWindowId?.let { it in openSearchFrames() }
        // The window bar's tab of a window opened from another stands beside that one's, a line under the two (user
        // rule 2026-10-06, `WindowTabGroups`): a configurations window's Search window, and a Search window the
        // calendar's right-click opened beside the calendar's window (user rule 2026-11-12: a Search window too).
        windowFrames.tabParentOf = { frameId ->
            when (lateralWindowOf(frameId)) {
                FloatingWindow.ConfigSearch, FloatingWindow.AddedConfig -> configTargetOf(frameId)
                // The Search window it was opened from while that one is open (user rule 2026-10-18), else the calendar
                // whose right-click opened it.
                FloatingWindow.Search ->
                    searchConfigOf(frameId).let { config ->
                        config.openedFrom?.takeIf { it != frameId && it in openSearchFrames() }
                            ?: calendarWindowIds().firstOrNull { it != frameId }?.takeIf { config.calendarClickMillis != null }
                    }
                else -> null
            }
        }
        LaunchedEffect(appFocused, lastNotificationAtMillis) {
            if (!appFocused && unfocusedSinceMillis == null) unfocusedSinceMillis = clock.nowMillis()
            val since = unfocusedSinceMillis
            if (since != null && SearchDomain.notificationsWindowOwed(lastNotificationAtMillis, since, notificationAnsweredAtMillis)) {
                notificationAnsweredAtMillis = lastNotificationAtMillis
                // scripts/collect-diagnostics.bat: why the window came up — the notification it answers, and since
                // when the app says it was out of focus.
                Diagnostics.log(
                    "unfocused notif window: a notification at ${Diagnostics.formatInstant(lastNotificationAtMillis ?: since)} " +
                        "fired with the app out of focus since ${Diagnostics.formatInstant(since)}",
                )
                val open = openSearchFrames()
                // The window already gathering (held, or left open across a restart) is brought back in front; else a
                // new one opens on what fired since the focus was lost. One the user CHANGED since (its search
                // configuration or its added elements) is theirs now: it stays as it is and a new one opens beside it.
                fun gathering(id: String) = SearchDomain.isUntouchedNotificationsWindow(searchConfigOf(id), org.example.project.scheduler.domain.ContextDomain.effectiveDefaults(vm.state.value))
                val standing = notificationsWindowId?.takeIf { it in open && gathering(it) }
                    ?: open.firstOrNull { gathering(it) }
                // User rule 2026-11-12: the notifications are in its result list, and its calendar shows them as chips.
                if (standing != null) {
                    val config = searchConfigOf(standing)
                    val ids =
                        SearchDomain.notificationKeysSince(schedulerState.notificationLog, config.filters.notificationsSinceMillis ?: since)
                            .map { it.substringAfter('/') }
                    // User rule 2026-11-12: its calendar shows what it gathered — the app's own gathering, no History Unit.
                    val view = CalendarNotifications.WindowConfig.decode(config.calendarView)
                    if (view.notifications != ids) {
                        val gathered = config.copy(calendarView = view.copy(notifications = ids).encode())
                        searchConfigs[standing] = gathered
                        updatePlacementById(standing) { it.copy(config = gathered.encode()) }
                    }
                    // User rule 2026-10-18: it comes back on every page, at the BOTTOM of the focus rank, not focused.
                    setWindowsGlobal(listOf(standing), true)
                    windowFrames.sendToBack(standing)
                    notificationsWindowId = standing
                } else {
                    // User rule 2026-11-12: ONE Search window — the notifications in its search section, the calendar
                    // element added, and the calendar, showing them as chips, in its actions section. A copy, so it takes
                    // the place of no window the user keeps; on every page, at the back, not focused.
                    val ids = SearchDomain.notificationKeysSince(schedulerState.notificationLog, since).map { it.substringAfter('/') }
                    val id =
                        openNewWindow(
                            FloatingWindow.Search, SearchDomain.notificationsWindowConfig(since, ids).encode(), asCopy = true,
                            atBack = true,
                        )
                    // User rule 2026-11-15: *"The unfocused notif window must hide its 'added elements' list by default"* —
                    // as its background menu's "Hide the added elements" does; that menu shows it again.
                    searchSplits[id] = org.example.project.ui.SearchSplits(addedRemoved = true)
                    setWindowsGlobal(listOf(id), true)
                    engineScope.launch {
                        repeat(2) { withFrameNanos { } }
                        windowFrames.sendToBack(id)
                    }
                    notificationsWindowId = id
                }
            }
            // Back in focus: what fired meanwhile has been answered above, and the next stretch starts when it leaves.
            if (appFocused) unfocusedSinceMillis = null
        }
        // Closed: it is no longer held, and the next loss of focus starts a new one.
        LaunchedEffect(notificationsWindowOpen) {
            if (notificationsWindowOpen == false) notificationsWindowId = null
        }

        // User rule 2026-10-12: a window's chord was struck (the app is already coming to the front): the focus goes
        // to the window it is mapped to. Open — brought back as a click on its tab brings it; a lateral-menu window
        // that is closed is opened; a closed copy leads to its kind's window; a closed per-object window to nothing.
        fun presentMappedWindow(id: String) {
            val kind = lateralWindowOf(id)
            when {
                windowFrames.registrations.any { it.id == id } -> if (kind != null) presentWindow(kind, id) else windowFrames.present(id)
                kind != null && id == kind.name -> {
                    setWindowOpen(kind, true)
                    focusWindow(kind)
                    windowFrames.present(id)
                }
                kind != null -> openNewWindow(kind)
            }
        }
        // Every window a chord can be mapped to, frame id to the name it goes by: the lateral menu's, open or not,
        // then the other open ones (copies, per-object windows) by their tab's name, then what is still mapped.
        fun shortcutWindowTitles(): List<Pair<String, String>> {
            val lateral = FloatingWindow.entries.filter { it != FloatingWindow.TimeSim }.map { it.name to it.title }
            val open = windowFrames.registrations.map { it.id to windowFrames.tabTitleOf(it) }
            val names = lateral.toMap() + open.toMap()
            return (lateral.map { it.first } + open.map { it.first } + windowShortcuts.mapNotNull { it.window }).distinct()
                .map { id -> id to (names[id] ?: "$id (closed)") }
        }
        val presentMapped by rememberUpdatedState(::presentMappedWindow)
        LaunchedEffect(windowChordPresses) {
            windowChordPresses.collect { chord ->
                org.example.project.ui.WindowShortcuts.windowOf(windowShortcuts, chord)?.let { presentMapped(it) }
            }
        }

        // The Search windows (by frame id) whose type selector opens deployed once they show — the calendar's "add…".
        // A one-shot: the window takes its id off as it deploys the drop-down. Compose-only.
        val searchKindsToDeploy = remember { mutableStateListOf<String>() }
        fun openCalendarSearch(atMillis: Long, add: Boolean) {
            val search = FloatingWindow.Search
            val open = listOfNotNull(search.name.takeIf { isWindowOpen(search) }) + windowCopies.filter { lateralWindowOf(it) == search }
            val existing = open.firstOrNull { searchConfigOf(it).calendarClickMillis != null }
            val fresh = if (add) SearchDomain.calendarAddConfig(atMillis) else SearchDomain.calendarAtConfig(atMillis)
            if (existing == null) {
                val id = openNewWindow(search, fresh.encode())
                // "add…" opens with the type selector deployed, so the types are picked right away (user rule 2026-10-01).
                if (add) searchKindsToDeploy.add(id)
                return
            }
            if (add) searchKindsToDeploy.add(existing)
            val config = searchConfigOf(existing)
            val moved =
                config.copy(
                    kinds = fresh.kinds,
                    // "add…": the actions section's search bar holds what it is for (user rule 2026-10-11).
                    actionSearch = if (add) fresh.actionSearch else config.actionSearch,
                    // "edit…" lists what is there in the hover bubble's order (user rule 2026-10-02).
                    sorts = if (add) config.sorts else SearchDomain.withCalendarBubbleSort(config.sorts),
                    filters = config.filters.copy(
                        calendarAddOn = add,
                        calendarAddAtMillis = if (add) atMillis else config.filters.calendarAddAtMillis,
                        calendarAtOn = !add,
                        calendarAtMillis = if (add) config.filters.calendarAtMillis else atMillis,
                    ).let { moved ->
                        // "edit…": the boxes' window is the right-click too (user rule 2026-10-11).
                        if (add) moved else SearchDomain.withBoxesAt(moved, atMillis)
                    },
                    calendarClickMillis = atMillis,
                )
            setSearchConfig(existing, moved)
            // The window is opened anew on this right-click: what its Reset goes back to.
            searchOpenedConfigs[existing] = moved
            // …and the windows opened from it, and from those, are about this right-click too: their "Right-click time".
            val linked = HashSet<String>().apply { add(existing) }
            var grew = true
            while (grew) {
                grew = false
                for (id in open) {
                    if (id !in linked && searchConfigOf(id).openedFrom in linked) {
                        linked += id
                        grew = true
                        setSearchConfig(id, searchConfigOf(id).copy(calendarClickMillis = atMillis))
                    }
                }
            }
            presentWindow(search, existing)
        }
        openElementSearch = { kind, id -> openLinkedSearch(SearchDomain.elementSearchConfig(kind, id)) }
        // A Search window on [tasks], its row [pinnedOf] picks pinned ([SearchDomain.Config.pinnedActionRow]).
        fun openPinnedTaskSearch(tasks: List<TaskId>, pinnedOf: (List<SearchDomain.Result>) -> String?) {
            val keys = tasks.distinct().map { SearchDomain.Kind.Task.name + "/" + it.value }
            if (keys.isEmpty()) return
            val rows = SearchDomain.resolve(vm.state.value, keys, { emptyMap() })
            val config = SearchDomain.pinnedElementConfig(keys, setOf(SearchDomain.Kind.Task), pinnedOf(rows))
            openPinnedSearch(config)
        }
        // The same block "copy" takes: a deep copy of a multi-selection is every selected cell's task.
        openDeepCopySearch = { cellId ->
            val st = vm.state.value
            val cells = SchedulerDomain.contextMenuCopyTargets(st, st.selectionHolding(cellId), cellId)
            openPinnedTaskSearch(cells.mapNotNull { st.cells[it]?.taskId }, SearchDomain::deepCopyGroupId)
        }
        // A sub-list's table is the "Priority weights" of a task standing in it.
        openWeightSearch = { listId ->
            val st = vm.state.value
            val task = st.lists[listId]?.cellIds?.firstNotNullOfOrNull { st.cells[it]?.taskId }
            if (task == null) appMessage = "This sub-list holds no task yet."
            else {
                val keys = listOf(SearchDomain.Kind.Task.name + "/" + task.value)
                val rows = SearchDomain.resolve(vm.state.value, keys, { emptyMap() })
                val id = openPinnedSearch(
                    SearchDomain.pinnedElementConfig(keys, setOf(SearchDomain.Kind.Task), SearchDomain.actionRowId(rows, SearchDomain.AddedAction.TaskPriorityWeights)),
                )
                // User 2026-12-01: *"When the user clicks on the absolute priority on the task row, it opens the priority weights
                // table in a pop-up window that only shows the actions section"* — the search and the added elements removed,
                // as the default Calendar button's window ([org.example.project.ui.SearchSplits.actionsOnly]).
                searchSplits[id] = org.example.project.ui.SearchSplits.actionsOnly(searchSplits[id] ?: org.example.project.ui.SearchSplits())
                saveWindowSections()
            }
        }
        openBlocksSearch = { owner, blockIds ->
            val kind = SearchDomain.Kind.entries.firstOrNull { owner.startsWith(it.name + "/") }
            if (kind != null) {
                val rows = SearchDomain.resolve(vm.state.value, listOf(owner), { emptyMap() })
                openPinnedSearch(
                    SearchDomain.pinnedElementConfig(
                        listOf(owner), setOf(kind), SearchDomain.taggedGroupId(rows, SearchDomain.BLOCKS_GROUP), blockIds.toSet(),
                    ),
                )
            }
        }
        openDefaultsSearch = { kind ->
            val made = when (kind) {
                ObjectWindowKey.Kind.AlarmDefaults -> SearchDomain.Kind.Alarm
                ObjectWindowKey.Kind.TimerDefaults -> SearchDomain.Kind.Timer
                ObjectWindowKey.Kind.ReminderDefaults -> SearchDomain.Kind.Reminder
                else -> null
            }
            if (made != null) {
                val key = SearchDomain.Kind.Creation.name + "/" + made.name
                val rows = SearchDomain.resolve(vm.state.value, listOf(key), { emptyMap() })
                openPinnedSearch(
                    SearchDomain.pinnedElementConfig(listOf(key), setOf(SearchDomain.Kind.Creation), SearchDomain.groupIdOf(rows, key)),
                )
            }
        }
        openRelativeSearch = { cellId ->
            vm.state.value.cells[cellId]?.taskId?.let { task ->
                openPinnedTaskSearch(listOf(task)) { SearchDomain.actionRowId(it, SearchDomain.AddedAction.TaskRelativePriority) }
            }
        }
        // User rule 2026-11-25: a left-side menu window that became a Search window ([lateralAsSearch]), asked open by any
        // path — a flag set by a menu entry, a window left open before the update — opens that Search window instead.
        val searchLaterals = FloatingWindow.entries.filter { lateralAsSearch(it) != null }
        LaunchedEffect(historyManagerOpen, sleepWindowOpen, alarmWindowOpen, taskRelationsWindowOpen, categoriesWindowOpen, shortcutsWindowOpen, onlineWindowOpen, defaultSubtreeWindowOpen) {
            for (kind in searchLaterals) {
                if (!isWindowOpen(kind)) continue
                setWindowOpen(kind, false)
                updatePlacementById(kind.name) { it.copy(visible = false) }
                openWindowOnItsPage(kind)
            }
        }
        // A window button that is NOT in the lateral menu (the default sub-tree's, atop the task tree window): open
        // it (and focus) when closed; close it when it is the window being worked in; otherwise bring it back to the
        // front and the focus without closing.
        fun onMenuWindowClicked(id: FloatingWindow, setOpen: (Boolean) -> Unit) {
            when {
                !isWindowOpen(id) -> {
                    setOpen(true)
                    focusWindow(id)
                }
                focusedWindow() == id -> setOpen(false)
                else -> focusWindow(id)
            }
        }

        // What a menu button keeps of the window [frameId] — made by its ☆ or updated: where it stands, its sections
        // ([windowLayoutOf]), a Search window's open rows (user rule 2026-11-19), and [config] when given.
        fun keptWindowState(buttons: List<CustomMenuButton>, buttonId: String, frameId: String, config: String?): List<CustomMenuButton> {
            val rows = searchSplits[frameId]?.takeIf { lateralWindowOf(frameId) == FloatingWindow.Search }
                ?.let(org.example.project.ui.ButtonExpandedRows::of)
            return CustomMenuButtons.updated(buttons, buttonId, config, windowLayoutOf(frameId), rows)
        }
        // PRD §7: a button made from a window's head (☆): at the bottom of the menu, its title open for typing
        // with a default name all selected — a lateral-menu window's own title (a copy's followed by its number,
        // like its frame id), a per-object window's object and what it is ("Tea timer").
        fun addMenuButton(key: String, title: String, frameId: String? = null) {
            val objectKey = ObjectWindowKey.decode(key)
            val kind = lateralWindowOf(key)
            // Named after what it opens — a new window of that kind, not this copy of it.
            val name = objectKey?.buttonTitle(schedulerState) ?: kind?.title ?: title
            val savedConfig = frameId?.let(::windowConfigOf) ?: windowConfigOf(key)
            val (added, id) = CustomMenuButtons.added(menuButtons, key, name, savedConfig)
            // Anomaly 2026-11-21 (*"I save a window that has the search result and the added elements list sections
            // hidden, but when I click the created button, it opens the window with both sections showing"*): the button
            // keeps the window as it stands when it is made, not only once updated — its layout, its sections, its open rows.
            val list = frameId?.let { keptWindowState(added, id, it, config = null) } ?: added
            setMenuButtons(list)
            // The window it was made from is its window: the head's "Remove from menu" finds it there.
            if (frameId != null) menuButtonWindows[id] = frameId
            editingMenuButton = id
            // The field has to be seen to be typed in: the menu opens, scrolled to its end.
            menuCollapsed = false
            menuButtonAdded++
        }
        // "add in the left-side menu", for a control: at the bottom, the menu open and scrolled to it. One that is
        // there already is only shown.
        menuCustomizer.addAction = { action, title, config ->
            setMenuButtons(CustomMenuButtons.addedAction(menuButtons, action, title, config).first)
            menuCollapsed = false
            menuButtonAdded++
        }
        menuCustomizer.add = { control ->
            val (list, _) = CustomMenuButtons.addedControl(menuButtons, control)
            if (list != menuButtons) setMenuButtons(list)
            menuCollapsed = false
            menuButtonAdded++
        }
        // Every window the app can open by its frame id gets the ☆: the lateral-menu windows and their copies. A
        // per-object window about an object with a stable id brings its own key ([ObjectWindowKey]).
        // User rule 2026-10-15, the head's "Remove from menu": the buttons that are this window's — the one that opened it
        // or that its ☆ made ([menuButtonWindows]), else, after a restart, the button it is named after and opens it.
        fun menuButtonsOf(frameId: String): List<CustomMenuButton> {
            val key = windowFrames.registrations.firstOrNull { it.id == frameId }?.menuKey
            val name = windowFrames.tabTitles[frameId]
            return menuButtons.filter { button ->
                menuButtonWindows[button.id] == frameId || (key != null && button.windowId == key && button.title == name)
            }
        }
        val menuButtonHost = remember {
            MenuButtonHost(
                canAdd = { lateralWindowOf(it) != null },
                add = { key, title, frameId -> addMenuButton(key, title, frameId) },
                has = { menuButtonsOf(it).isNotEmpty() },
                remove = { frameId ->
                    val gone = menuButtonsOf(frameId)
                    if (gone.isNotEmpty()) {
                        val ids = gone.mapTo(HashSet()) { it.id }
                        setMenuButtons(ids.fold(menuButtons, CustomMenuButtons::removed))
                        ids.forEach { menuButtonWindows.remove(it); menuButtonOpenedLayouts.remove(it) }
                        // The window was named after its button: without it, it is called what it says again.
                        if (gone.any { it.title == windowFrames.tabTitles[frameId] }) {
                            windowFrames.tabTitles.remove(frameId)
                            saveTabTitles()
                        }
                    }
                },
            )
        }
        menuButtonsLater[0] = menuButtonHost
        // A button the user made (☆) opens its window like every button of the menu ([openNewWindow]): a
        // per-object window on its object — the one open on it already, brought back, when there is one — or a
        // lateral-menu window with the configuration the ☆ saved. A button made before the snapshot existed opens
        // with what its window has now.
        //
        // The window it CREATES has the button's name on its tab (user rule 2026-10-01; [WindowFrameHost.tabTitles]):
        // whichever window registers in the frames after the click and was not there before — a window only brought
        // back keeps its tab as it was.
        // User 2026-12-01: **a new task**, named by the account's naming system ([TaskNaming.newTaskName]) and given the
        // categories of its default configuration - the one way the Search window's "New" and the menu's New task make one.
        // Returns its key, null when none was made.
        fun createTaskElement(): String? {
            val st = vm.state.value
            vm.dispatch(SchedulerIntent.CreatePathlessTask(org.example.project.scheduler.domain.TaskNaming.newTaskName(st)))
            return SearchDomain.newElementKeys(st, vm.state.value, SearchDomain.Kind.Task).firstOrNull()
        }
        fun onMenuButtonClicked(pressed: CustomMenuButton) {
            // User 2026-12-01: a button that makes an element at each press opens a new window on it alone.
            val made = when (pressed.creates) {
                SearchDomain.Kind.Task.name -> createTaskElement() ?: return
                else -> null
            }
            // A global button's Search window opens on the page it is pressed on (user rule 2026-10-18, anomaly
            // 2026-11-04): the global Search button's, that page's own where it keeps none of it.
            val button =
                if (made != null) {
                    val config = SearchDomain.Config.decode(pressed.config) ?: SearchDomain.Config()
                    pressed.copy(config = config.copy(added = listOf(made)).encode())
                } else if (!pressed.global || lateralWindowOf(pressed.windowId) != FloatingWindow.Search) pressed
                else pressed.copy(config = CustomMenuButtons.globalSearchConfig(pressed, page.searchPage))
            // User rule 2026-11-20: a button on the Life context md element alone (the default one until 2026-12-22) makes it where missing.
            if (SearchDomain.soleMdOf(SearchDomain.Config.decode(button.config)) == org.example.project.scheduler.domain.MdDomain.LIFE_CONTEXT_ID) {
                org.example.project.scheduler.domain.MdDomain.withLifeContext(vm.state.value.mdElements)?.let { vm.dispatch(SchedulerIntent.SetMdElements(it)) }
            }
            val before = windowFrames.registrations.mapTo(HashSet()) { it.id }
            val saved = CustomMenuButtons.decodeLayout(button.layout)
            var asked: String? = null
            ObjectWindowKey.decode(button.windowId)?.let { key ->
                openObjectWindow(key.copy(searchConfig = button.config ?: key.searchConfig))
            } ?: run {
                val kind = lateralWindowOf(button.windowId) ?: return
                // User rule 2026-11-05: a "match the whole state" button brings back only a window that is all it keeps
                // (its added elements, its actions, where it stands, its sections, its scrolls); otherwise it opens one.
                val whole: ((String) -> Boolean)? =
                    // A new element is in no window yet: never one brought back.
                    if (made != null) { _ -> false }
                    else if (!CustomMenuButtons.wholeStateOn(pressed)) null
                    else { frameId ->
                        CustomMenuButtons.isSameWindow(
                            button,
                            sameState = sameWindowState(kind, windowConfigOf(frameId), button.config),
                            layout = windowLayoutOf(frameId),
                            opened = menuButtonOpenedLayouts[button.id]?.takeIf { menuButtonWindows[button.id] == frameId },
                        )
                    }
                val id = openNewWindow(kind, button.config, matches = whole)
                asked = id
                menuButtonWindows[button.id] = id
                if (id in before) {
                    // A window with no name its button can give it: one whose name was lost, as a restart could.
                    if (!pressed.global && id !in windowFrames.tabTitles) {
                        windowFrames.tabTitles[id] = button.title
                        saveTabTitles()
                    }
                    // Brought back as it stands: what it looks like now is this button's reference, where it kept none.
                    if (saved == null && button.id !in menuButtonOpenedLayouts) windowLayoutOf(id)?.let { menuButtonOpenedLayouts[button.id] = it }
                } else if (saved != null) {
                    // A new window, put back as the button kept it: its lines now, its place once it has a frame.
                    when (kind) {
                        FloatingWindow.Search ->
                            if (saved.splits.size == 2) {
                                searchSplits[id] =
                                    org.example.project.ui.SearchSplits.of(saved.splits[0], saved.splits[1], saved.hidden)
                                        .copy(scrolls = saved.scrolls)
                            }
                        FloatingWindow.Calendar -> {
                            saved.splits.firstOrNull()?.let { calendarConfigurationWidth = it }
                            if (saved.hidden.isNotEmpty()) calendarSectionsHidden = saved.hidden
                        }
                        else -> Unit
                    }
                    saveWindowSections()
                    updatePlacementById(id) { it.copy(x = saved.x, y = saved.y, width = saved.width, height = saved.height) }
                }
                // User rule 2026-11-19: a new Search window opens with the rows its button keeps open.
                if (id !in before && kind == FloatingWindow.Search) {
                    button.expandedRows?.let { rows ->
                        searchSplits[id] = rows.applyTo(searchSplits[id] ?: org.example.project.ui.SearchSplits())
                        saveWindowSections()
                    }
                    // Its sub-trees' open cells: the button's, else none — never what a closed window under that id had.
                    seedSubtreeCells(id, button.expandedRows?.cells.orEmpty().toSet())
                }
                // User rule 2026-11-21: a Calendar button keeping no layout of its own (the default one) shows a calendar
                // window with its actions section alone, scrolled to its open "Calendar" row: the calendar. The window it
                // brings back too (anomaly, same day: the one left open from before kept its search and added elements).
                if (kind == FloatingWindow.Calendar && saved == null) {
                    searchSplits[id] = org.example.project.ui.SearchSplits.actionsOnly(searchSplits[id] ?: org.example.project.ui.SearchSplits())
                    saveWindowSections()
                    SearchDomain.calendarActionRowId()?.let { searchActionReveals[id] = it }
                }
                // User 2026-12-01: a button saying which sections its new window shows, while it keeps no layout of its own.
                if (kind == FloatingWindow.Search && saved == null && id !in before && button.sections != null) {
                    val splits = searchSplits[id] ?: org.example.project.ui.SearchSplits()
                    searchSplits[id] = when (button.sections) {
                        org.example.project.ui.SECTIONS_RESULTS -> org.example.project.ui.SearchSplits.resultsOnly(splits)
                        else -> org.example.project.ui.SearchSplits.actionsOnly(splits)
                    }
                    saveWindowSections()
                }
            }
            engineScope.launch {
                // A new window registers as it is first composed: within a frame or two of the click.
                repeat(TAB_TITLE_FRAMES) {
                    withFrameNanos { }
                    val created = windowFrames.registrations.map { it.id }.filter { it !in before }
                    if (created.isNotEmpty()) {
                        created.forEach { windowFrames.tabTitles[it] = button.title }
                        saveTabTitles()
                        val id = asked?.takeIf { it in created } ?: created.first()
                        menuButtonWindows[button.id] = id
                        if (saved != null) {
                            windowFrames.registrations.firstOrNull { it.id == id }?.state?.let { frame ->
                                frame.applyLayout(
                                    Offset(saved.x, saved.y),
                                    if (saved.width > 0f && saved.height > 0f) Size(saved.width, saved.height) else frame.size,
                                    frame.fill,
                                    frame.minimized,
                                )
                            }
                        }
                        withFrameNanos { }
                        windowLayoutOf(id)?.let { menuButtonOpenedLayouts[button.id] = it }
                        return@launch
                    }
                }
            }
        }

        // PRD §7 Search, the "window" kind: every window of the app, open or not. Each open window is its own entry
        // — every copy, every per-object window, every notice — read off the frame host, which is what the window
        // bar lists too; a reduced one is "minimized" (in that bar). A lateral-menu window that is not open
        // is one entry more, so it can be found and opened from the list. Read inside the Search window's own
        // scope, so a window opening or being reduced recomposes that window and not `App`.
        // A window's TYPE ([SearchDomain.WindowEntry.type]) and what it is called: a per-object window's by its object
        // kind (the default timer's window is not a timer's), a lateral-menu window's by its kind — a copy included —
        // and anything else by its frame id's base.
        fun objectWindowType(kind: ObjectWindowKey.Kind): String = "object:" + kind.name
        fun objectWindowTypeTitle(kind: ObjectWindowKey.Kind): String = kind.noun.replaceFirstChar { it.uppercaseChar() }
        fun windowTypeOf(window: WindowFrameHost.Registration): Pair<String, String> {
            window.menuKey?.let(ObjectWindowKey::decode)?.let { return objectWindowType(it.kind) to objectWindowTypeTitle(it.kind) }
            lateralWindowOf(window.id)?.let { return it.name to it.title }
            return window.id.substringBefore('#') to window.title
        }
        // User rule 2026-11-22: a Search window's configuration on its row — in one line, and the types it lists.
        fun withConfiguration(entry: SearchDomain.WindowEntry): SearchDomain.WindowEntry {
            if (lateralWindowOf(entry.id) != FloatingWindow.Search) return entry
            val config = searchConfigOf(entry.id)
            return entry.copy(configuration = SearchDomain.windowConfigurationSummary(config), listedKinds = config.kinds)
        }
        // User rule 2026-11-22: a window that existed is never lost — the history still names it. The frame ids this
        // device's units were made in, read once per history (a list of windows is asked for at every recomposition).
        val namedWindowsCache = remember { arrayOf<Any?>(null, emptySet<String>()) }
        fun windowsNamedByHistory(): Set<String> {
            val histories = vm.state.value.histories
            @Suppress("UNCHECKED_CAST")
            if (namedWindowsCache[0] === histories) return namedWindowsCache[1] as Set<String>
            val named = org.example.project.scheduler.state.HistoryCategory.entries
                .flatMap { histories.forCategory(it).units }
                .mapNotNullTo(LinkedHashSet()) { SearchDomain.madeInWindow(it) }
            namedWindowsCache[0] = histories
            namedWindowsCache[1] = named
            return named
        }
        fun searchWindowEntries(): List<SearchDomain.WindowEntry> {
            val open = windowFrames.registrations.map { window ->
                val status = if (window.state.minimized) SearchDomain.WindowStatus.Minimized else SearchDomain.WindowStatus.Open
                val (type, typeTitle) = windowTypeOf(window)
                withConfiguration(SearchDomain.WindowEntry(window.id, window.title, status, type, typeTitle))
            }
            val openIds = open.mapTo(HashSet()) { it.id }
            // User rule 2026-11-22: EVERY window the device has had is an element — the lateral-menu windows and their
            // copies by their rows (open on another page, or closed), the per-object windows by theirs, and the windows
            // only the history still names. A closed one is "not open"; opening its row opens it again, as it was.
            val listed = HashSet(openIds)
            val lateral = (placements.keys + windowCopies + windowsNamedByHistory())
                .filter { id -> lateralWindowOf(id).let { it != null && it != FloatingWindow.Calendar } }
                .sortedBy(SearchDomain::windowIdOrder)
                .filter { listed.add(it) }
                .map { id ->
                    val kind = lateralWindowOf(id)!!
                    val isOpen = if ('#' in id) id in windowCopies else isWindowOpen(kind)
                    val number = id.substringAfter('#', "")
                    withConfiguration(
                        SearchDomain.WindowEntry(
                            id, if (number.isEmpty()) kind.title else "${kind.title} ($number)",
                            if (isOpen) SearchDomain.WindowStatus.Open else SearchDomain.WindowStatus.NotOpen, kind.name, kind.title,
                        ),
                    )
                }
            val objects = (placements.keys + windowsNamedByHistory())
                .filter { id -> id !in VIEW_ROWS && org.example.project.ui.WindowIds.objectWindowOfFrame(id) != null }
                .sortedBy(SearchDomain::windowIdOrder)
                .filter { listed.add(it) }
                .map { id ->
                    val objectKind = placements[id]?.config?.let(ObjectWindowKey::decode)?.kind
                    val (type, typeTitle) =
                        objectKind?.let { objectWindowType(it) to objectWindowTypeTitle(it) }
                            ?: (id.substringBefore('#') to org.example.project.ui.WindowIds.objectWindowOfFrame(id)!!.first.label)
                    val number = id.substringAfter('#', "")
                    SearchDomain.WindowEntry(
                        id, if (number.isEmpty()) typeTitle else "$typeTitle ($number)", SearchDomain.WindowStatus.NotOpen, type, typeTitle,
                    )
                }
            val closed = lateral + objects
            // Every per-object TYPE, for the one-per-type listing — "Timer" and "Default timer" are two types.
            val listedTypes = (open + closed).mapTo(HashSet()) { it.type }
            val types = ObjectWindowKey.Kind.entries
                .filter { it !in ObjectWindowKey.ELEMENT_KINDS && objectWindowType(it) !in listedTypes }
                .map { kind ->
                    SearchDomain.WindowEntry(
                        objectWindowType(kind), objectWindowTypeTitle(kind), SearchDomain.WindowStatus.NotOpen,
                        objectWindowType(kind), objectWindowTypeTitle(kind), placeholder = true,
                    )
                }
            // The chords mapped to a window (user rule 2026-10-12): keyboard-shortcut rows, not windows
            // ([SearchDomain.WindowEntry.mapping]) — the device's, so handed in here with its windows.
            val titles = shortcutWindowTitles().toMap()
            val mapped = windowShortcuts.map { shortcut ->
                SearchDomain.WindowEntry(
                    shortcut.id, shortcut.id, SearchDomain.WindowStatus.NotOpen, type = "window shortcut",
                    mapping = SearchDomain.WindowEntry.WindowChord(shortcut.window?.let { titles[it] ?: it }, shortcut.chord?.chord),
                )
            }
            return open + closed + types + mapped
        }
        fun objectWindowSearchConfigOf(id: String, opened: SearchDomain.Config): SearchDomain.Config {
            val saved =
                placements[id]?.config?.let(ObjectWindowKey::decode)?.searchConfig?.let(SearchDomain.Config::decode)
            val config = saved ?: opened
            searchConfigs[id] = config
            if (id !in searchOpenedConfigs) searchOpenedConfigs[id] = config
            if (saved == null) storeSearchConfig(id, config)
            return config
        }
        @Composable
        fun ObjectWindowSearchConfiguration(
            id: String,
            state: SchedulerState,
            opened: SearchDomain.Config,
            onPickOnCalendar: (SearchDomain.BoxBound) -> Unit,
            content: @Composable () -> Unit,
        ) {
            val config = objectWindowSearchConfigOf(id, opened)
            CompositionLocalProvider(
                org.example.project.ui.LocalArrowSearches provides arrowSearches,
                org.example.project.ui.LocalArrowOwner provides id,
                org.example.project.ui.LocalArrowRoot provides id,
                content = content,
            )
        }
        // PRD §7 Search, a "creation" row (user spec 2026-09-26): a new element of [kind], made the way that kind's
        // own "+ New …" makes it — through the same intents and the account's default configuration — and opened in
        // its window. A new WINDOW is a Search window listing the window types.
        // User rule 2026-11-01: a creation row, or the actions' "New" button of any kind, pressed in a Search window: the new
        // element joins THAT window's added elements ([showCreated]). A press from nowhere's list (the left-side menu's) opens
        // a Search window on it.
        // [from]: the element whose group's "New" made it (user rule 2026-10-18) — what a new alarm's or reminder's
        // date and time may be taken from ([NewElementTimes]); null when made from anywhere else.
        fun showCreated(kind: SearchDomain.Kind, id: String) {
            val source = searchSource() ?: return openElementSearch(kind, id)
            val key = kind.name + "/" + id
            val config = searchConfigOf(source)
            val next = config.copy(added = SearchDomain.withAdded(config.added, listOf(key)))
            val rows = SearchDomain.resolve(vm.state.value, next.added, { emptyMap() }, searchWindowEntries(), schedulerRuns, claudeLogs)
            val shown = rows.firstOrNull { SearchDomain.keyOf(it) == key }?.let { SearchDomain.withOnlyGroupsOf(next, rows, it) }
            setSearchConfig(source, shown?.first ?: next)
            shown?.second?.let { group -> searchActionReveals[source] = group }
        }
        // User rule 2026-11-01: a workplace setup's row applies it. It has no button there to say what stops it, so a setup
        // that cannot be applied or failed joins the window that asked, its Apply button and what that button says in view.
        val workplaceRuns = remember { org.example.project.ui.WorkplaceRuns() }
        fun applyWorkplaceSetup(id: String) {
            val setup = vm.state.value.workplaceSetups.firstOrNull { it.id == id } ?: return
            // A setup applies what stands under it (user rule 2026-11-02). Applying is all it does: it adds the setup
            // to no window's added elements (anomaly 2026-11-03: a double-click on its row did, through `showCreated`,
            // the "New" path).
            val family = org.example.project.scheduler.domain.ElementTree.workplaceFamily(vm.state.value, setup.id)
            if (family.any(workplaceRuns::canApply)) workplaceRuns.applyAll(family) {}
        }
        fun createElement(kind: SearchDomain.Kind, from: SearchDomain.Result? = null) {
            org.example.project.scheduler.platform.Diagnostics.log("new element asked: " + kind.name + " from " + searchSource())
            val fromId = (from as? SearchDomain.ItemResult)?.takeIf { it.kind == kind }?.id
            val st = vm.state.value
            val now = clock.nowMillis()
            val minutes = Instant.fromEpochMilliseconds(now).toLocalDateTime(tz).let { it.hour * 60 + it.minute }
            fun unique(base: String, taken: Collection<String>): String =
                generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base $it" }
                    .first { name -> taken.none { it.equals(name, ignoreCase = true) } }
            when (kind) {
                // PRD §9 (user rule 2026-10-03): a new task has NO path — it is made to be given a set of tasks.
                SearchDomain.Kind.Task -> {
                    createTaskElement()?.let { key ->
                        showCreated(SearchDomain.Kind.Task, key.removePrefix(SearchDomain.Kind.Task.name + "/"))
                    }
                }
                SearchDomain.Kind.Category -> {
                    val title = unique("New category", st.categories.map { it.title })
                    vm.dispatch(SchedulerIntent.CreateCategory(title))
                    vm.state.value.categories.firstOrNull { it.title == title }?.let {
                        showCreated(SearchDomain.Kind.Category, it.id.value)
                    }
                }
                SearchDomain.Kind.RestrictivePeriod -> {
                    val name = unique("New period", st.allPeriodKinds)
                    vm.dispatch(SchedulerIntent.AddPeriodKind(name))
                    if (name in vm.state.value.allPeriodKinds) showCreated(SearchDomain.Kind.RestrictivePeriod, name)
                }
                SearchDomain.Kind.Alarm -> {
                    val id = AlarmDomain.mintAlarmId(st.alarms.map { it.id })
                    val source = st.alarms.firstOrNull { it.id == fromId }
                    vm.dispatch(
                        SchedulerIntent.SetAlarms(st.alarms + NewElementDefaults.newAlarm(st.newAlarmDefaults, st.newAlarmTimes, id, now, tz, source)),
                    )
                    showCreated(SearchDomain.Kind.Alarm, id)
                }
                SearchDomain.Kind.Timer -> {
                    val id = TimerDomain.mintTimerId(st.timers.map { it.id })
                    vm.dispatch(SchedulerIntent.SetTimers(st.timers + NewElementDefaults.newTimer(st.newTimerDefaults, id)))
                    showCreated(SearchDomain.Kind.Timer, id)
                }
                // User rule 2026-11-19: an md element, associated with nothing until an element's "Md elements" takes it.
                SearchDomain.Kind.Md -> {
                    val id = org.example.project.scheduler.domain.MdDomain.mintId(st.mdElements.map { it.id })
                    vm.dispatch(SchedulerIntent.SetMdElements(st.mdElements + org.example.project.scheduler.domain.MdElement(id = id)))
                    showCreated(SearchDomain.Kind.Md, id)
                }
                SearchDomain.Kind.WorkplaceSetup -> {
                    val id = org.example.project.scheduler.domain.WorkplaceDomain.mintId(st.workplaceSetups.map { it.id })
                    vm.dispatch(SchedulerIntent.SetWorkplaceSetups(st.workplaceSetups + NewElementDefaults.newWorkplaceSetup(st.newWorkplaceDefaults, id)))
                    showCreated(SearchDomain.Kind.WorkplaceSetup, id)
                }
                SearchDomain.Kind.Chrono -> {
                    val id = ChronoDomain.mintChronoId(st.chronos.map { it.id })
                    vm.dispatch(SchedulerIntent.SetChronos(st.chronos + ChronoEntry(id = id)))
                    showCreated(SearchDomain.Kind.Chrono, id)
                }
                // User rule 2026-10-03: a new quota is a week's, from this week's Monday 00:00 (the app is Monday-first).
                SearchDomain.Kind.Quota -> {
                    val id = org.example.project.scheduler.domain.QuotaDomain.mintQuotaId(st.quotas.map { it.id })
                    val monday = today.plus(-today.dayOfWeek.ordinal, DateTimeUnit.DAY)
                    val start = monday.atStartOfDayIn(tz).toEpochMilliseconds()
                    val end = monday.plus(7, DateTimeUnit.DAY).atStartOfDayIn(tz).toEpochMilliseconds()
                    // From the account's default configuration (the quota actions of an added "New quota" row).
                    vm.dispatch(SchedulerIntent.SetQuotas(st.quotas + NewElementDefaults.newQuota(st.newQuotaDefaults, id, now, start, end)))
                    showCreated(SearchDomain.Kind.Quota, id)
                }
                SearchDomain.Kind.Reminder -> {
                    val todayStart = today.atStartOfDayIn(tz).toEpochMilliseconds()
                    val source = st.chores.firstOrNull { it.id.ifEmpty { it.title } == fromId }
                    val at = NewElementDefaults.newMinutes(st.newReminderTimes, now, tz, source?.timeOfDayMinutes?.takeIf { it >= 0 })
                    val created = NewElementDefaults.newReminder(st.newReminderDefaults, "", at)
                    vm.dispatch(SchedulerIntent.SetChores(st.chores + created, todayStart, now))
                    vm.state.value.chores.lastOrNull()?.id?.takeIf { it.isNotEmpty() }?.let {
                        showCreated(SearchDomain.Kind.Reminder, it)
                    }
                }
                SearchDomain.Kind.Window -> openLinkedSearch(SearchDomain.WINDOW_TYPES_CONFIG)
                // User rule 2026-10-12: a new chord for a window — with neither yet; its actions give it both.
                SearchDomain.Kind.Shortcut -> {
                    val id = org.example.project.ui.WindowShortcuts.mintId(windowShortcuts)
                    saveWindowShortcuts(windowShortcuts + org.example.project.ui.WindowShortcut(id))
                    showCreated(SearchDomain.Kind.Shortcut, org.example.project.ui.WindowShortcuts.SEARCH_PREFIX + id)
                }
                else -> Unit
            }
        }
        // Opening a "window" row: the window is opened if it is not, and brought back — out of the system tray,
        // to the front, into the focus — if it is. Never closed by this, unlike its lateral-menu button: the row
        // is asked for from the Search window, which is the front one.
        fun showWindow(frameId: String) {
            // User rule 2026-12-16: another device's window is shown in the list, never opened on this screen.
            if (frameId.startsWith(SearchDomain.WindowEntry.DEVICE_PREFIX)) return
            // A one-per-type row: a window of that type brought back when one is open, else the type opened when it
            // can be without an object (a lateral-menu window, a default configuration's window).
            if (frameId.startsWith(SearchDomain.WindowEntry.TYPE_PREFIX)) {
                val type = frameId.removePrefix(SearchDomain.WindowEntry.TYPE_PREFIX)
                windowFrames.registrations.firstOrNull { windowTypeOf(it).first == type }?.let {
                    showWindow(it.id)
                    return
                }
                FloatingWindow.entries.firstOrNull { it.name == type && lateralWindowOf(it.name) != null }?.let {
                    openNewWindow(it)
                    return
                }
                ObjectWindowKey.Kind.entries.firstOrNull { objectWindowType(it) == type }
                    ?.takeIf { it == ObjectWindowKey.Kind.AlarmDefaults || it == ObjectWindowKey.Kind.TimerDefaults || it == ObjectWindowKey.Kind.ReminderDefaults }
                    ?.let { openDefaultsSearch(it) }
                return
            }
            val kind = lateralWindowOf(frameId)
            if (kind != null && '#' !in frameId) {
                if (!isWindowOpen(kind)) setWindowOpen(kind, true)
                focusWindow(kind)
            } else {
                // User rule 2026-11-22: a closed window is still an element; its row opens it again, as it was left — a
                // copy by its row, a per-object window on its object under its own number (its id is never another's).
                if (kind != null && frameId !in windowCopies) {
                    updatePlacementById(frameId) { it.copy(visible = true, minimized = false) }
                    windowCopies.add(frameId)
                }
                if (kind == null && windowFrames.registrations.none { it.id == frameId }) {
                    val key = placements[frameId]?.config?.let(ObjectWindowKey::decode)
                    val number = key?.let { frameId.removePrefix(it.kind.frameBase + "#").toIntOrNull() }
                    if (key != null && number != null) {
                        updatePlacementById(frameId) { it.copy(visible = true, minimized = false) }
                        openObjectWindow(key, number)
                    }
                }
                kind?.let(::historyWindowOf)?.let { vm.dispatch(SchedulerIntent.FocusWindow(it, frameId.removePrefix(kind.name))) }
            }
            windowFrames.present(frameId)
        }

        // Local-only persisted drag positions for the managed windows. The defaults reproduce the previous
        // hard-coded cascade staggers, used until the user drags a window (which persists via onOffsetChange).
        var historyOffset by remember { mutableStateOf(savedOffset(FloatingWindow.History, Offset(200f, 150f))) }
        var historySize by remember { mutableStateOf(savedSize(FloatingWindow.History)) }
        var sleepOffset by remember { mutableStateOf(savedOffset(FloatingWindow.Sleep, Offset(120f, -120f))) }
        var sleepSize by remember { mutableStateOf(savedSize(FloatingWindow.Sleep)) }
        var alarmOffset by remember { mutableStateOf(savedOffset(FloatingWindow.Alarms, Offset(-120f, 120f))) }
        var alarmSize by remember { mutableStateOf(savedSize(FloatingWindow.Alarms)) }
        var taskRelationsOffset by
            remember { mutableStateOf(savedOffset(FloatingWindow.TaskRelations, Offset(100f, -100f))) }
        var taskRelationsSize by remember { mutableStateOf(savedSize(FloatingWindow.TaskRelations)) }
        var categoriesOffset by
            remember { mutableStateOf(savedOffset(FloatingWindow.Categories, Offset(-100f, 60f))) }
        var categoriesSize by remember { mutableStateOf(savedSize(FloatingWindow.Categories)) }
        var defaultSubtreeOffset by
            remember { mutableStateOf(savedOffset(FloatingWindow.DefaultSubtree, Offset(260f, -60f))) }
        var defaultSubtreeSize by remember { mutableStateOf(savedSize(FloatingWindow.DefaultSubtree)) }
        var shortcutsOffset by remember { mutableStateOf(savedOffset(FloatingWindow.Shortcuts, Offset(60f, 60f))) }
        var shortcutsSize by remember { mutableStateOf(savedSize(FloatingWindow.Shortcuts)) }
        var searchOffset by remember { mutableStateOf(savedOffset(FloatingWindow.Search, Offset(-160f, -80f))) }
        var searchSize by remember { mutableStateOf(savedSize(FloatingWindow.Search)) }
        var configSearchOffset by remember { mutableStateOf(savedOffset(FloatingWindow.ConfigSearch, Offset(200f, -40f))) }
        var configSearchSize by remember { mutableStateOf(savedSize(FloatingWindow.ConfigSearch)) }
        var addedConfigOffset by remember { mutableStateOf(savedOffset(FloatingWindow.AddedConfig, Offset(240f, 0f))) }
        var addedConfigSize by remember { mutableStateOf(savedSize(FloatingWindow.AddedConfig)) }
        // Persist each window's visibility whenever it opens/closes (its offset persists separately on drag-end).
        LaunchedEffect(historyManagerOpen) { persistPlacement(FloatingWindow.History, historyOffset, historySize, historyManagerOpen) }
        LaunchedEffect(sleepWindowOpen) { persistPlacement(FloatingWindow.Sleep, sleepOffset, sleepSize, sleepWindowOpen) }
        LaunchedEffect(alarmWindowOpen) { persistPlacement(FloatingWindow.Alarms, alarmOffset, alarmSize, alarmWindowOpen) }
        LaunchedEffect(taskRelationsWindowOpen) {
            persistPlacement(FloatingWindow.TaskRelations, taskRelationsOffset, taskRelationsSize, taskRelationsWindowOpen)
        }
        LaunchedEffect(categoriesWindowOpen) {
            persistPlacement(FloatingWindow.Categories, categoriesOffset, categoriesSize, categoriesWindowOpen)
        }
        LaunchedEffect(defaultSubtreeWindowOpen) {
            persistPlacement(FloatingWindow.DefaultSubtree, defaultSubtreeOffset, defaultSubtreeSize, defaultSubtreeWindowOpen)
        }
        LaunchedEffect(shortcutsWindowOpen) {
            persistPlacement(FloatingWindow.Shortcuts, shortcutsOffset, shortcutsSize, shortcutsWindowOpen)
        }
        LaunchedEffect(searchWindowOpen) {
            persistPlacement(FloatingWindow.Search, searchOffset, searchSize, searchWindowOpen)
        }
        LaunchedEffect(configSearchWindowOpen) {
            persistPlacement(FloatingWindow.ConfigSearch, configSearchOffset, configSearchSize, configSearchWindowOpen)
        }
        LaunchedEffect(addedConfigWindowOpen) {
            persistPlacement(FloatingWindow.AddedConfig, addedConfigOffset, addedConfigSize, addedConfigWindowOpen)
        }

        // User rule 2026-10-13: **there can be several calendar windows** — the original and its copies (the head's ⧉,
        // or a calendar opened with the notifications it shows). Each has its own selected day, month, scroll and zoom
        // (declared where the window is drawn); what they SHARE is the display pipeline below, which runs over the
        // days that cover every open calendar ([calendarSpans]). Two calendars on far-apart weeks therefore pay for
        // what lies between them — the price chosen over a pipeline per window (`popups.md`, *Duplicating a window*).

        // PRD §8: the calendar scrolls through the days ENDLESSLY — under day d sits day d+1 — so what is
        // on screen is no longer "the week containing [selectedDate]" but a day span the scroll lands on, and
        // the calendar reports it up as it rolls. Seeded with the span the grid opens on (today's column plus
        // the six to its right, two day-rows deep) so the first frame projects what it is about to be asked
        // for; [selectedDate] now only says which day the calendar JUMPS to when picked in the month rail.
        // By frame id: the days each open calendar window has on screen. The span every projection is computed for is
        // the one that covers them all.
        val calendarSpans = remember { mutableStateMapOf<String, Pair<LocalDate, Int>>() }
        // A calendar is on screen while a Search window draws one ([calendarSpans]: each grid reports its days).
        val anyCalendarOpen = calendarSpans.isNotEmpty()
        val visibleFirstDay = calendarSpans.values.minOfOrNull { it.first } ?: today
        val visibleDayCount =
            calendarSpans.values.maxOfOrNull { it.first.plus(it.second, DateTimeUnit.DAY) }
                ?.let { end -> (end.toEpochDays() - visibleFirstDay.toEpochDays()).toInt() } ?: 8
        // The now-line's resolution each calendar window reported: the finest one is what the display is resampled at.
        val calendarResolutions = remember { HashMap<String, Long>() }
        // PRD §8 "locked on task" (user spec 2026-09-26): the task a cell's "go to calendar" named, whether the
        // calendar is locked on it, and how many times it was asked for (each ask turns "Lock to now" off). View
        // state of this session, like the now-line lock — Compose-only, never persisted.
        var calendarLockTask by remember { mutableStateOf<TaskId?>(null) }
        var calendarLockOnTask by remember { mutableStateOf(false) }
        var calendarLockNonce by remember { mutableStateOf(0) }
        // The Search window whose calendar holds that lock: the one "go to calendar" brought.
        var calendarLockWindow by remember { mutableStateOf<String?>(null) }
        // PRD §8: the calendar's day / week display mode — a display preference of this device, stored with
        // the calendar's other two switches ([SchedulerState.calendarDayMode]) so it survives a relaunch.
        val calendarDisplayMode =
            if (schedulerState.calendarDayMode) org.example.project.ui.CalendarDisplayMode.Day
            else org.example.project.ui.CalendarDisplayMode.Week
        // PRD §6 (user rule 2026-10-06): a block dragged or resized on the calendar is a History Unit MADE IN THE
        // CALENDAR, whichever window had the focus when the press landed (a drag does not have to take it).
        // In the copy it was made in ([calendarId], its frame id): each copy has its own Ctrl+Z.
        // User rule 2026-11-12: the calendar is drawn in a Search window ([searchId]), so that window is where it was made.
        // An edit of it refused (docs/general/window_row.md § user edit errors) is one of the row holding it there ([calendarRows]).
        fun dispatchFromCalendar(searchId: String, intent: SchedulerIntent) {
            val change = { vm.dispatch(SchedulerIntent.MadeIn(HistoryWindow.Search, searchId.removePrefix(FloatingWindow.Search.name), intent)) }
            calendarRows[searchId]?.invoke(change) ?: change()
        }
        // A task cell's "go to calendar": the calendar opened (or brought back) and focused, locked on the task.
        fun goToCalendar(taskId: TaskId) {
            calendarLockTask = taskId
            calendarLockOnTask = true
            calendarLockNonce++
            calendarLockWindow = openNewWindow(FloatingWindow.Calendar)
        }
        // PRD §11 (user rule 2026-10-03): a click on a notification. The platform has already brought the app to the
        // front (the desktop window, Android's activity); a notification about the schedule — the task to do now, a
        // screen break — also opens the calendar, or brings it back and focuses it, exactly as its lateral-menu button
        // does. Answered once, and on a cold Android launch as soon as the app has composed (a pending click waits).
        val notificationClick by org.example.project.scheduler.platform.NotificationClicks.pending.collectAsState()
        LaunchedEffect(notificationClick) {
            val click = notificationClick ?: return@LaunchedEffect
            if (click.target == org.example.project.scheduler.platform.NotificationTarget.Calendar) {
                openNewWindow(FloatingWindow.Calendar)
            }
            org.example.project.scheduler.platform.NotificationClicks.consume(click)
        }
        // The provisional panels the calendar last drew (the far-week plan), for the menu's question below.
        val latestProvisionalPanels = remember { mutableStateOf<List<TaskPanel>>(emptyList()) }
        val calendarGoTo = remember {
            CalendarGoTo(
                // Asked of the LIVE state as the menu opens — whichever tree drawing the menu stands in — and of
                // the provisional panels the calendar draws, which count as the task's panels too.
                reach = { taskId ->
                    CalendarLockDomain.reach(vm.state.value, taskId, clock.nowMillis(), latestProvisionalPanels.value)
                },
                go = { goToCalendar(it) },
            )
        }

        // PRD §15: screen breaks are projected from now to the END OF THE DISPLAYED SPAN. The scheduling
        // horizon is the floor, so the near term is unchanged and scrolling further out extends the
        // screen-break markers to span it. `nowMillis` is the same `now` the last schedule refresh used (the
        // tick loop sets both together), so within the schedule window this reproduces the screen-break
        // panels already in [schedulerState.panels] and only adds the tail.
        val visibleSpanStartMillis = visibleFirstDay.atStartOfDayIn(tz).toEpochMilliseconds()
        val visibleSpanEndMillis =
            visibleFirstDay.plus(visibleDayCount, DateTimeUnit.DAY).atStartOfDayIn(tz).toEpochMilliseconds()


        // PRD §9: tell the ENGINE which days are on screen, so its §9 refills materialize the work plan out
        // to exactly that span (capped at 168h) instead of computing schedule the user is not looking at.
        // Closing the calendar drops it back to the ten-minute floor the headless notification/cue paths
        // need. Growing it past the plan (scrolling further out) triggers one extension in the engine.
        LaunchedEffect(engine, anyCalendarOpen, visibleSpanEndMillis) {
            engine.setCalendarHorizon(if (anyCalendarOpen) visibleSpanEndMillis else null)
        }

        // PRD §9/§17 "schedule the whole span displayed": the engine materializes the work plan out to
        // $t_goal$, but never past the 168h CEILING ([SchedulerDomain.scheduleHorizonEndMillis]). When the
        // scroll reaches past that, compute the plan from the now-line out to the goal for DISPLAY — off the
        // UI thread (Dispatchers.Default) so a distant day "simply takes time to be displayed" instead of
        // freezing, keyed only on the displayed span so it doesn't rerun every now-tick. It is the instantaneous scheduler's
        // script for the windows open there, published as part of the script in force ([GeneratedScript.windows]) and read
        // back from it here: what the calendar draws is what the script says. Scrolling back to a near day drops it, and it is
        // never persisted — no retained multi-week memory. Nearer days need none of this: the
        // engine already fills exactly to the goal (`engine.setCalendarHorizon` above), so
        // `schedulerState.panels` covers the whole displayed span.
        // the scheduler's steps make the schedule definitive ten minutes
        // at a time, from the line; what the calendar shows past that front is the INSTANT schedule — *"the
        // instantaneous scheduler schedules for the part of the timeline displayed"* (user, 2026-11-11). The front is
        // where the plan's chain of panels from the line ends; it moves when a step publishes, not with the clock.
        val definitiveFrontMillis = remember(schedulerState.panels, schedulerState.script.leftEmpty) { SchedulerDomain.planFrontMillis(schedulerState, nowMillis) }
        val visibleSpanBeyondNearHorizon = visibleSpanEndMillis > definitiveFrontMillis
        val farWeekPlan = schedulerState.script.windows?.panels
        var farWeekFilling by remember { mutableStateOf(false) }
        // What was published last: until the state shown holds it, what it holds is the answer to another window or to other rules.
        var farWeekPublished by remember { mutableStateOf<org.example.project.scheduler.domain.ScriptWindows?>(null) }
        val farWeekCalculating = visibleSpanBeyondNearHorizon && (farWeekFilling || schedulerState.script.windows !== farWeekPublished)
        // Keyed on the displayed END, not on `goalEndMillis`: beyond the ceiling the two are the same instant,
        // and below it the goal's ten-minute floor rolls with every now-tick.
        // Re-derived when the RULES change (a far week showing the plan of rules the user has since edited is
        // not the scheduler's answer), when the mode flips and when the environment the breaks read moves — the
        // same inputs, with the same values, the engine's own fills get.
        val farMode = devicesTpMode
        val farSignature = remember(schedulerState) { SchedulerDomain.schedulingSignature(schedulerState) }
        // § *Two paces*, Example 3: a window far past the front is planned on its own
        // ([SchedulerDomain.instantDisplayPlan]), so neither the front moving nor the live inputs of the line re-run it.
        // Where the plan continuing from the front ends and the chunks planned on their own begin — a function of the
        // front and the nights, never of the window ([SchedulerDomain.instantAttachedEndMillis]).
        val instantAttachedEnd =
            remember(schedulerState.sleep, definitiveFrontMillis, tz) {
                SchedulerDomain.instantAttachedEndMillis(schedulerState, definitiveFrontMillis, tz)
            }
        val farDetached = visibleSpanStartMillis >= instantAttachedEnd
        val farLiveKey: List<Any?> =
            if (farDetached) emptyList() else listOf(definitiveFrontMillis, frozenBreaks, inactiveSince, activeSince)
        // The plans already shown, kept across windows: an instant shows the same whatever window it is seen in
        // (`docs/scheduler/`: the line is one state), and scrolling back plans nothing again.
        val instantCache = remember { org.example.project.scheduler.domain.InstantDisplayCache() }
        // R86 (the user, 2026-12-11): the instantaneous scheduler REPAIRS the script the windows show — what they drew last,
        // laid again where the rules still let it stand ([org.example.project.scheduler.domain.InstantSchedule.repair]) —
        // rather than planning it again: under 0.1 s, and the fewest older elements changed (R96). Held outside the
        // composition's state: written once per new plan drawn, read when the far plan is asked again.
        val drawnPlan = remember { arrayOf<List<TaskPanel>>(emptyList()) }
        LaunchedEffect(
            visibleSpanStartMillis, visibleSpanBeyondNearHorizon, visibleSpanEndMillis, farDetached, farLiveKey,
            farSignature, farMode,
        ) {
            if (!visibleSpanBeyondNearHorizon) {
                vm.dispatch(SchedulerIntent.PlaceInWindows(null))
                farWeekPublished = null
                farWeekFilling = false
                return@LaunchedEffect
            }
            // The plan already drawn stays drawn until the next one lands: a window emptied while it computes is the
            // obviously wrong schedule the instant schedule exists to prevent.
            farWeekFilling = true
            val fill =
                withContext(Dispatchers.Default) {
                    SchedulerDomain.instantDisplayPlan(
                        schedulerState, nowMillis,
                        frontMillis = definitiveFrontMillis,
                        windowStartMillis = visibleSpanStartMillis,
                        windowEndMillis = visibleSpanEndMillis,
                        timeZone = tz,
                        tpMode = farMode,
                        frozenBreaks = frozenBreaks,
                        cache = instantCache,
                        attachedKey = listOf(frozenBreaks, inactiveSince, activeSince, farSignature, farMode, tz),
                        chunkKey = listOf(farSignature, farMode, tz),
                        previous = drawnPlan[0].filter { SchedulerDomain.isPlanRun(it) }.map {
                            org.example.project.scheduler.model.RulePlacement(it.taskId!!, it.startEpochMillis, it.endEpochMillis, it.alternativeTaskId, it.alternativeSpans)
                        },
                    )
                }
            val windows = org.example.project.scheduler.domain.ScriptWindows(definitiveFrontMillis, fill)
            vm.dispatch(SchedulerIntent.PlaceInWindows(windows))
            farWeekPublished = windows
            farWeekFilling = false
        }
        // The source for the calendar's real task BLOCKS: the near panels as usual, or the async far-week fill
        // (falling back to the near panels while it is still computing, so past/pinned blocks stay visible).
        // `docs/scheduler/scheduler_requirements.md`: pre-placed tasks and restrictive periods can repeat for ever, so every
        // occurrence of one over the displayed span is drawn — derived here like everywhere else it is asked for.
        // While the next fill computes, what the state holds now (a block being dragged where it is dragged) and the
        // last plan's own runs past the front, with the periods the user's rules put there, so the window is never drawn
        // empty meanwhile.
        val planPanels =
            remember(visibleSpanBeyondNearHorizon, farWeekPlan, farWeekCalculating, schedulerState.panels, definitiveFrontMillis) {
                val far = farWeekPlan
                when {
                    !visibleSpanBeyondNearHorizon || far == null -> schedulerState.panels
                    !farWeekCalculating -> far
                    else ->
                        schedulerState.panels +
                            drawnPlan[0].filter { it.startEpochMillis >= definitiveFrontMillis }
                }
            }
        // The plan drawn, for the next repair and while the next one computes (above). Read off [planPanels] once per new list, never per frame.
        val planAsDrawn = remember(planPanels) { planPanels.filter { SchedulerDomain.isPlanRun(it) || SchedulerDomain.isRuleLaid(it) } }
        SideEffect { drawnPlan[0] = planAsDrawn }
        // Held on what it reads, so the memos keyed on this list see the same instance until one of those moves.
        val workPlanPanels =
            remember(planPanels, visibleSpanStartMillis, visibleSpanEndMillis, tz) {
                org.example.project.scheduler.domain.PanelRepeats.expand(
                    planPanels, visibleSpanStartMillis - 24L * 60 * 60 * 1000, visibleSpanEndMillis, tz,
                )
            }

        // PRD §8 "locked on task": the instant held at the middle of the calendar — the task's panel closest to the
        // now-line, re-read whenever the panels or the display's now move (a panel the line drags, a new set of
        // rules), else the definitive-schedule front while no panel of it exists yet — and whether it is pending.
        // The PROVISIONAL panels count (the far-week plan past the front, by the same rules): a panel the calendar
        // draws is a panel to lock on, settled or not. One task's panels and records per reading, keyed on what
        // they are read from, never on a frame.
        val lockedTask = calendarLockTask
        val provisionalPanels = if (visibleSpanBeyondNearHorizon) farWeekPlan.orEmpty() else emptyList()
        SideEffect { latestProvisionalPanels.value = provisionalPanels }
        val calendarLockTarget: Pair<Long?, Boolean> =
            remember(lockedTask, schedulerState.panels, schedulerState.tasks, provisionalPanels, nowMillis, visibleSpanEndMillis) {
                if (lockedTask == null) {
                    null to false
                } else {
                    val panel =
                        CalendarLockDomain.closestPanelCenterMillis(schedulerState, lockedTask, nowMillis, provisionalPanels)
                    val front = definitiveFrontMillis
                    (panel ?: CalendarLockDomain.lockCenterMillis(schedulerState, lockedTask, nowMillis, front)) to
                        (panel == null)
                }
            }
        // WHICH LAYER IS HATCHED WHERE IS THE DEVICE'S OWN OS HISTORY, not the app's activity heartbeats.
        // The app only knows when it was itself running and being touched; the question a layer asks is
        // whether the DEVICE was usable, so it is asked of the OS — the lock/unlock record where the platform
        // exposes one, else the sleep/awake record ([deviceLockedIntervals], which documents why Windows
        // forces the fallback). Two earlier readings were both wrong for the same reason: deriving the layer
        // from the app's active sessions painted an unbroken week of "nobody unlocked" (the app had only been
        // open ~15 minutes), and patching that by counting a banked task panel as evidence was a heuristic
        // standing in for the real source.
        //
        // Only THIS device can be asked. Every other kind gets `null` — "cannot tell" — and a device that
        // cannot tell is ASSUMED LOCKED, so running on a computer with no phone on the account hatches the
        // whole displayed past with the phone layer (the user's own example: the phone's data is not
        // available, so it is considered to have been locked all along).
        //
        // Bounded by the DISPLAYED span: there is no reason to ask about days that are not on screen, and
        // scrolling further back moves [displayFloorMillis] and asks again. Re-asked on a coarse bucket of
        // `now` as well, so a machine that goes to standby while the calendar is open is picked up without
        // spawning a query per tick — the call costs a process launch, so it never runs on the UI thread and
        // never on the display cadence.
        val ownLayer = remember { SchedulerDomain.layerForDeviceKind(currentDeviceKind()) }
        var lockedIntervals by remember { mutableStateOf<List<TaskTimeRange>?>(null) }
        // A scan that has not COME BACK yet is not the same answer as one that came back empty-handed: under
        // the assumed-LOCKED default the latter hatches the whole window, so treating "not asked yet" as
        // "cannot be asked" would flash a full-window hatch over the own layer on every launch, until the
        // first PowerShell query lands. Before that first answer the own layer draws nothing; a LATER re-scan
        // keeps showing the previous answer while it runs, so this only ever gates the first one.
        var lockHistoryScanned by remember { mutableStateOf(false) }

        // The heavy halves of the derivation below that do NOT read a task's TITLE, each held on what it
        // does read. A keystroke in the tree rewrites `tasks`, so the whole-derivation memo further down
        // misses on every letter — but the screen-break placement, the recurrence bars' environment and the
        // reminder regeneration are functions of the panels, the breaks, the §17 windows and the PLAN's view
        // of the tasks ([SchedulerDomain.planTasksOf] carries a task's priority, minimum and resilience, and
        // no title), none of which a rename moves. Held here, typing pays only what it actually changed.
        val dynamicBaseMemo = remember { CalendarDisplayMemo<SchedulerDomain.BreakEnvironment>() }
        val pastSidePanelsMemo = remember { CalendarDisplayMemo<List<TaskPanel>>() }
        val sidePanelsMemo = remember { CalendarDisplayMemo<List<TaskPanel>>() }
        val reminderPanelsMemo = remember { CalendarDisplayMemo<List<TaskPanel>>() }
        val derivedGapsMemo = remember { CalendarDisplayMemo<List<TaskTimeRange>>() }

        // The Search window's "Drag on the calendar": what its button and the calendar's day columns share
        // ([org.example.project.ui.CalendarElementDrag]). User rule 2026-10-02 / 2026-10-07: **while anything is
        // dragged the calendar is drawn the way a release would leave it** — here by running the release's OWN moves
        // ([calendarMoveOf]) on the stored state ([calendarMovePreview]), nothing saved: what the held blocks make
        // disappear disappears, what comes with them moves alongside, and all of it is back as they move on, because
        // every step starts again from the stored state.
        val calendarElementDrag = remember { org.example.project.ui.CalendarElementDrag() }
        fun pickBoxBoundOnCalendarWithConfig(
            read: () -> SearchDomain.Config,
            write: (SearchDomain.Config) -> Unit,
            back: (String) -> Unit,
        ): (SearchDomain.BoxBound) -> Unit = { which ->
            val returnTo = windowFrames.focusedId
                ?: error("Cannot pick a search-window date bound without an active window.")
            calendarElementDrag.instantPick = { millis: Long ->
                val current = read()
                write(current.copy(filters = SearchDomain.withBoxBound(current.filters, which, millis)))
                back(returnTo)
            }
            openNewWindow(FloatingWindow.Calendar)
        }
        fun pickBoxBoundOnCalendar(target: String, back: (String) -> Unit): (SearchDomain.BoxBound) -> Unit =
            pickBoxBoundOnCalendarWithConfig({ searchConfigOf(target) }, { setSearchConfig(target, it) }, back)
        val pointerPlace = org.example.project.ui.LocalPointerPlace.current
        SideEffect {
            calendarElementDrag.pointerPlace = pointerPlace
            calendarElementDrag.standing = { id -> SchedulerReducer.unitOf(vm.state.value, id)?.let { !it.undone } }
        }
        val heldTargets = if (calendarElementDrag.blocks.isEmpty()) emptyList() else calendarElementDrag.targets()
        val heldInCalendar = calendarElementDrag.heldInCalendar
        fun previewOf(puts: List<org.example.project.ui.CalendarElementDrag.Held>): Pair<SchedulerState, org.example.project.scheduler.domain.FrozenScreenBreaks?> {
            val at = clock.nowMillis()
            return calendarMovePreview(
                schedulerState,
                frozenBreaks,
                puts.mapNotNull { held ->
                    calendarMoveOf(
                        schedulerState, held.block, held.range.startEpochMillis, held.range.endEpochMillis, held.allowOverlap, at, tz,
                        swept = calendarElementDrag.sweptOf(held.block),
                    )
                },
                at,
            )
        }
        // The blocks the Search window's button holds: the calendar is the released one.
        val elementDragPreview =
            remember(schedulerState, frozenBreaks, heldTargets) {
                if (heldTargets.isEmpty()) null
                else previewOf(
                    heldTargets.map { (block, range) ->
                        org.example.project.ui.CalendarElementDrag.Held(block, range, !org.example.project.ui.isTaskPanelRecord(block))
                    },
                )
            }
        // The block a day column holds by its own gesture: the released calendar again, drawn UNDER the columns that
        // hold the press ([org.example.project.ui.LocalHeldCalendarRecords]) — their nodes must not move under it.
        val heldCalendarPreview =
            remember(schedulerState, frozenBreaks, heldInCalendar) { heldInCalendar?.let { previewOf(listOf(it)) } }
        // *New Schedule*: each manual edit of the
        // timeline triggers a run from scratch — and a held block is one.
        // So the state its release would leave is handed to the engine WHEN IT CHANGES ([SchedulerEngine.planHeld]),
        // and what the engine has found for it so far is what is drawn. The stored state is untouched: it remembers.
        val heldPreview = elementDragPreview ?: heldCalendarPreview
        androidx.compose.runtime.DisposableEffect(heldPreview) {
            engine.planHeld(heldPreview?.first)
            onDispose { }
        }
        val heldPlan by engine.heldPlan.collectAsState()
        fun plannedOf(preview: Pair<SchedulerState, org.example.project.scheduler.domain.FrozenScreenBreaks?>): SchedulerState =
            heldPlan?.takeIf { it.source === preview.first }?.planned ?: preview.first
        // An edit of the calendar that was refused stays shown as made while its row is ([org.example.project.ui.EditRefusals]).
        val shownState = elementDragPreview?.let(::plannedOf) ?: editRefusals.displayedCalendar(schedulerState)
        val shownFrozenBreaks = if (elementDragPreview != null) elementDragPreview.second else frozenBreaks

        // ---- The calendar's derivation, as a function of the now-line -----------------------------------
        //
        // Everything the calendar draws, read out of the set of rules AT ONE INSTANT of the now-line. It is a
        // function rather than a run of vals for one reason (ADR 0009 § *Everything that follows the line
        // moves continuously*): the calendar reads it TWICE, at the line and one millisecond later, and the
        // difference between the two readings is the motion of every edge — which edges follow the line and
        // which stay put. One derivation, asked twice; never a second copy of it.
        fun deriveCalendarDisplay(
            nowMillis: Long,
            /** The state drawn: the stored one, or the one a held drag's release would leave ([calendarMovePreview]). */
            displayState: SchedulerState = schedulerState,
            displayFrozenBreaks: org.example.project.scheduler.domain.FrozenScreenBreaks? = frozenBreaks,
            /** Whether this reading is the one the rest of the app reads back — never a reading AHEAD of the line. */
            publish: Boolean = true,
        ): CalendarDisplay {
            // What the Search window's filter and the reducer's edges read is the STORED calendar's, never a preview's
            // — and never one read ahead of the line ([CalendarChain]).
            val layersHolder = if (publish && displayState === schedulerState) calendarLayers else CalendarLayersHolder()
            // The plan's panels as drawn: the stored ones (held above), or a preview's own.
            val shownPlanPanels =
                if (displayState === schedulerState) workPlanPanels
                else org.example.project.scheduler.domain.PanelRepeats.expand(
                    displayState.panels, visibleSpanStartMillis - 24L * 60 * 60 * 1000, visibleSpanEndMillis, tz,
                )
            val declaredAwayRegions =
                SchedulerDomain.declaredAwayRegions(declaredAwaySpans, null, nowMillis)
            // The devices' mode: at a screen while a device of the account is unlocked, away otherwise — the reading the
            // engine has (`SchedulerEngine.devicesTpMode`), and "on a break" while the line stands in one.
            val baseTpMode = devicesTpMode
            val tpMode = SchedulerDomain.effectiveTpMode(displayFrozenBreaks, baseTpMode, nowMillis)
            // Every forward DISPLAY projection stops here: the end of the displayed span, floored at the horizon
            // a closed calendar still needs. Never `now + 168h` unconditionally — a grid sitting on today
            // projects ~24h of sleep bands, not a week of them (PRD §9 "the horizon follows what is displayed").
            val screenBreakHorizonMillis =
                maxOf(nowMillis + SchedulerDomain.MIN_SCHEDULE_HORIZON_MILLIS, visibleSpanEndMillis)

            // The user's sleep windows — shown as "Sleep" blocks and avoided by the regular task fill (so no task
            // is scheduled while asleep). Screen breaks, by contrast, DO project across sleep so their eye-rest / pose
            // cues still render over the "Sleep" band for a user working through the night (PRD §15). The sleep
            // SCHEDULE is projected only from `now` FORWARD (PRD §17): the past is not assumed to have been slept —
            // an emptied DB's past is Inactivity + No-screen. Past sleep is instead a recorded fact: the persisted
            // materialized "Sleep" panels the engine banks when a scheduled window elapses unattended, plus the
            // live band `[sleepingSince, now]` that grows while the Sleep toggle is on (finalized when it goes off).
            val liveSleepBand =
                displayState.sleepingSinceMillis
                    ?.takeIf { it < nowMillis }
                    ?.let {
                        listOf(
                            TaskPanel(
                                id = "sleep-live",
                                taskId = null,
                                title = "Sleep",
                                startEpochMillis = it,
                                endEpochMillis = nowMillis,
                                sleep = true,
                            ),
                        )
                    }
                    ?: emptyList()
            // From the line, or from the night before the displayed span when it lies further: a night is a function of
            // its own day ([SchedulerDomain.sleepPanels]), and every reading below is of the displayed span — projected
            // from the line, a window ten years out laid 3 600 nights on this thread at each derivation (2026-11-30,
            // `display-hot-path.md`: bounded by the window, never by its distance).
            val displaySleepFromMillis = maxOf(nowMillis, visibleSpanStartMillis - 24L * 60 * 60 * 1000)
            val displaySleepPanels =
                SchedulerDomain.sleepPanels(displayState.sleep, displaySleepFromMillis, screenBreakHorizonMillis, tz) +
                    displayState.panels.filter { it.sleep && it.endEpochMillis <= nowMillis } +
                    liveSleepBand
            val displaySleepRegions =
                displaySleepPanels.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
            // `side-dev/README.md` § *3 Dynamic Restrictive Period*: the three are placed by the recurrence bars
            // over the environment they interrupt, so the display hands the placement that environment — the
            // standing restrictive periods (the user's own and the §17 sleep windows) and the tasks, which is
            // what decides whether a stretch is a REST (nobody can run there) or merely a period somebody is
            // resilient to.
            val displayDynamicTasks =
                Perf.measure("display.planTasks") { SchedulerDomain.planTasksOf(displayState, nowMillis) }
            // `side-dev/README.md` § *3 Dynamic Restrictive Period*: the three are placed by the recurrence bars
            // over the environment they interrupt, and the display asks the ONE funnel the fill, the cue sweep and
            // the banking ask ([SchedulerDomain.breakEnvironment]) — so a break drawn here is the break the plan
            // was built around, however far ahead the calendar looks. It reaches to the end of the displayed span,
            // and continues from the breaks the line has banked ([frozenBreaks]).
            // The walk from the line reaches no further than the plan continuing from the front: past it the breaks
            // are the chunks' own, which their plans were built around.
            val breakEnvUntil = maxOf(nowMillis, minOf(visibleSpanEndMillis, instantAttachedEnd))
            // Read only by the walk from the line below: a window planned on its own ([farDetached]) takes its breaks
            // from its own fill, and built anyway it was a walk from the line to the window — 55–70 ms on this thread
            // for a window ten years out (2026-11-30).
            val displayBreakEnv by lazy {
                dynamicBaseMemo.get(
                    listOf(
                        nowMillis, breakEnvUntil, tz, baseTpMode,
                        displayState.panels, displayState.periodKindStyles, displayState.sleep,
                        inactiveSince, activeSince, displayFrozenBreaks, displayDynamicTasks,
                        displayState.userRules, if (displayState === schedulerState) planPanels else null,
                    ),
                ) {
                    Perf.measure("display.dynamicBase") {
                        SchedulerDomain.breakEnvironment(
                            // (while a block is held, where a release would put the breaks: `calendar_requirements.md`,
                            // *"each new position of the mouse under the hood actually removes A […] and places A"*)
                            state = displayState,
                            nowMillis = nowMillis,
                            untilMillis = breakEnvUntil,
                            timeZone = tz,
                            mode = baseTpMode,
                            frozen = displayFrozenBreaks,
                            tasks = displayDynamicTasks,
                            // The user's rules read the plan drawn, past the definitive front too: the breaks are those it is
                            // laid around.
                            planned = if (displayState === schedulerState) SchedulerDomain.plannedWith(schedulerState, planPanels, nowMillis) else null,
                        )
                    }
                }
            }
            // the elapsed part of the visible window — what the three
            // dynamic periods DID over a stretch the line has already crossed — is the banked record
            // ([SchedulerDomain.stepScreenBreaks]) and nothing else: never the placement re-run with the mode or the
            // environment of now, which drew breaks that never happened.
            val displayPastSidePanels =
                pastSidePanelsMemo.get(
                    listOf(
                        nowMillis, visibleSpanStartMillis, visibleSpanEndMillis,
                        displayState.screenBreaks, displayFrozenBreaks, displayState.panels,
                    ),
                ) {
                    Perf.measure("display.pastSidePanels") {
                        if (visibleSpanStartMillis >= nowMillis) {
                            emptyList()
                        } else {
                            SchedulerDomain.takenScreenBreakPanels(
                                displayState.screenBreaks,
                                visibleSpanStartMillis,
                                minOf(nowMillis - 1, visibleSpanEndMillis),
                                frozen = displayFrozenBreaks,
                                panels = displayState.panels,
                            )
                        }
                    }
                }
            // The three ahead of the line are ONE walk from the line to the end of the displayed span, whatever
            // the span: a week the calendar has navigated to is where the walk that starts at the line puts them
            // — never a grid restarted at the week's own edge, which is a different grid (it put breaks where the
            // plan had not cut its holes). Only a window planned on its own, far past the front ([farDetached]), takes
            // its breaks from the far-week fill, which makes that walk off the UI thread.
            //
            // Anomaly 2026-11-30 (account 3): this used to switch to the far-week fill as soon as the span ran past the
            // definitive FRONT — today's own evening, while the plan is still being made definitive. Until that fill
            // landed (a minute after launch, each new front restarting it) the calendar had NO break ahead at all, and
            // the holes the plan had cut for them were drawn as Inactivity. A window the line's walk reaches is the
            // break machine's to answer, whatever the plan's front.
            val displaySidePanels =
                sidePanelsMemo.get(
                    listOf(
                        nowMillis, visibleSpanStartMillis, visibleSpanEndMillis, baseTpMode,
                        displayState.screenBreaks, if (farDetached) null else displayBreakEnv, displayPastSidePanels,
                        farDetached, farWeekPlan, instantAttachedEnd,
                    ),
                ) {
                    Perf.measure("display.sidePanels") {
                        val ahead =
                            when {
                                visibleSpanEndMillis <= nowMillis -> emptyList()
                                farDetached ->
                                    farWeekPlan.orEmpty().filter {
                                        it.screenBreak && it.startEpochMillis >= nowMillis &&
                                            it.endEpochMillis > visibleSpanStartMillis &&
                                            it.startEpochMillis < visibleSpanEndMillis
                                    }
                                else ->
                                    SchedulerDomain.screenBreakPanels(
                                        screenBreaks = displayState.screenBreaks,
                                        nowMillis = nowMillis,
                                        horizonMillis = minOf(visibleSpanEndMillis, instantAttachedEnd),
                                        basePeriods = displayBreakEnv.periods,
                                        // The machine is moved in the mode the devices report: the look-away hold is its own.
                                        mode = baseTpMode,
                                        frozen = displayBreakEnv.frozen,
                                    ).filter {
                                        it.startEpochMillis >= nowMillis && it.endEpochMillis > visibleSpanStartMillis &&
                                            it.startEpochMillis < instantAttachedEnd
                                    } +
                                        farWeekPlan.orEmpty().filter {
                                            it.screenBreak && it.startEpochMillis >= instantAttachedEnd &&
                                                it.startEpochMillis < visibleSpanEndMillis
                                        }
                            }
                        displayPastSidePanels + ahead
                    }
                }

            // PRD §15: a screen break the now-line has REACHED is a period accepting no task, and in `t_p` mode 1
            // it slides right with the now-line for as long as it stays owed. The plan under it was materialized
            // by a fill that ran at a rule change (docs/invariants/scheduler.md: time passing never re-plans), so the auto panels
            // have to be cut out of the break's span here, on the display side — the reference's sliding-period regime, pinned to the
            // plan's own origin (`side-dev/scheduler_logic.py` tests 10–11).
            val displayWorkPlanPanels =
                Perf.measure("display.clipPlanForBreak") {
                // where a no-screen period gives way to a line at a screen,
                // the rules hold the task AT THE LINE (line-bound runs), so the panels are drawn as the rules give them
                // at the line — nothing is laid in a period still ahead, and nothing is hidden.
                SchedulerDomain.atLine(
                    shownPlanPanels, displaySidePanels, nowMillis,
                    // The break shapes + the task attributes, so a run gives way only where a break REFUSES its task:
                    // a pose's open period keeps the off-screen work it accepts, the part the band draws hollow.
                    displayState.screenBreaks, displayState.tasks,
                )
                }

            // PRD §14: reminder flags are calculated for the WHOLE displayed span — from now to the end of the
            // days the calendar is showing — so scrolling to a day shows its reminders. Like the screen-break
            // projection they are regenerated for display (anchored at today's midnight, out to the displayed
            // span's end), with each tag's checked state carried over from the stored reminder panels by
            // matching its deterministic id.
            val todayStartMillis = today.atStartOfDayIn(tz).toEpochMilliseconds()
            val reminderHorizonDays =
                ((visibleSpanEndMillis - todayStartMillis) / (24L * 60 * 60 * 1000)).toInt().coerceAtLeast(0)
            val displayReminderPanels =
                reminderPanelsMemo.get(
                    listOf(
                        nowMillis, todayStartMillis, reminderHorizonDays,
                        displayState.panels, displayState.chores,
                    ),
                ) {
                Perf.measure("display.reminderPanels") {
                    SchedulerDomain.regenerateChorePanels(
                        displayState.panels, displayState.chores, todayStartMillis, reminderHorizonDays,
                        nowMillis,
                    ).filter { SchedulerDomain.isReminder(it) }
                }
                }

            // PRD §18: every ring of every alarm that falls in the WEEK ON SCREEN — past ones included, since an
            // alarm is a fixed wall-clock boundary and a ring that already went off stays where it happened. The
            // days each alarm is triggered on are its own synced [AlarmEntry.days], so every device draws the same
            // markers. Bounded by the displayed window per the display hot-path rule, docs/invariants/display-hot-path.md (cost follows the screen:
            // days-on-screen × alarms), not by the account's history — and independent of `nowMillis`, so the
            // per-tick recompute is a fixed, tiny amount of work.
            val displayAlarmOccurrences =
                AlarmDomain.occurrencesInWindow(
                    displayState.alarms, visibleSpanStartMillis, visibleSpanEndMillis, tz,
                )

            // PRD §18 Timers: the same marker for a RUNNING timer's ring, on the same window. A timer has at
            // most one instant and only while it is counting down ([TimerEntry.endsAtMillis] is stored, not
            // derived from the calendar), so an idle or paused row draws nothing and a ring that already went
            // off leaves nothing behind — the ring resets the row. Bounded by the displayed window like the
            // alarms', and independent of `nowMillis`: a running timer writes nothing on a tick, so the marker
            // is recomputed only when the timers themselves or the displayed span change.
            val displayTimerOccurrences =
                TimerDomain.occurrencesInWindow(
                    displayState.timers, visibleSpanStartMillis, visibleSpanEndMillis,
                )

            // PRD §15/§17: where the account was demonstrably ACTIVE in the past window, the "Sleep" band is carved
            // to show a gap (the user kept working through the scheduled sleep). Account-wide past activity is the
            // complement of the account-wide pauses over the derive window `[now − 168h, now]`; where there is no
            // pause the account was active. The device's own OPEN session `[activeSince, now]` is added so the band
            // retracts continuously to the now-line while the user works — a local-only, non-syncing display change.
            //
            // The complement is only trustworthy once real pause data exists: an EMPTY `inactivityGaps` means "no
            // evidence yet" (the startup transient before the first derive, or a store-less web install), NOT "the
            // account was active all week", so it must NOT carve every past night. Carving is conservative — only
            // known activity (the derived pauses' complement when present, plus this device's live session) gaps it.
            // The gaps the calendar actually draws: the derived account-wide pauses plus the live tail of the
            // pause THIS device is observing right now (from the last finalize to the now-line, capped at the
            // reopened session once the user returns) — so the band grows behind an advancing now-line instead
            // of appearing whole at the next derive. The tail also joins the complement below, so an ongoing
            // pause is never mistaken for activity that would carve the "Sleep" band.
            // PRD §12/§15 on-demand past fill: the engine's [inactivityGaps] only derives back 168h, so a week older
            // than that would render empty. Re-derive the account-wide pauses for DISPLAY from the full stored
            // session history over a floor that reaches the displayed span — any past day then fills on demand (an
            // empty DB ⇒ the whole span is one open-ended inactivity gap). Recomputed every frame from the
            // scrolled span, so nothing older than what is displayed is retained (memory). Over the near-term
            // window this reproduces the engine's value (same sessions); it only extends coverage further back.
            val displayFloorMillis =
                minOf(nowMillis - SchedulerDomain.SCHEDULE_HORIZON_MILLIS, visibleSpanStartMillis)
            val displayDerivedGaps =
                derivedGapsMemo.get(listOf(nowMillis, displayFloorMillis, activeSessions)) {
                Perf.measure("display.derivePauses") {
                    SchedulerDomain.derivePauses(
                        activeSessions.map { TaskTimeRange(it.startMillis, it.endMillis) },
                        displayFloorMillis,
                        nowMillis,
                    )
                }
                }
            val displayInactivityGaps =
                SchedulerDomain.displayInactivityGaps(displayDerivedGaps, inactiveSince, activeSince, nowMillis)
            // The account-wide NO-SCREEN periods over the displayed past — the recorded pauses, carved around
            // the §17 sleep windows. Nothing draws these as a band any more (the calendar shows the two layers
            // instead, and their overlap IS this set); they are kept for the diagnostics timeline, which is what
            // reconstructs a reported calendar anomaly without asking the user to describe the screen. Sub-minute
            // remnants are noise, not a real away-from-every-device pause — e.g. the few seconds between the §17
            // scheduled wake and a freshly-opened account's first session ([MIN_INACTIVITY_BAND_MILLIS]).
            val noScreenPeriods =
                SchedulerDomain.subtractRegions(displayInactivityGaps, displaySleepRegions)
                    .filter { it.endEpochMillis - it.startEpochMillis >= SchedulerDomain.MIN_INACTIVITY_BAND_MILLIS }
            // Diagnostics timeline (scripts/collect-diagnostics.bat): record the exact bands the calendar is
            // about to render, so an anomaly is reconstructable after the fact without describing the screen.
            // Keyed on a quantized INTERIOR-edge signature: the outermost edges track the sliding 168h window /
            // now-line every tick and would spam a line per second, but any real change — a band appearing,
            // vanishing, or a hole opening up inside the coverage — moves an interior edge or a count.
            val bandSignature = diagnosticsBandSignature(noScreenPeriods)
            // PRD §12 "∞ start": the earliest layer region is open-ended into the past when nothing precedes it
            // — no activity session, task record, or user-authored/materialized panel begins before it (an
            // emptied DB has none). Its start then renders as "∞" instead of a wall-clock time (which, clamped
            // to the 168h derive floor, would read the same hour:minute as `now`).
            val earliestEvidenceMillis =
                listOfNotNull(
                    activeSessions.minOfOrNull { it.startMillis },
                    displayState.panels.filterNot(SchedulerDomain::isRegeneratedPanel)
                        .minOfOrNull { it.startEpochMillis },
                    displayState.tasks.values.flatMap { it.record }.minOfOrNull { it.startEpochMillis },
                ).minOrNull()
            // This device's own lock history, once it was read, as the devices' layers show it. The rules read it through
            // the account's activity rows instead (`SchedulerEngine.recordOsUnlocksNow`, the pauses derived from them).
            val ownScannedLocked = lockedIntervals?.takeIf { lockHistoryScanned }
            val ownIsComputer = ownLayer == SchedulerDomain.ActivityLayer.NoComputerUnlocked
            // Where this device's OS log KNOWS it was unlocked — known only once the history was read; a peer's
            // layer is never known unlocked. Display only: the layers of the devices.
            val ownKnownUnlocked =
                SchedulerDomain.knownUnlockedRegions(ownScannedLocked, displayFloorMillis, nowMillis)
            val tasksInPeriods = TreeConstraints.tasksInPeriods(displayState)
            val placedStanding =
                SchedulerDomain.placedTasksOutsideBreaks(displayState.panels, displaySidePanels, tasksInPeriods)
            // The live band of the Sleep toggle is the user's own word, like a drawn period: it stays whole.
            val retractedSleepPanels =
                SchedulerDomain.giveWayToPlacedTasks(
                    displaySleepPanels.filterNot { it.id == "sleep-live" }, displayState.periodKindConfig,
                    // It gives way to a task panel the user placed, where it stands: not under a break that refuses it — the
                    // panel is retracted there, and the band is what shows behind the break.
                    placedTasks = placedStanding, tasks = tasksInPeriods,
                ) + liveSleepBand
            // Done periods (PRD §8 task record, green) plus every calendar panel (PRD §8/§9 — auto and
            // user-authored, uniform blocks) drawn the same way; reminders (PRD §14) and screen breaks (PRD §15)
            // span the focused week.
            val baseCalendarRecords =
                Perf.measure("display.baseCalendarRecords") {
                (
                displayState.tasks.values.flatMap { task ->
                    // BOUNDED BY THE VISIBLE WINDOW, never by the account's history (docs/invariants/display-hot-path.md,
                    // ADR 0009). A task's `record` is every stretch of it ever worked, and this ran over all
                    // of them on every reading of the line: the release account carried 2333 of them against
                    // the ~150 a displayed week holds, and each one was clipped, wrapped and handed to the
                    // calendar to cull again. Nothing outside `[displayFloor, the end of the days on screen]`
                    // can be drawn, and scrolling re-derives (the span is one of the memo's own keys).
                        // calendar_requirements.md § width sharing: *"A task that has task children doesn't have a block
                        // on the calendar (even if scheduled)."*
                        if (task.record.isEmpty() || !SchedulerDomain.isLeafTask(displayState, task.id)) emptyList() else task.record.filter {
                            it.endEpochMillis >= displayFloorMillis && it.startEpochMillis <= visibleSpanEndMillis
                        }
                        .map { CalendarRecord(title = task.title, range = it, taskId = task.id) }
                } + mergePanelsForDisplay(
                    SchedulerDomain.giveWayToPlacedTasks(
                            // The user's own periods less what a line of an older build crossed of them (`afterCrossings`).
                            SchedulerDomain.afterCrossings(
                                SchedulerDomain.panelsWithABlock(displayState, displayWorkPlanPanels),
                                displayState.periodCrossings, displayState.periodKindConfig,
                            ),
                        displayState.periodKindConfig,
                        placedTasks = placedStanding, tasks = tasksInPeriods,
                    ),
                    displayReminderPanels, displaySidePanels, retractedSleepPanels,
                    displayState.showScreenBreaks, displayState.showReminders,
                    displayState.screenBreaks,
                    // § *Progressive Calculation*: the same front the derived inactivity bands stop at, below —
                    // where the plan stops being the scheduler's settled answer and starts being the far-week
                    // fill's display-only continuation of it.
                    definitiveFrontMillis =
                        definitiveFrontMillis,
                    categoryTitles = displayState.categories.associate { it.id to it.title },
                )
                )
                }
            // PRD §8: **the whole timeline is accounted for** — every stretch is either a TASK PANEL or a
            // restrictive period — so whatever the panels leave uncovered is drawn as a derived INACTIVITY
            // period (the user's rule: "the only stretches with no task panel and no inactivity period are the
            // ones the scheduler has no definitive schedule for yet").
            //
            // The far end is therefore the **definitive-schedule front**, not the now-line: the past's empty
            // stretches and the future's are the same statement, derived from what happened and from the plan
            // respectively, and the one place the rule may fail to hold is `[front, +∞)` where there is no answer
            // yet to give. (Bounded by the visible window like every other display derivation, ADR 0009: the
            // front is already capped at the 168 h ceiling of what is on screen.)
            //
            // "Sleep" is subtracted rather than relabelled — the §17 bands draw and label themselves — as are the
            // user's own periods, which are real panels. A screen break and a no-screen period are deliberately
            // NOT subtracted: neither is a task panel, so idle time inside one is still idle (and the break's own
            // band draws over whatever is underneath it). See [derivedInactivityBands], which also drops the
            // sub-minute seams between adjacent panels.
            //
            // Display-only: no `entryId`, so the period is neither removable nor separately draggable — until the
            // user EDITS it, which is what lays the real panel (the period editor's Save). ADR 0002: an
            // observation stays derived, a statement is stored.
            // The Inactivity the hole rule laid where a dragged block stood is drawn as part of the derived band, not as a
            // box beside it ([SchedulerDomain.isDerivedInactivityFill], anomaly 2026-10-10).
            val inactivityFillIds =
                displayState.panels.filter(SchedulerDomain::isDerivedInactivityFill).mapTo(HashSet()) { it.id }
            val drawnBaseRecords =
                if (inactivityFillIds.isEmpty()) baseCalendarRecords
                else baseCalendarRecords.filterNot { it.entryId != null && it.entryId in inactivityFillIds }
            // A task with sub-tasks has no block to draw, but where it is on the timeline a task is: `Inactivity` *"is where
            // there is no task"* (`default_scheduler_rules_english.md`).
            val pastCoveredRegions =
                drawnBaseRecords
                    .filterNot { it.reminder || it.alarm || it.screenBreak || it.noScreen }
                    .map { it.range } +
                    SchedulerDomain.undrawnWork(displayState, displayFloorMillis, visibleSpanEndMillis)
            val inactivityUntilMillis =
                maxOf(nowMillis, definitiveFrontMillis)
            val pastInactivityRecords =
                Perf.measure("display.inactivityBands") {
                SchedulerDomain.derivedInactivityBands(pastCoveredRegions, displayFloorMillis, inactivityUntilMillis)
                    .let { gaps ->
                        // PRD §12 "∞ start": the earliest band is open-ended into the past when nothing precedes it.
                        val open = SchedulerDomain.derivedBandsOpenStart(gaps, earliestEvidenceMillis)
                        gaps.map { gap ->
                            CalendarRecord(
                                title = "Inactivity",
                                range = gap,
                                inactivity = true,
                                restrictiveKind = PeriodKinds.INACTIVITY,
                                openStart = open != null && gap.startEpochMillis == open,
                            )
                        }
                    }
                }
            // PRD §8 calendar LAYERS: two decorative oblique-line layers over the timeline — one for "no computer
            // was unlocked", one (opposite slope) for "no phone was unlocked". Where BOTH fall, the stretch is a
            // NO-SCREEN period (the user's own definition), which is the same set §9 places the off-screen tasks
            // in and §15 counts as a pause.
            //
            // Each layer has two sources, answering different halves of the timeline:
            //   • the PAST is evidence — that device kind's own OS lock/standby history, or, when no device of the
            //     kind can be asked at all, the whole asked past (a device nobody can vouch for was locked).
            //   • the FUTURE is assertion — nothing has been observed yet, so only what the rules PROMISE will be
            //     unlocked-by-nobody counts: the §17 sleep windows and the §15 screen breaks, **each only when
            //     its kind carries the layer** (the period edit window's companions,
            //     [org.example.project.scheduler.domain.PeriodKindConfig.assertedLayers]). By default neither does:
            //     a sleep window carries a "no screen" period, which is its own statement with its own drawing,
            //     and a break is an inactivity period, which carries nothing.
            // The user's own periods assert a layer by their KIND and its companions (PRD §8,
            // [SchedulerDomain.assertedLayerRanges]) — a "no computer unlocked" / "no phone unlocked" period is the
            // user saying ONE of them. The derivation never overwrites either.
            val periodKindConfig = displayState.periodKindConfig
            val sleepAssertedLayers = periodKindConfig.assertedLayers(PeriodKinds.SLEEP)
            val futureSleepRegions =
                if (sleepAssertedLayers.isEmpty()) {
                    emptyList()
                } else {
                    displaySleepRegions.filter { it.endEpochMillis > nowMillis }
                        .map { TaskTimeRange(maxOf(it.startEpochMillis, nowMillis), it.endEpochMillis) }
                }
            val layerRecords =
                Perf.measure("display.layerRecords") {
                // Every kind the periods the user drew state, through the account's rules — the away spells counted
                // as this device's fake layer, so a drawn "no screen" does not lay "no computer unlocked" over an
                // away spell ("except when the 'or' condition is already verified"). And where this device's OS log
                // KNOWS it was unlocked in the past, the "or" lays "not on a computer" instead (user rule,
                // 2026-10-01).
                val stated =
                    SchedulerDomain.statedKindRegions(
                        // The layers a period lays stop where the period does: less what a mode-1 line crossed of it.
                        SchedulerDomain.afterCrossings(
                            shownPlanPanels, displayState.periodCrossings, periodKindConfig,
                        ),
                        periodKindConfig,
                        away = mapOf(PeriodKinds.fakeLayerKind(ownLayer) to declaredAwayRegions),
                        knownAbsent = mapOf(PeriodKinds.layerKind(ownLayer) to ownKnownUnlocked),
                        // What the Sleep window gives way to is the placed panels where they STAND — as for its band.
                        placedTasks = placedStanding,
                        // The breaks drawn: each carries a "no screen" period, which lays the layers like a drawn one.
                        breaks =
                            if (displayState.showScreenBreaks) {
                                displaySidePanels.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
                            } else {
                                emptyList()
                            },
                    )
                SchedulerDomain.ActivityLayer.entries.flatMap { layer ->
                    // Every device of the layer's kind associated with the account: this one by its OS record, the others by
                    // the rows the account holds of them (their sessions and their OS records). Null only where nothing
                    // can tell; this device's record not read yet, nothing known locked.
                    val layerLocked =
                        org.example.project.scheduler.domain.DeviceAssociation.layerLocked(
                            layer = layer,
                            ownLayer = ownLayer,
                            ownLocked = lockedIntervals,
                            ownScanned = lockHistoryScanned,
                            ownAssociated = ownAssociated,
                            rows = activeSessions,
                            ownDeviceId = engine.ownDeviceId,
                            sinceMillis = displayFloorMillis,
                            untilMillis = nowMillis,
                        )
                    // The "I'm away" stretches belong to THIS device's FAKE layer alone — a press on the computer says
                    // nothing about the phone, and a device declared away is unlocked (`docs/scheduler/scheduler_requirements.md`
                    // § *$now line$ 3 modes*: "not on a computer", drawn as its own band below).
                    val layerAway = if (layer == ownLayer) declaredAwayRegions else emptyList()
                    // What the RULES promise for this layer: the breaks and the future sleep windows whose kind
                    // carries it.
                    val layerAssertedAll =
                        SchedulerDomain.mergeOccupied(
                            displaySidePanels
                                .filter {
                                    it.restrictiveKind.isNotEmpty() &&
                                        layer in periodKindConfig.assertedLayers(it.restrictiveKind)
                                }
                                .map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) } +
                                (if (layer in sleepAssertedLayers) futureSleepRegions else emptyList()),
                        )
                    // The periods the user DREW asserting this layer (PRD §8, by their kind). Hoisted because
                    // it is the second half of what the dots below are asked about: a hand-drawn period and an
                    // away spell are the same thing said two ways — the user's own word about who was at a
                    // screen — while everything in [layerAssertedAll] is the APP promising something.
                    val layerStated = stated[PeriodKinds.layerKind(layer)].orEmpty()
                    val regions =
                        SchedulerDomain.layerRegions(
                            lockedIntervals = layerLocked,
                            assertedRegions = layerAssertedAll + layerStated,
                            sinceMillis = displayFloorMillis,
                            untilMillis = nowMillis,
                        )
                    // The FAKE layer: the away spells and the periods drawn of the fake kind, wherever the real layer
                    // is not ("'not on a computer' can't be with 'no computer unlocked'").
                    val fakeRegions =
                        SchedulerDomain.fakeLayerRegions(
                            layerAway + stated[PeriodKinds.fakeLayerKind(layer)].orEmpty(),
                            regions,
                        )
                    // PRD §8: the sub-stretches of
                    // this hatch that a device of the layer's kind really was UNLOCKED for, the user having said
                    // otherwise — a period they drew over hours already
                    // elapsed. They are drawn DOTTED, so the band is emitted as one record per stretch of each
                    // kind rather than one per merged region. Nothing else about them differs: same title, same
                    // layer, so the hover bubble names the layer once whichever piece the cursor is over (the
                    // time it reads beside it is that piece's, which is the stretch the dots are true of).
                    //
                    // The dots are NOT the blue outline again ("an outline says who put this here", 2026-09-12,
                    // which is why they were deleted that morning and restored that afternoon): an outline says
                    // a hand placed this — the away button places no period at all, and a drawn period wears one
                    // whether or not anything contradicts it — while the dots say the machine's own log
                    // disagrees. Both marks, two questions.
                    val declared =
                        SchedulerDomain.declaredLayerRegions(
                            regions = regions,
                            declaredRegions = layerStated,
                            lockedIntervals = layerLocked,
                            sinceMillis = displayFloorMillis,
                            untilMillis = nowMillis,
                        )
                    // PRD §12 "∞ start": the earliest layer region is open-ended into the past when nothing at all
                    // precedes it (an emptied DB) — its drawn start is only the display floor, so it reads "∞".
                    // Asked of the MERGED regions, so splitting a band for the dots cannot move the ∞.
                    val layerOpenStart = SchedulerDomain.derivedBandsOpenStart(regions, earliestEvidenceMillis)
                    // "Not on a computer" IS the dotted oblique lines (user, 2026-10-01): a stretch the user said nobody
                    // was at while the OS saw the device unlocked is that kind, drawn and named as its fake band — not a
                    // dotted copy of the real layer under the real layer's name.
                    val solid = SchedulerDomain.subtractRegions(regions, declared)
                    solid.map { region ->
                        CalendarRecord(
                            title = layer.calendarLabel,
                            range = region,
                            layer = layer,
                            openStart = layerOpenStart != null && region.startEpochMillis == layerOpenStart,
                        )
                    } +
                        SchedulerDomain.mergeOccupied(fakeRegions + declared).map { region ->
                            CalendarRecord(
                                title = PeriodKinds.periodTitle(PeriodKinds.fakeLayerKind(layer)),
                                range = region,
                                layer = layer,
                                layerFake = true,
                            )
                        }
                }
                }
            layersHolder.records = layerRecords
            layersHolder.config = periodKindConfig
            // Where each stands: under a break that refuses it a placed panel is not there, and takes no layer.
            layersHolder.placed =
                SchedulerDomain.placedTasksOutsideBreaks(
                    shownPlanPanels.filter { SchedulerDomain.isUserPlaced(it) && !it.isRestrictivePeriod },
                    if (displayState.showScreenBreaks) displaySidePanels else emptyList(),
                    tasksInPeriods,
                )
            layersHolder.tasks = tasksInPeriods
            layersHolder.breaks =
                if (displayState.showScreenBreaks) {
                    displaySidePanels.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) to it.restrictiveKind }
                } else {
                    emptyList()
                }
            val calendarRecords = drawnBaseRecords + pastInactivityRecords + layerRecords +
                displayAlarmOccurrences.map { occurrence ->
                    // PRD §18: a zero-duration marker at the ring instant. Named by the alarm's label, falling
                    // back to its time of day so a nameless alarm still reads as something on the calendar.
                    CalendarRecord(
                        title =
                            occurrence.entry.label.ifBlank {
                                formatAlarmClockTime(occurrence.entry.timeOfDayMinutes)
                            },
                        range = TaskTimeRange(occurrence.instant, occurrence.instant),
                        entryId = occurrence.entry.id,
                        entryIds = listOf(occurrence.entry.id),
                        alarm = true,
                        // PRD §8: ORANGE — an alarm is a RULE (a time of day on a set of weekdays), like a
                        // §17 sleep window, and this marker is one occurrence of it. The calendar's element
                        // window can now state one, which does not change what it is: what that window
                        // writes is the rule, through `SetAlarms`. BLUE for the one ring the user dragged away
                        // from its rule (an isolated row).
                        outline = SchedulerDomain.ringOutline(occurrence.entry.isolated),
                    )
                } +
                displayTimerOccurrences.map { occurrence ->
                    // PRD §18 Timers: the alarm marker unchanged, save for the bit that says which it is. Named
                    // by the timer's label, falling back to its DURATION (an alarm falls back to its time of day,
                    // but that is the thing a timer is not — what it says about itself is how long it runs).
                    CalendarRecord(
                        title =
                            occurrence.entry.label.ifBlank {
                                TimerDomain.formatDuration(occurrence.entry.durationSeconds)
                            },
                        range = TaskTimeRange(occurrence.instant, occurrence.instant),
                        entryId = occurrence.entry.id,
                        entryIds = listOf(occurrence.entry.id),
                        alarm = true,
                        timer = true,
                        // PRD §8: ORANGE for the same reason as the alarm's — the §18 window owns both.
                        outline = SchedulerDomain.ringOutline(occurrence.entry.calendarPlaced),
                    )
                }
            // The periods as drawn, for "what can be added there" ([SearchDomain.calendarKindsAt]).
            layersHolder.periods =
                calendarRecords.mapNotNull { record ->
                    val kind =
                        when {
                            record.layer != null || record.alarm || record.reminder -> null
                            record.sleep -> PeriodKinds.SLEEP
                            record.screenBreak -> record.breakKind.ifBlank { PeriodKinds.INACTIVITY }
                            else -> record.restrictiveKind.takeIf { it.isNotBlank() }
                        }
                    kind?.let { record.range to it }
                }
            layersHolder.span = TaskTimeRange(visibleSpanStartMillis, visibleSpanEndMillis)
            return CalendarDisplay(
                records = calendarRecords,
                displayFloorMillis = displayFloorMillis,
                bandSignature = bandSignature,
                noScreenPeriods = noScreenPeriods,
                sidePanelCount = displaySidePanels.size,
                workPlanPanelCount = displayWorkPlanPanels.size,
            )
        }
        // …and it is asked through a memo on EVERY value it reads (see [CalendarDisplayMemo]). `App`'s body
        // re-runs for every state change there is, and all but a few of them change nothing this derivation
        // looks at — an appended diagnostic row, a moved selection, a navigated window. Each entry below is
        // a value the function above reads; nothing it reads may be left out (a missing one would freeze the
        // calendar on the reading taken before that value moved), and nothing it does not read belongs here
        // (an extra one only costs a miss).
        val displayCache = remember { CalendarDisplayCache() }
        val calendarInputs =
                    listOf(
                        visibleSpanStartMillis, visibleSpanEndMillis, today, tz, ownLayer,
                        // What `workPlanPanels` IS, rather than the list itself: past the 168 h ceiling it is
                        // the far-week fill, and below it `shownState.panels` — which is one of the two
                        // held apart below, so naming the list here would defeat the re-label (a rename
                        // rewrites it, and the key would miss before the shortcut was ever asked).
                        visibleSpanBeyondNearHorizon, farDetached, farWeekPlan,
                        shownState.screenBreaks,
                        shownState.periodKindStyles, shownState.timers, shownState.alarms,
                        shownState.chores, shownState.sleep, shownState.sleepingSinceMillis,
                        shownState.showScreenBreaks, shownState.showReminders, shownState.userRules,
                        inactivityGaps, activeSince, inactiveSince, activeSessions,
                        declaredAwaySpans,
                        lockedIntervals, lockHistoryScanned,
                        // Without where the line is in it: the engine re-publishes the record every 20 s to move
                        // that alone, and the calendar reads it only to know the record is not two days stale.
                        shownFrozenBreaks?.copy(untilMillis = 0L, lineMillis = 0L),
                    )
        // The two the RENAME moves are held apart from the rest so a title-only change can be re-labelled instead of
        // re-derived (see [CalendarDisplayCache]).
        fun calendarDisplayAt(instantMillis: Long, publish: Boolean): CalendarDisplay =
            displayCache.get(
                key = listOf(instantMillis, publish) + calendarInputs,
                tasks = shownState.tasks,
                panels = shownState.panels,
            ) { deriveCalendarDisplay(instantMillis, shownState, shownFrozenBreaks, publish) }
        // User rule 2026-10-15 — THE RULES OVER A LONGER INTERVAL ([CalendarChain]): the calendar is read at the line
        // and one millisecond later (the motion of every edge, ADR 0009), then again AHEAD of the line at every
        // boundary that reading names, by the effect below. Keyed on the inputs and never on the instant: the line
        // moving rebuilds nothing, and the window switches from piece to piece on its own. A changed input reads it
        // again from where the line IS — never from [nowMillis], which may be a whole piece behind it.
        fun calendarRealMillisFor(appMillis: Long): Long = clock.realMillisFor(appMillis)
        val calendarChainHolder = remember { CalendarChainHolder() }
        val calendarChain =
            calendarChainHolder.chainFor(
                calendarInputs, shownState.tasks, shownState.panels, tz,
                startMillis = { clock.nowMillis() },
                derive = ::calendarDisplayAt,
            )
        val calendarDisplay = calendarChain.first
        val calendarRecords = calendarChain.firstPiece.records
        // The chain kept read ahead of the line: one piece per idle moment, as long as it ends within the lookahead
        // of the line — while a calendar shows it; with none open only the piece the line is in, read when the line
        // leaves the last one (what the resample of the rules did before). Never in the frame of the change that
        // built the chain: a hand dragging a block rebuilds it on every step, and reads nothing ahead until it stops.
        val calendarOpenState = rememberUpdatedState(anyCalendarOpen)
        LaunchedEffect(calendarChain) {
            delay(CALENDAR_CHAIN_SETTLE_MILLIS)
            while (true) {
                val line = clock.nowMillis()
                val pieces = calendarChain.pieces.value
                val lookahead = if (calendarOpenState.value) CALENDAR_CHAIN_LOOKAHEAD_MILLIS else 0L
                if (line < pieces.first().startMillis) {
                    calendarChain.pieces.value = listOf(calendarPieceAt(line, tz, calendarChain.derive))
                } else if (calendarChainWantsPiece(pieces, line, lookahead)) {
                    Perf.count("calendar.pieceRead")
                    calendarChain.pieces.value = extendCalendarChain(pieces, line, tz, calendarChain.derive)
                } else {
                    delay(calendarRealMillisFor(pieces.last().endMillis - lookahead - line).coerceIn(1L, DISPLAY_RESAMPLE_CEILING_MILLIS))
                    continue
                }
                // One reading per frame at most: the frames in between stay the user's.
                delay(CALENDAR_CHAIN_READ_GAP_MILLIS)
            }
        }
        // A block held in the calendar: every record of the calendar its release would leave — what it makes
        // disappear gone, what comes with it (the "no screen" a sleep period carries) alongside it, the place it left
        // as the edges choose. Asked of the STORED state at every minute the hand moves it by, so what it removed is
        // back as soon as it moves on.
        val heldCalendarRecords =
            remember(heldCalendarPreview, heldPlan, nowMillis) {
                heldCalendarPreview?.let { deriveCalendarDisplay(nowMillis, plannedOf(it), it.second).records }
            }
        // Diagnostics timeline: the bands the calendar is about to render, logged once per change of their
        // interior-edge signature (see where [CalendarDisplay.bandSignature] is built).
        val bandSignature = calendarDisplay.bandSignature
        LaunchedEffect(bandSignature) {
            Diagnostics.log("calendar no-screen periods: ${Diagnostics.formatRanges(calendarDisplay.noScreenPeriods)}")
        }
        // The OS lock history is read again **only when it can hold something new** — the engine's screen edges
        // (a lock, an unlock, a wake, an "I'm away" press: `SchedulerEngine.screenEdges`) — or when the calendar
        // shows further back than was asked. It was re-read every ten minutes until 2026-10-02: a PowerShell
        // process on a timer, between two edges, for a history that had not moved.
        //
        // The floor is QUANTIZED (rounded DOWN to a day), or the effect would relaunch on every display tick:
        // [CalendarDisplay.displayFloorMillis] is `now − 168h` whenever the calendar is not scrolled past that,
        // so it slides with the now-line. Rounding down also means the window only ever grows between scans.
        val lockScanSince = (calendarDisplay.displayFloorMillis / LOCK_HISTORY_FLOOR_MILLIS) * LOCK_HISTORY_FLOOR_MILLIS
        val screenEdges by engine.screenEdges.collectAsState()
        // Read where the effect runs, never a key of it: the line moving on adds nothing to the history.
        val lockScanNow by rememberUpdatedState(nowMillis)
        LaunchedEffect(lockScanSince, screenEdges) {
            val since = lockScanSince
            val until = lockScanNow
            val scanned =
                withContext(Dispatchers.Default) {
                    deviceLockedIntervals(since, until)?.map { TaskTimeRange(it.startMillis, it.endMillis) }
                }
            lockedIntervals = scanned
            lockHistoryScanned = true
            // scripts/collect-diagnostics.bat: the layers are read from the OS, so an anomaly in them is an
            // anomaly in THIS answer — record it rather than asking the user to describe the hatching. One
            // line per scan (one per screen edge), not per frame.
            Diagnostics.log(
                if (scanned == null) {
                    "device lock history unavailable — ${ownLayer.name} assumed locked over the whole window"
                } else {
                    val hatchedMillis = scanned.sumOf { it.endEpochMillis - it.startEpochMillis }
                    "device lock history: ${scanned.size} locked span(s), " +
                        "${hatchedMillis / 3_600_000}h of ${(until - since) / 3_600_000}h, layer ${ownLayer.name}"
                },
            )
        }
        // Perf: the sizes every derivation above is O(). Recorded here rather than sampled from outside
        // because these are the exact lists the frame was built from — and a size that only grows is a
        // leak signal no heap reading can give (see [PerfLeakWatch]).
        if (Perf.enabled) {
            Perf.gauge("state.tasks", schedulerState.tasks.size.toLong())
            Perf.gauge("state.panels", schedulerState.panels.size.toLong())
            Perf.gauge("state.cells", schedulerState.cells.size.toLong())
            Perf.gauge("engine.activeSessions", activeSessions.size.toLong())
            Perf.gauge("engine.inactivityGaps", inactivityGaps.size.toLong())
            Perf.gauge("display.calendarRecords", calendarRecords.size.toLong())
            Perf.gauge("display.sidePanels", calendarDisplay.sidePanelCount.toLong())
            Perf.gauge("display.workPlanPanels", calendarDisplay.workPlanPanelCount.toLong())
            // The four bounded collections, gauged precisely BECAUSE they are bounded: each has a cap
            // (MAX_HISTORY_UNITS and the two log caps), so a value that keeps climbing past it is a cap
            // that stopped being applied, which is the shape every leak in this state has taken.
            Perf.gauge("state.historyUnits", schedulerState.histories.all().sumOf { it.second.units.size }.toLong())
            Perf.gauge("state.notificationLog", schedulerState.notificationLog.size.toLong())
            Perf.gauge("state.supabaseUsageLog", schedulerState.supabaseUsageLog.size.toLong())
        }

        // ---- The display's own clock ------------------------------------------------------------------
        //
        // `docs/scheduler/scheduler_requirements.md`: the scheduler returns a SET OF RULES, and everything above is read
        // out of it. So the display is a piecewise function of the now-line and there is nothing to poll:
        // nothing in the past is a function of the line (the past is frozen — only an event changes it), and
        // nothing in the future is either until the line crosses a boundary the rules themselves name. What
        // does follow the line — a pose the line drags, the panel growing behind it, a live band ending at it
        // — follows it AFFINELY, and [withLineMotion] has already read how: the calendar draws that motion
        // continuously on its own frame clock without asking this body again (ADR 0009).
        //
        // The FIXED bounds of everything just derived are the model's boundaries, and so are the instants a
        // bound that follows the line meets one of them or crosses a midnight: the model cannot change shape
        // before the first of those still ahead of the line. Hand them over and sleep until then (see
        // [SchedulerDomain.displayResampleDelayMillis]; [displaySleepMillis] converts the answer out of the
        // possibly-accelerated clock's time base and bounds it at both ends).
        //
        // Those boundaries are now the starts of the pieces the calendar's chain was read into ([CalendarChain]) —
        // the calendar itself switches at them, and this clock only keeps the rest of `App` at the same instants.
        // Read where the effect runs, never in this body, so a piece read ahead recomposes nothing here.
        val resampleChain = rememberUpdatedState(calendarChain)
        fun displayResampleDelay(): Long {
            val pieces = resampleChain.value.pieces.value
            val next = pieces.firstOrNull { it.startMillis > nowMillis }?.startMillis ?: pieces.last().endMillis
            return (next - nowMillis).coerceAtLeast(1L)
        }
        // The sim clock's [SimAppClock.reconfigured] bump restarts the sleep at once when acceleration is
        // turned on or off, so a speed change is never held up behind a sleep taken at the old speed.
        val simReconfigured by simClock.reconfigured.collectAsState()
        // Keyed on the TICK, never on the delay itself: this body recomposes for plenty of reasons that have
        // nothing to do with the clock (a peer's sync landing, an edit), and a key that moved with the answer
        // would restart the sleep each time — a busy enough app would then never reach the end of one and the
        // now-line would simply stop. The delay is read through [rememberUpdatedState] instead, so each
        // iteration still sleeps on the freshest answer.
        LaunchedEffect(clock, displayResampleTick, simReconfigured) {
            delay(displaySleepMillis(clock, displayResampleDelay()))
            nowMillis = clock.nowMillis()
            displayResampleTick++
        }

        // PRD §8: each task's own colour, so a task panel is drawn in the same colour as the task tree's
        // cell for that task. Both read the ACCOUNT's one [TaskHueMemo] — it holds the previous solution the
        // colour rule's ties are settled against, caches the answer per tree (so the two surfaces get the
        // identical map, not two derivations of it) and carries the debounce.
        val taskHues = rememberTaskHues(schedulerState)
        val taskPanelColors = remember(taskHues) { TaskPalette.accentColors(taskHues) }
        // The same hues read the other way, for the windows that NAME a task on an ordinary light surface
        // rather than drawing it on the timeline ([org.example.project.ui.TaskTitleLabel]).
        val taskSheetColors = remember(taskHues) { TaskPalette.sheetColors(taskHues) }
        // PRD §8: which period kinds refuse which task — what the calendar's drag preview retracts by, the
        // reducer's own question ([SchedulerDomain.periodRefuses]) asked of the same tasks.
        val periodRefusalTasks = TreeConstraints.tasksInPeriods(schedulerState)
        val periodRefusal = remember(periodRefusalTasks) {
            { taskId: TaskId?, kind: String -> SchedulerDomain.periodRefuses(periodRefusalTasks, taskId, kind) }
        }
        // User rule 2026-10-08: **a held block remembers its length** — a period put across the line, in whatever
        // mode, is `[…, line[ ∪ ]line, …]`: the line takes its own instant and no more, so the period stands where the
        // hand has it. (2026-10-05 → 10-08 a period that is or carries "no screen" was cut to `]line; its end]` under a
        // mode-1 line and shortened as it was carried across.) What the line then crosses of it gives way as it is
        // crossed, which is the stated period's own rule (`scheduler.md` § *A period the user stated gives way*).
        val periodAtLine = remember { { _: String, range: TaskTimeRange -> range as TaskTimeRange? } }
        SideEffect {
            calendarElementDrag.atLine = periodAtLine
            calendarElementDrag.refuses = periodRefusal
            // "What can be added there" is asked of the periods as the calendar DRAWS them (anomaly 2026-10-07).
            SearchDomain.drawnPeriodKindsAt = { calendarLayers.periodKindsAt(it) }
        }
        // User rule 2026-10-03: every id suggestion list's task row is the Search window's task result row, configured
        // ([TaskIdentityRow]). Its paths are one walk of every tree, measured when the trees change — never per row.
        val identityPaths =
            remember(schedulerState.cells, schedulerState.lists, schedulerState.tasks) {
                SearchDomain.allPathsInAnyTree(schedulerState)
            }
        val taskIdentityRow: @Composable (EditMenuItem) -> Unit = { item ->
            TaskIdentityRow(schedulerState, identityPaths, item, onIntent = { vm.dispatch(it) }, onDeepCopyCell = { openDeepCopySearch(it) })
        }
        val patternExceptionDispatch = remember(vm) { { intent: SchedulerIntent -> vm.dispatch(intent) } }
        val appNowMillis = remember(clock) { { clock.nowMillis() } }
        val contextSizeWriter = remember(vm) {
            { id: String, widthDp: Int, heightDp: Int ->
                val before = vm.state.value.contextDefaults
                val after = org.example.project.scheduler.domain.ContextDomain.withSize(before, id, widthDp, heightDp)
                if (after != before) vm.dispatch(SchedulerIntent.SetContextDefaults(after))
            }
        }
        CompositionLocalProvider(
            // What "Now" beside every time field reads ([org.example.project.ui.InstantButtons]): the app's clock.
            org.example.project.ui.LocalEditRefusals provides editRefusals,
            org.example.project.ui.LocalAppNowMillis provides appNowMillis,
            org.example.project.ui.LocalWorkplaceRuns provides workplaceRuns,
            LocalTaskIdentityRow provides taskIdentityRow,
            // User rule 2026-11-25: what each menu and drop-down opens with ([org.example.project.scheduler.domain.ContextDomain]).
            org.example.project.ui.LocalContextDefaults provides org.example.project.scheduler.domain.ContextDomain.effectiveDefaults(schedulerState),
            // User rule 2026-11-27: a window's head writes its size as its context's.
            org.example.project.ui.LocalContextSizeWriter provides contextSizeWriter,
            LocalPeriodRefusal provides periodRefusal,
            org.example.project.ui.LocalPeriodAtLine provides periodAtLine,
            org.example.project.ui.LocalCalendarElementDrag provides calendarElementDrag,
            org.example.project.ui.LocalPatternExceptionState provides schedulerState,
            org.example.project.ui.LocalPatternExceptionDispatch provides patternExceptionDispatch,
            org.example.project.ui.LocalHeldCalendarRecords provides heldCalendarRecords,
            LocalTransientMenuHost provides transientMenus,
            // User rule 2026-11-20: every Search window's bar finds its pin here, by its own id and the stored window's.
            org.example.project.ui.LocalSearchBarPins provides searchBarPins,
            org.example.project.ui.LocalPopupFocus provides popupFocus,
            org.example.project.ui.LocalSearchPartsStore provides searchPartsStore,
            org.example.project.ui.LocalSectionSelections provides sectionSelections,
            org.example.project.ui.LocalPopupMemory provides popupMemory,
            org.example.project.ui.LocalMenuKeyForward provides menuKeyForward,
            org.example.project.ui.LocalCellEditPopupHost provides cellEditPopups,
            org.example.project.ui.LocalFieldSearchPopupHost provides fieldSearchPopups,
            LocalWindowFrameHost provides windowFrames,
            org.example.project.ui.LocalPopupDetacher provides popupDetacher,
            LocalHeadObstacle provides menuToggleBounds,
            LocalWindowChromeMemory provides windowChromeMemory,
            LocalMenuButtonHost provides menuButtonHost,
            org.example.project.ui.LocalMenuCustomizer provides menuCustomizer,
            // PRD §8: a task cell's "go to calendar", for every surface that draws the cell's menu.
            LocalCalendarGoTo provides calendarGoTo,
            // The period edit window's companions + drawings, for everything that draws a period.
            LocalPeriodKindConfig provides schedulerState.periodKindConfig,
        ) {
        // Whether anything in the app holds the keyboard: with nothing, a key reaches no modifier here ([AppKeyFallback]).
        var keyboardHeld by remember { mutableStateOf(false) }
        // `calendar_requirements.md` § Lock calendar window: Space, wherever the keyboard is in a window showing the calendar.
        val typingWatch = remember { org.example.project.ui.TypingWatch() }
        fun lockFocusedCalendar(event: androidx.compose.ui.input.key.KeyEvent): Boolean {
            if (!org.example.project.ui.locksCalendar(event, typingWatch)) return false
            val id = windowFrames.focusedId?.takeIf { it in calendarWindowIds() } ?: return false
            calendarViews[id]?.setLockNowLine(true) { if (calendarLockWindow == id) calendarLockOnTask = false }
            return true
        }
        LocalAppKeyFallback.current?.onKey = { event ->
            calendarElementDrag.onKey(event.key == Key.CtrlLeft || event.key == Key.CtrlRight, event.type == KeyEventType.KeyDown)
            if (keyboardHeld) false
            else undoRedoIntentFor(event)?.let { intent -> walkPositions(intent) || run { vm.dispatch(intent); true } } ?: lockFocusedCalendar(event)
        }
        // The Sleep / Work press undone or redone: the server hears of it as it heard of the press.
        LaunchedEffect(schedulerState.sleepingUntilMillis) { vm.sleepModeChanged(schedulerState.sleepingUntilMillis) }
        org.example.project.ui.WatchTyping(typingWatch) {
        Box(
            modifier = Modifier
                .background(MaterialTheme.colorScheme.background)
                .safeContentPadding()
                .fillMaxSize()
                .onFocusChanged { keyboardHeld = it.hasFocus }
                .calendarDragPointer(calendarElementDrag)
                // The one observer that closes a right-click MENU. It sits above the lateral menu too — a
                // menu button opens or focuses a window, which is exactly "the user asked for something
                // else". Windows are not dismissed by it: nothing takes a window away (`PopupWindows.kt`).
                .transientMenuDismissRoot(transientMenus)
                // PRD §5: the history chords in EVERY window. A key event bubbles from the focused element up
                // to here, so this only sees a chord no window answered itself (the tree, the calendar and the
                // Alarms window do; a text field keeps its own Ctrl+Z) — and the reducer makes it relative to
                // the focused window, whichever that is.
                // User rule 2026-10-15: the window bar's tabs walked from the keyboard as in Chrome, and the moves of
                // the focus undone and redone, in EVERY window — on the PREVIEW pass, so the stroke is the walk's
                // before a text field or the tree's own Tab can take it ([TabWalk]).
                .pointerInput(engine) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            engine.userAction()
                        }
                    }
                }
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown) engine.userAction()
                    calendarElementDrag.onKey(event.key == Key.CtrlLeft || event.key == Key.CtrlRight, event.type == KeyEventType.KeyDown)
                    val chord = undoRedoIntentFor(event)
                    // User rule 2026-11-11: the walk through every window's positions goes through the pop-ups first —
                    // taken here, before a surface walks the history with it.
                    if (walkPositions(chord)) return@onPreviewKeyEvent true
                    // On the way down: a button or a switch clicked last would take Space as a press of itself.
                    if (lockFocusedCalendar(event)) return@onPreviewKeyEvent true
                    // User rule 2026-11-12: Ctrl+Shift+Z / Ctrl+Shift+Y walk every window's changes, so they are no
                    // surface's: taken before the focused element, which would answer with its own (a text field's redo).
                    if (chord == SchedulerIntent.UndoAll || chord == SchedulerIntent.RedoAll) {
                        vm.dispatch(chord)
                        return@onPreviewKeyEvent true
                    }
                    val move =
                        org.example.project.ui.TabWalk.moveFor(
                            event.key, event.type == KeyEventType.KeyDown, event.isCtrlPressed || event.isMetaPressed,
                            event.isShiftPressed, event.isAltPressed,
                        ) ?: return@onPreviewKeyEvent false
                    when (move) {
                        org.example.project.ui.TabWalk.Move.BarNext -> windowFrames.walkTabsInBarOrder(+1)
                        org.example.project.ui.TabWalk.Move.BarPrevious -> windowFrames.walkTabsInBarOrder(-1)
                        // The state's focus moves; the window it names is brought back by the focus walk's effect.
                        org.example.project.ui.TabWalk.Move.FocusUndo -> vm.dispatch(SchedulerIntent.UndoFocus)
                        org.example.project.ui.TabWalk.Move.FocusRedo -> vm.dispatch(SchedulerIntent.RedoFocus)
                        org.example.project.ui.TabWalk.Move.CloseWindow -> windowFrames.closeFocused()
                    }
                    // Taken even with nothing to go to: the stroke is the walk's, never a Tab typed into a field.
                    true
                }
                .onKeyEvent { event ->
                    val intent = undoRedoIntentFor(event) ?: return@onKeyEvent false
                    vm.dispatch(intent)
                    true
                }
        ) {
            // The reduce bar is drawn OVER the lateral menu, so the app is inset by its height only where
            // the windows live — the content area below.
            val minimizedInset = if (windowFrames.registrations.isNotEmpty()) org.example.project.ui.WINDOW_TRAY_HEIGHT else 0.dp
            // Every press heard, for a menu drawn in the window to know a right-click's ([org.example.project.ui.InWindowPresses]).
            Row(modifier = Modifier.fillMaxSize().then(org.example.project.ui.recordsPressesModifier())) {
                // User rule 2026-10-08: the whole menu under the page button is the user's list — windows' buttons and
                // controls of the app ([MenuControl]), drawn by the one code each has ([MenuControlItem]).
                // The menu is no window: what its controls change is undone from whichever one has the focus.
                fun inMenu(intent: SchedulerIntent): SchedulerIntent =
                    SchedulerIntent.MadeIn(org.example.project.scheduler.state.HistoryWindow.Menu, "", intent)
                val menuControlHost =
                    org.example.project.ui.MenuControlHost(
                        state = schedulerState,
                        sleeping = schedulerState.isSleeping(nowMillis),
                        onlineStatus = if (vm.syncState == null) null else syncStatusLabel(syncStateValue, accountValue),
                        displayMode = calendarDisplayMode,
                        onSetVoice = { vm.dispatch(inMenu(SchedulerIntent.SetNotificationVoice(it))) },
                        // PRD §11: the Notifications switch. Driven through the ENGINE, not straight to the reducer,
                        // because switching off also withdraws the notifications the OS is already showing — see
                        // [SchedulerEngine.setNotificationsEnabled].
                        onSetNotifications = { engine.setNotificationsEnabled(it, madeIn = org.example.project.scheduler.state.HistoryWindow.Menu) },
                        onSetSoundMuted = { vm.dispatch(inMenu(SchedulerIntent.SetSoundMuted(it))) },
                        onSetPopupsFarFromBottomRight = { vm.dispatch(inMenu(SchedulerIntent.SetPopupsFarFromBottomRight(it))) },
                        onLookAwayNow = { engine.restartLookAway() },
                        onSwitchTask = { engine.forceTaskSwitch() },
                        onToggleSleepWork = {
                            if (schedulerState.isSleeping(clock.nowMillis())) {
                                vm.setSleepMode(null, byUser = true)
                            } else {
                                vm.setSleepMode(
                                    SchedulerDomain.nextWakeInstantMillis(schedulerState.sleep, clock.nowMillis(), tz),
                                    byUser = true,
                                )
                            }
                        },
                        onPingThisTime = { engine.userAction() },
                        onOpenOnline = { openNewWindow(FloatingWindow.Online) },
                        onSetAutoSchedule = { vm.dispatch(inMenu(SchedulerIntent.SetAutomaticSchedule(it))) },
                        onSetReminders = { vm.dispatch(inMenu(SchedulerIntent.SetShowReminders(it))) },
                        onSetScreenBreaks = { vm.dispatch(inMenu(SchedulerIntent.SetShowScreenBreaks(it))) },
                        onSetDisplayMode = {
                            vm.dispatch(inMenu(SchedulerIntent.SetCalendarDayMode(it == org.example.project.ui.CalendarDisplayMode.Day)))
                        },
                        onSetPlanTimeLimit = { vm.dispatch(inMenu(SchedulerIntent.SetPlanResources(it))) },
                        projectUsage = projectUsageValue,
                        projectUsageMiss = projectUsageMissValue,
                        onRefreshProjectUsage = { vm.refreshProjectUsage() },
                        // User rule 2026-11-04: the server this device syncs with (docs/SERVER_SETUP.md).
                        serverChoice = serverChoiceValue,
                        serverChangePending = serverChangePendingValue,
                        serverVersion = serverVersionValue,
                        onChooseServer = { vm.chooseServer(it) },
                        // Read when the log changes, never per tick (`display-hot-path.md`): it is a call's doing, not time's.
                        deviceMonthUsage = remember(schedulerState.supabaseUsageLog) {
                            org.example.project.scheduler.domain.deviceMonthUsage(schedulerState.supabaseUsageLog, clock.nowMillis(), tz)
                        },
                        onSetDatabaseLimits = { server, device -> vm.dispatch(inMenu(SchedulerIntent.SetDatabaseLimits(server, device))) },
                        onSetMinimumTimeWeight = { vm.dispatch(inMenu(SchedulerIntent.SetMinimumTimeWeight(it))) },
                        onSetUserRules = { vm.dispatch(inMenu(SchedulerIntent.SetUserRules(it))) },
                        nowMillis = { clock.nowMillis() },
                        onEditScript = { before, after, shownAt ->
                            val earlier = vm.state.value.editRefusal
                            vm.dispatch(SchedulerIntent.EditScript(before, after, shownAt))
                            vm.state.value.editRefusal.let { it == null || it === earlier }
                        },
                        onSetSleepSchedule = { vm.dispatch(inMenu(SchedulerIntent.SetSleepSchedule(it, today.toEpochDays().toLong()))) },
                        onSetSoundVolume = { vm.dispatch(inMenu(SchedulerIntent.SetSoundVolume(it))) },
                        claudeLogs = claudeLogs,
                        onSetClaudeLogsDirectory = { setClaudeLogsDirectory(it) },
                        onRefreshClaudeLogs = { refreshClaudeLogs() },
                        claudeSoundsVolume = claudeSoundsVolume,
                        onSetClaudeSoundsVolume = { setClaudeSoundsVolume(it) },
                    )
                // The lateral menu is omitted entirely while collapsed, so the content takes the full width
                // ("completely disappear to the left"). The collapse toggle lives outside it (see below).
                // User rule 2026-11-13: the left-side menu is a Search window — its configuration kept as any Search
                // window's (its placement row, its History Units), its ▾ windows named after it.
                val menuSearchConfig =
                    searchConfigs[org.example.project.ui.LATERAL_MENU_ID]
                        ?: (SearchDomain.Config.decode(placements[org.example.project.ui.LATERAL_MENU_ID]?.config)
                            ?: org.example.project.scheduler.domain.ContextDomain.opened(org.example.project.scheduler.domain.ContextDomain.effectiveDefaults(schedulerState), org.example.project.ui.LATERAL_MENU_SEARCH))
                            // Healed: an older build listed its items as options ("Types: option"), or (2026-11-21) no
                            // type at all — its rows are now "In the left-side menu of"'s answer.
                            .let(SearchDomain::healedLateralMenu)
                            .also { searchConfigs[org.example.project.ui.LATERAL_MENU_ID] = it }
                LaunchedEffect(menuSearchConfig.menuCustomizing) {
                    menuCustomizer.active = menuSearchConfig.menuCustomizing
                }
                if (!menuCollapsed) CompositionLocalProvider(
                    org.example.project.ui.LocalArrowSearches provides arrowSearches,
                    org.example.project.ui.LocalArrowOwner provides org.example.project.ui.LATERAL_MENU_ID,
                    org.example.project.ui.LocalArrowRoot provides org.example.project.ui.LATERAL_MENU_ID,
                ) {
                LateralMenu(
                    // Read inside the menu's scope: a new builder recomposes the menu alone.
                    search = { request, searchModifier -> menuSearch.value?.invoke(request, searchModifier) },
                    config = menuSearchConfig,
                    onConfigChange = { setSearchConfig(org.example.project.ui.LATERAL_MENU_ID, it, follow = false) },
                    page = page,
                    onPageSelected = {
                        if (it != page) {
                            // The windows of the page it leaves for come back as at a launch: no claim as they register.
                            windowFrames.claimOnOpen = false
                            page = it
                        }
                    },
                    scrollToEnd = menuButtonAdded,
                    onReset = { resetMenuButtons() },
                    items = { menuQuery ->
                        org.example.project.ui.customMenuRows(
                            query = menuQuery,
                            buttons = menuButtons.filter(::menuButtonShown),
                            // PRD §7: every window button of the menu opens a NEW window ([openNewWindow]).
                            onClick = { pressed ->
                                if (!pressed.folder) onMenuButtonClicked(pressed)
                                else {
                                    val inside = CustomMenuButtons.windowButtonsIn(menuButtons, pressed.id).filter(::menuButtonShown)
                                    // One at a time: a click names the windows that appeared since it was made, so two in
                                    // one frame would each take the other's for its own.
                                    engineScope.launch {
                                        for (button in inside) {
                                            onMenuButtonClicked(button)
                                            repeat(FOLDER_CLICK_FRAMES) { withFrameNanos { } }
                                        }
                                    }
                                }
                            },
                            editingId = editingMenuButton,
                            onStartRename = { editingMenuButton = it },
                            onRename = { id, title -> setMenuButtons(CustomMenuButtons.renamed(menuButtons, id, title)) },
                            onEditDone = { editingMenuButton = null },
                            onRemove = { setMenuButtons(CustomMenuButtons.removed(menuButtons, it)) },
                            // User rule 2026-10-18: in the menu of every page, or its page's own again.
                            onSetGlobal = { id, on ->
                                val (lists, newId) = CustomMenuButtons.withGlobal(menuListsNow(), page.searchPage, id, on)
                                if (newId != id) {
                                    menuButtonWindows.remove(id)?.let { menuButtonWindows[newId] = it }
                                    menuButtonOpenedLayouts.remove(id)?.let { menuButtonOpenedLayouts[newId] = it }
                                }
                                setMenuLists(lists)
                            },
                            onSetWholeState = { id, on -> setMenuButtons(CustomMenuButtons.withWholeState(menuButtons, id, on)) },
                            canUpdate = { menuButtonCanUpdate(it) },
                            onUpdate = { button ->
                                menuButtonWindowOf(button)?.let { frameId ->
                                    val config = lateralWindowOf(frameId)?.let { windowConfigOf(frameId) }
                                    setMenuButtons(keptWindowState(menuButtons, button.id, frameId, config))
                                }
                            },
                            onReset = { resetMenuButtons() },
                            controlContent = { control, title -> org.example.project.ui.MenuControlItem(control, title, menuControlHost) },
                            // One at a time, each before the same row: they land in the order they stood.
                            onMove = { ids, beforeId, parent ->
                                setMenuButtons(ids.fold(menuButtons) { list, id -> CustomMenuButtons.placed(list, id, beforeId, parent) })
                            },
                            onGroup = { ids, targetId ->
                                val used = menuListsNow().values.flatten().mapTo(HashSet()) { it.id }
                                // The first makes the folder (or joins it); the others join the folder it went into.
                                var list = menuButtons
                                var made: String? = null
                                var onto = targetId
                                for (id in ids) {
                                    val (next, folder) = CustomMenuButtons.grouped(list, id, onto, used + list.map { it.id })
                                    list = next
                                    if (folder != null) made = folder
                                    onto = list.firstOrNull { it.id == id }?.parent ?: onto
                                }
                                setMenuButtons(list)
                                // A new folder's title is in edit at once, as a new button's is.
                                if (made != null) editingMenuButton = made
                            },
                            onToggleFolder = { setMenuButtons(CustomMenuButtons.toggled(menuButtons, it)) },
                            actionContent = { button ->
                                menuActionContext.value?.let { (handlers, open) ->
                                    org.example.project.ui.MenuActionItem(
                                        state = schedulerState,
                                        actionName = button.action.orEmpty(),
                                        title = button.title,
                                        configText = button.config,
                                        // What the item's editor keeps of its own (a start, an end): the item's.
                                        onConfigChange = { text ->
                                            setMenuButtons(menuButtons.map { if (it.id == button.id) it.copy(config = text) else it })
                                        },
                                        handlers = handlers,
                                        onIntent = { vm.dispatch(it) },
                                        nowMillis = clock::nowMillis,
                                        onOpen = open,
                                    )
                                }
                            },
                        )
                    },
                )
                }

                // PRD §4: a pop-up opened from the default-sub-tree window reads the TEMPLATE and writes
                // back into it; one opened from the tree reads and writes the live state as it always did.
                // Projected once per state, and only if a window asks for it.
                val templateState = remember(schedulerState) { lazy { schedulerState.projectDefaultSubtree() } }
                fun popupStateOf(template: Boolean): SchedulerState =
                    if (template) templateState.value else schedulerState
                fun popupDispatchOf(template: Boolean): (SchedulerIntent) -> Unit =
                    if (template) {
                        { intent -> vm.dispatch(SchedulerIntent.InDefaultSubtree(intent)) }
                    } else {
                        { intent -> vm.dispatch(intent) }
                    }

                // The content area is clipped so the floating calendar window can overlap the tree
                // but never spill onto the lateral menu (PRD §7).
                // User rule 2026-11-04: the menu's controls are the Search window's actions too, drawn by the same code
                // ([org.example.project.ui.LocalMenuControlHost]) — so every window can draw them.
                CompositionLocalProvider(
                    org.example.project.ui.LocalMenuControlHost provides menuControlHost,
                    // User rule 2026-11-25: what the Default sub-tree window showed, the Default sub-tree setting's action now.
                    org.example.project.ui.LocalDefaultSubtreeContent provides {
                        var treeFocused by remember { mutableStateOf(false) }
                        // User 2026-12-01: a template row's percentage opens its table in a pop-up window stuck to it.
                        val templateWeights =
                            org.example.project.ui.rememberTemplateWeightsPopups(
                                popupStateOf(true),
                                popupDispatchOf(true),
                                nowMillis = clock::nowMillis,
                                windows = { searchWindowEntries() },
                                claudeLogs = { claudeLogs },
                                onPickOnCalendar = { read, write ->
                                    pickBoxBoundOnCalendarWithConfig(read, write) { windowFrames.present(it) }
                                },
                            )
                        CompositionLocalProvider(org.example.project.ui.LocalWeightsPopup provides templateWeights) {
                        org.example.project.ui.DefaultSubtreeTree(
                            state = schedulerState,
                            onIntent = { vm.dispatch(it) },
                            keyboardActive = treeFocused,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 480.dp)
                                .onFocusChanged { treeFocused = it.hasFocus },
                            // PRD §5/§13: the template's own per-object windows, as its window opened them.
                            onSetWeightWindow = { weightWindows.setFrom(template = true, it) },
                            onSetRelativeWindow = { relativeWindows.setFrom(template = true, it) },
                            onSetEditTask = { taskEditWindows.setFrom(template = true, it) },
                            onSetEditCategory = { categoryWindows.setFrom(template = true, it) },
                            onSetDeepCopyCell = { deepCopyWindows.setFrom(template = true, it) },
                        )
                        }
                    },
                    // User rule 2026-11-25: what the Online window showed, the Online app setting's action now.
                    org.example.project.ui.LocalOnlineContent provides {
                        org.example.project.scheduler.ui.OnlineContent(
                            state = syncStateValue,
                            account = accountValue,
                            offline = offlineValue,
                            onSetOffline = vm::setOffline,
                            onSignIn = { e, p, add -> vm.signIn(e, p, addDeviceData = add) },
                            deviceData = vm::deviceDataSummary,
                            onCreateAccount = { e, p -> vm.createAccount(e, p) },
                            onSignOut = { vm.signOut() },
                            onFetch = { vm.syncNow() },
                        )
                    },
                ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        // Keep the windows clear of the reduce bar along the bottom: a maximized window
                        // fills what is left, not what the bar is covering.
                        .padding(bottom = minimizedInset)
                        .clipToBounds()
                        // A press on the background drops the frame focus; a press in a window (the task tree's
                        // included) takes it back on the way in ([WindowFrameHost]). It moves no SCHEDULER focus:
                        // this Box is every window's ancestor, so claiming one here would record a move to the
                        // tree and back on every press in another window (PRD §7 — each is a WindowNav unit).
                        .raiseOnPress { windowFrames.blur() },
                ) {
                    // The Task Scheduler's per-object windows, drawn on its page alone (user rule 2026-10-18): the
                    // lateral-menu windows and the task tree decide for themselves ([windowPageOf]).
                    if (page == OmniPage.TaskScheduler) {

                    // PRD §5: the priority-weight window — about ONE sub-list; opening it on another opens a
                    // second. It opens on top like every window and, like every window, goes UNDER the next one
                    // the user presses in: it is in the same stacking order as all the rest.
                    ObjectWindowsHost(weightWindows) { w ->
                        val (listId, template) = w.subject
                        val close = w::close
                        val popupState = popupStateOf(template)
                        val popupDispatch = popupDispatchOf(template)
                        if (popupState.lists[listId] == null) {
                            close()
                        } else {
                            val frameId = w.frameId ?: return@ObjectWindowsHost
                            val opened =
                                popupState.tasks.values.firstOrNull { it.childListId == listId }?.id?.value
                                    ?.let { SearchDomain.elementSearchConfig(SearchDomain.Kind.Task, it) }
                                    ?: SearchDomain.Config()
                            ObjectWindowSearchConfiguration(
                                frameId,
                                popupState,
                                opened,
                                pickBoxBoundOnCalendar(frameId) { windowFrames.present(frameId) },
                            ) {
                                PriorityWeightWindow(
                                    state = popupState,
                                    listId = listId,
                                    // The template's shares are its own (defaultSubtreePriorities), so the chart
                                    // beside the table reads the tree the window was opened from.
                                    priorities =
                                        if (template) schedulerState.defaultSubtreePriorities()
                                        else SchedulerDomain.absoluteTaskPriorities(schedulerState),
                                    onIntent = popupDispatch,
                                    onDismiss = { close() },
                                    modifier = Modifier.align(Alignment.Center),
                                )
                            }
                        }
                    }

                    // PRD §5: the relative-priority window, the same sort of window. Opened from the
                    // percentage's right-click menu; also cleared when the cell goes away under it (an undo).
                    ObjectWindowsHost(relativeWindows) { w ->
                        val (cellId, template) = w.subject
                        val close = w::close
                        val popupState = popupStateOf(template)
                        val popupDispatch = popupDispatchOf(template)
                        if (popupState.cells[cellId]?.taskId == null) {
                            close()
                        } else {
                            val frameId = w.frameId ?: return@ObjectWindowsHost
                            val opened =
                                popupState.cells[cellId]?.taskId?.value
                                    ?.let { SearchDomain.elementSearchConfig(SearchDomain.Kind.Task, it) }
                                    ?: SearchDomain.Config()
                            // User 2026-12-01: a chain cell's percentage opens its sub-list's weights in a pop-up window.
                            val chainWeights =
                                if (template) {
                                    org.example.project.ui.rememberTemplateWeightsPopups(
                                        popupState,
                                        popupDispatch,
                                        nowMillis = clock::nowMillis,
                                        windows = { searchWindowEntries() },
                                        claudeLogs = { claudeLogs },
                                        onPickOnCalendar = { read, write ->
                                            pickBoxBoundOnCalendarWithConfig(read, write) { windowFrames.present(it) }
                                        },
                                    )
                                }
                                else org.example.project.ui.rememberAccountWeightsPopups(popupState)
                            ObjectWindowSearchConfiguration(
                                frameId,
                                popupState,
                                opened,
                                pickBoxBoundOnCalendar(frameId) { windowFrames.present(frameId) },
                            ) {
                            CompositionLocalProvider(org.example.project.ui.LocalWeightsPopup provides chainWeights) {
                            RelativePriorityWindow(
                                state = popupState,
                                cellId = cellId,
                                onIntent = popupDispatch,
                                onDismiss = { close() },
                                // PRD §5: its chain cells are task cells, so their percentage column does
                                // what the tree's does — a click opens that sub-list's weight window, a
                                // right-click opens this window on the chain cell. Both in the same tree as
                                // this one: the chain cell belongs to it.
                                onOpenWeightWindow = { if (template) weightWindows.open(TreeObject(it, true)) else openWeightSearch(it) },
                                onOpenRelativePriority = { if (template) relativeWindows.open(TreeObject(it, true)) else openRelativeSearch(it) },
                                modifier = Modifier.align(Alignment.Center),
                            )
                            }
                            }
                        }
                    }

                    // PRD §13: the "edit task" window — the tree cell's and (PRD §8) the calendar task
                    // panel's. Raised out of TaskSchedulerScreen so it is a window among the others: inside
                    // the tree it could never be drawn over a floating window stacked above the tree, whatever
                    // the stacking order said.
                    ObjectWindowsHost(taskEditWindows) { w ->
                        val (taskId, template) = w.subject
                        val close = w::close
                        val popupState = popupStateOf(template)
                        val popupDispatch = popupDispatchOf(template)
                        val task = popupState.tasks[taskId]
                        if (task == null) {
                            close()
                        } else {
                            val frameId = w.frameId ?: return@ObjectWindowsHost
                            val opened = SearchDomain.elementSearchConfig(SearchDomain.Kind.Task, taskId.value)
                            ObjectWindowSearchConfiguration(
                                frameId,
                                popupState,
                                opened,
                                pickBoxBoundOnCalendar(frameId) { windowFrames.present(frameId) },
                            ) {
                            TaskEditWindow(
                                task = task,
                                // PRD §13: the screen switch and the schedule unit only exist for a
                                // schedulable leaf task — a parent is a grouping and is never placed,
                                // so its window is text only.
                                isLeaf = SchedulerDomain.isLeafTask(popupState, taskId),
                                periodKinds = popupState.allPeriodKinds,
                                onAddPeriodKind = { popupDispatch(SchedulerIntent.AddPeriodKind(it)) },
                                onEditPeriodKind = { openElementSearch(SearchDomain.Kind.RestrictivePeriod, it) },
                                onSave = { resilience, entries ->
                                    // One intent per section, and only for what actually changed — so
                                    // Save on an untouched window adds nothing to the Undo/Redo history
                                    // (PRD §6). The resilience map goes one KIND at a time, because that
                                    // is the grain the intent (and the history unit) has. "no task
                                    // allowed" is not among them: the window offers no field for it
                                    // ([PeriodKinds.isResilienceEditable]), so there is nothing there
                                    // that could have moved.
                                    for (kind in popupState.allPeriodKinds.filter(PeriodKinds::isResilienceEditable)) {
                                        val next = PeriodKinds.resilienceFor(resilience, kind)
                                        if (next != task.resilienceFor(kind)) {
                                            popupDispatch(SchedulerIntent.SetTaskResilience(taskId, kind, next))
                                        }
                                    }
                                    if (entries != task.scheduleUnit) {
                                        popupDispatch(SchedulerIntent.SetScheduleUnit(taskId, entries))
                                    }
                                    close()
                                },
                                onDismiss = { close() },
                                // PRD §13 Paths: where the task sits in the LIVE tree, and where else it may go —
                                // not offered for a default sub-tree's task, whose places are the template's.
                                // Held on the tree fields, never re-walked on a tick (display-hot-path.md).
                                paths = if (template) null else remember(taskId, popupState.cells, popupState.lists, popupState.tasks) {
                                    TaskPathsDomain.occurrences(popupState, taskId)
                                },
                                pathCandidates = { query -> TaskPathsDomain.candidates(vm.state.value, taskId, query) },
                                pathTitleSuggestions = { draft -> SchedulerDomain.titleSuggestions(vm.state.value, draft) },
                                onAddPath = { parent -> vm.dispatch(SchedulerIntent.AddTaskPath(taskId, parent)) },
                                onRemovePath = { cellId -> vm.dispatch(SchedulerIntent.RemoveTaskPath(cellId)) },
                            )
                            }
                        }
                    }

                    // PRD §5: the CATEGORY edit window — one category, its rules and everything carrying
                    // it. The task cell's categories drop-down opens it from its ✎, exactly as the task
                    // edit window's resilience row opens the period's. The same sort of window.
                    ObjectWindowsHost(categoryWindows) { w ->
                        val (categoryId, template) = w.subject
                        val close = w::close
                        val popupState = popupStateOf(template)
                        val popupDispatch = popupDispatchOf(template)
                        if (popupState.categoryById(categoryId) == null) {
                            // Deleted under it (from here, from a peer's sync, or by an undo).
                            close()
                        } else {
                            val frameId = w.frameId ?: return@ObjectWindowsHost
                            val opened = SearchDomain.elementSearchConfig(SearchDomain.Kind.Category, categoryId.value)
                            ObjectWindowSearchConfiguration(
                                frameId,
                                popupState,
                                opened,
                                pickBoxBoundOnCalendar(frameId) { windowFrames.present(frameId) },
                            ) {
                            CategoryEditWindow(
                                state = popupState,
                                categoryId = categoryId,
                                onIntent = popupDispatch,
                                onDismiss = { close() },
                            )
                            }
                        }
                    }

                    // PRD §5: the app's answer to an edit it REFUSED because it would have broken a category
                    // rule. The same one notice the calendar uses, raised from the state rather than from a
                    // gesture handler — the refusal happens in the reducer, which is the only place that can
                    // tell that the edit could not be scaled back onto the rules.
                    schedulerState.categoryRuleError?.let { message ->
                        MessagePopup(
                            message = message,
                            onDismiss = { vm.dispatch(SchedulerIntent.DismissCategoryRuleError) },
                            // Its own id: the calendar's notice can stand at the same time, and two
                            // windows sharing one id would fight over the host's single row for it.
                            id = "CategoryRuleNotice",
                        )
                    }

                    // The app's one notice (PRD §8 "go to task tree" on a task no cell holds). A window like
                    // the ones above: it opens on top, and stays until its OK or its ✕.
                    appMessage?.let { message ->
                        MessagePopup(
                            message = message,
                            onDismiss = { appMessage = null },
                            id = "AppNotice",
                        )
                    }

                    // PRD §13: "deep copy" asks for its maximum depth here, then copies (DeepCopyWindow).
                    // Raised for the same reason as the edit window above.
                    ObjectWindowsHost(deepCopyWindows) { w ->
                        val (cellId, template) = w.subject
                        val close = w::close
                        val popupState = popupStateOf(template)
                        val popupDispatch = popupDispatchOf(template)
                        if (popupState.cells[cellId] == null) {
                            close()
                        } else {
                            val frameId = w.frameId ?: return@ObjectWindowsHost
                            val opened =
                                popupState.cells[cellId]?.taskId?.value
                                    ?.let { SearchDomain.elementSearchConfig(SearchDomain.Kind.Task, it) }
                                    ?: SearchDomain.Config()
                            ObjectWindowSearchConfiguration(
                                frameId,
                                popupState,
                                opened,
                                pickBoxBoundOnCalendar(frameId) { windowFrames.present(frameId) },
                            ) {
                            DeepCopyWindow(
                                state = popupState,
                                // The same block "copy" takes — a deep copy of a multi-selection is
                                // every selected cell down to the chosen depth, not just the one under
                                // the cursor.
                                cellIds = SchedulerDomain.contextMenuCopyTargets(
                                    popupState,
                                    // The selection of the section it is drawn in.
                                    schedulerState.selectionHolding(cellId, template),
                                    cellId,
                                ),
                                onCopy = { targets, maxDepth, unlimited, options ->
                                    // The depth and the three switches are the ACCOUNT's, not this
                                    // copy's: what the window is asked here is what every later copy
                                    // carries — the menu's "copy" and §4's Ctrl+C / Ctrl+X included
                                    // (the chord still takes the whole sub-tree).
                                    vm.dispatch(SchedulerIntent.SetDeepCopyMaxDepth(maxDepth))
                                    vm.dispatch(SchedulerIntent.SetDeepCopyUnlimited(unlimited))
                                    vm.dispatch(SchedulerIntent.SetCopyOptions(options))
                                    // Explicit options: the dispatches above have not reached this
                                    // composition's state.
                                    val text = SchedulerDomain.copyCellsText(
                                        popupState,
                                        targets,
                                        maxDepth,
                                        options,
                                    )
                                    if (text.isNotEmpty()) writeSystemClipboardText(text)
                                    close()
                                },
                                onDismiss = { close() },
                            )
                            }
                        }
                    }

                    }

                    // User rule 2026-11-12: **there is no calendar window** — the calendar is an element, and a Search window
                    // holding it draws it in its actions section, part by part ([org.example.project.ui.CalendarPart]), each
                    // window its own view of it ([calendarViews]; its day and its display are the window's configuration).
                    @Composable
                    fun CalendarElementPart(searchId: String, part: org.example.project.ui.CalendarPart) {
                        val config = searchConfigOf(searchId)
                        val fromRow = org.example.project.ui.LocalChangeFromRow.current
                        if (part == org.example.project.ui.CalendarPart.Grid && fromRow != null) DisposableEffect(searchId, fromRow) {
                            calendarRows[searchId] = fromRow
                            onDispose { if (calendarRows[searchId] === fromRow) calendarRows.remove(searchId) }
                        }
                        val view =
                            calendarViews.getOrPut(searchId) {
                                org.example.project.ui.CalendarElementView(today, spanLocked = SearchDomain.isNotificationsWindow(config))
                            }
                        val selectedDate = config.calendarDay?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: view.openedOn
                        val displayMode =
                            if (config.calendarDayMode ?: schedulerState.calendarDayMode) org.example.project.ui.CalendarDisplayMode.Day
                            else org.example.project.ui.CalendarDisplayMode.Week
                        val calendarConfig = CalendarNotifications.WindowConfig.decode(config.calendarView)
                        fun setCalendarView(next: CalendarNotifications.WindowConfig) =
                            setSearchConfig(searchId, searchConfigOf(searchId).copy(calendarView = next.encode()))
                        // The notifications THIS window's calendar shows as chips, and its drop-down of them.
                        val notificationsView =
                            remember(schedulerState.notificationLog, calendarConfig, tz, searchId) {
                                val log = schedulerState.notificationLog
                                org.example.project.ui.CalendarNotificationsView(
                                    options = CalendarNotifications.options(log, calendarConfig.notifications),
                                    selected = calendarConfig.notifications.toSet(),
                                    onChange = { setCalendarView(calendarConfig.copy(notifications = it.toList())) },
                                    // User rule 2026-10-15: the actions recorded on the computer, this window's own switch.
                                    showsActions = calendarConfig.showsActions,
                                    onShowsActionsChange = { setCalendarView(calendarConfig.copy(showsActions = it)) },
                                    chipsByDay = CalendarNotifications.byDay(CalendarNotifications.chips(log, calendarConfig.notifications), tz),
                                    labelOf = { CalendarNotifications.label(it, tz) },
                                )
                            }
                        // User rule 2026-11-12: the calendar can be held on the notifications among the window's results, first to
                        // last, the now-line included — on by default, and followed as they change, in the "unfocused notif"
                        // window; in between the view is the user's.
                        val notificationsWindow = SearchDomain.isNotificationsWindow(config)
                        val resultNotifications =
                            org.example.project.ui.LocalSearchResults.current
                                .filter { it is SearchDomain.ItemResult && it.kind == SearchDomain.Kind.Notification }
                                .map { (it as SearchDomain.ItemResult).id }
                        val openingSpan = remember(searchId, resultNotifications, schedulerState.notificationLog.size) {
                            CalendarNotifications.openingSpan(
                                CalendarNotifications.chips(schedulerState.notificationLog, resultNotifications),
                                clock.nowMillis(),
                            )
                        }
                        // PRD §8 "locked on task": the window a task cell's "go to calendar" brought.
                        val holdsLock = calendarLockWindow == searchId
                        val shownActions = remember(engine, inputActivity, ownAssociated) { org.example.project.ui.ShownActions(engine.userActions, inputActivity, ownAssociated) }
                        CompositionLocalProvider(
                            org.example.project.ui.LocalCalendarNotifications provides notificationsView,
                            org.example.project.ui.LocalAccountActions provides shownActions,
                            org.example.project.ui.LocalRemovePastTasks provides { vm.dispatch(SchedulerIntent.RemovePastTasks(clock.nowMillis())) },
                        ) {
                            when (part) {
                                org.example.project.ui.CalendarPart.Grid -> {
                                    DisposableEffect(searchId) {
                                        onDispose {
                                            calendarSpans.remove(searchId)
                                            calendarResolutions.remove(searchId)
                                        }
                                    }
                                    // User rule 2026-11-19: why the calendar is left to nobody while a formula is incoherent.
                                    org.example.project.ui.CalendarGridWithProblems(schedulerState) {
                                    SideEffect {
                                        calendarElementDrag.record = { puts, widths, unit ->
                                        // `calendar_requirements.md` § Drag in the calendar: one drag, one history unit. What it
                                        // did is taken back first, so its moves are asked of the calendar it began on.
                                        fun moved(intent: SchedulerIntent) = dispatchFromCalendar(searchId, intent)
                                        if (unit != null) moved(SchedulerIntent.RecordDrag(emptyList(), unit))
                                        val from = vm.state.value
                                        val moves = puts.mapNotNull { put ->
                                            (calendarMoveOf(
                                                from, put.block, put.range.startEpochMillis, put.range.endEpochMillis, put.allowOverlap, nowMillis, tz,
                                                swept = calendarElementDrag.sweptOf(put.block),
                                            ) as? CalendarMove.Dispatch)?.intent
                                        } + listOfNotNull(
                                            widths?.takeIf { it.values.isNotEmpty() }?.let {
                                                if (it.stated) SchedulerIntent.SetPanelPresence(it.values) else SchedulerIntent.SetPanelWeights(it.values)
                                            },
                                        )
                                        if (moves.isEmpty()) unit
                                        else {
                                            val before = SchedulerReducer.userUnits(from).keys
                                            moved(SchedulerIntent.RecordDrag(moves, unit))
                                            unit ?: SchedulerReducer.userUnits(vm.state.value).keys.firstOrNull { it !in before }
                                        }
                                    }
                                    }
                                    org.example.project.ui.CalendarElementGrid(
                                        view = view,
                                        selectedDate = selectedDate,
                                        today = today,
                                        nowMillis = nowMillis,
                                        // The now-line's own instant, read afresh on every frame it is placed on.
                                        nowExactMillis = { clock.nowMillis() },
                                        records = calendarRecords,
                                        pieces = calendarChain.pieces,
                                        realMillisFor = ::calendarRealMillisFor,
                                        taskColors = taskPanelColors,
                                        taskSheetColors = taskSheetColors,
                                        calculating = farWeekCalculating,
                                        // A press in it is a press in its window, which its frame already focuses.
                                        onFocus = {},
                                    onAddAt = { atMillis -> openCalendarSearch(atMillis, add = true) },
                                    // PRD §8 "edit…" with two or more elements at the cursor: the SAME window,
                                    // seeded with them and confined to them. Seeding is where `App` adds what only
                                    // it holds — a panel's task resilience, an alarm's weekdays and ring length —
                                    // so [calendarElementDrafts] stays a pure reading of what is drawn.
                                    // User rule 2026-10-01: "edit…" (and "edit [element]") is the Search window of what is on
                                    // the timeline at that instant — the same one window "add…" uses, its filter switched over.
                                    onEditElementsAt = { atMillis, _ -> openCalendarSearch(atMillis, add = false) },
                                    // PRD §8 (uniform blocks): committing a drag/resize updates the panel
                                    // (auto blocks become user-authored), or pins a record into a panel. The gesture
                                    // itself sets the EXISTENCE pin ([SchedulerDomain.pinsAfterHandPlacement]): the
                                    // user has just said "this occurrence, here", and a panel the fill may still wipe
                                    // cannot say that — without it the next re-plan quietly undid the drag.
                                    onCommitBounds = { block, newStart, newEnd, allowOverlap ->
                                        // What the release does is said ONCE ([calendarMoveOf]) — the held preview runs the
                                        // same moves on a copy of the state.
                                        when (
                                            val move =
                                                calendarMoveOf(
                                                    schedulerState, block, newStart, newEnd, allowOverlap, nowMillis, tz,
                                                    swept = calendarElementDrag.sweptOf(block),
                                                )
                                        ) {
                                            is CalendarMove.Dispatch -> dispatchFromCalendar(searchId, move.intent)
                                            null -> Unit
                                        }
                                    },
                                    // PRD §8 "edit…": the chooser's pick, routed to the editor that already OWNS the
                                    // thing the row names — and that is the whole of the routing, for EVERY edit the
                                    // calendar offers. A "task" row's editor is the §13 window, the very window the
                                    // tree cell's own "edit task" opens (that row is what that entry became, so the
                                    // calendar has no second way to the task editor); a sleep band's editable object
                                    // is the §17 schedule under the row "sleep schedule" — the band itself is now an
                                    // ordinary period of kind `sleep`, so it has a period row too; an alarm's and a timer's is the §18 window; a restrictive
                                    // period's is the one period editor, WHATEVER ITS KIND (read off the row, not
                                    // guessed from which paint the block wears) — `sleep` included, since a sleep
                                    // window is a period of that kind now, and "sleep schedule" is the separate row
                                    // that reaches the RULE behind it; a reminder's is the §14 editor; a
                                    // task panel's is the calendar edit window.
                                    //
                                    // The period row carries EVERY record behind it, which is the user's "no screen"
                                    // rule: a stretch spelt as a computer period overlapping a phone period is one
                                    // statement, so one edit moves both. And a row whose record is DERIVED (a past
                                    // Inactivity stretch, the §17 wind-down hour) carries no panel id — editing it is
                                    // what MATERIALIZES it, in the period editor's Save, which is the one place that
                                    // happens.
                                    onEditChoice = { choice ->
                                        val head = choice.records.firstOrNull()
                                        when {
                                            choice.label == EDIT_LABEL_TASK ->
                                                head?.taskId?.let { taskId -> openElementSearch(SearchDomain.Kind.Task, taskId.value) }
                                            choice.label == EDIT_LABEL_SLEEP_SCHEDULE -> sleepWindowOpen = true
                                            choice.label == EDIT_LABEL_ALARM ||
                                                choice.label == EDIT_LABEL_TIMER -> alarmWindowOpen = true
                                            // User rule 2026-11-25: no editor window — the element's Search window, the
                                            // block checked in its "Checked blocks" group, pinned ([openBlocksSearch]).
                                            choice.label == EDIT_LABEL_REMINDER && head != null ->
                                                openBlocksSearch(
                                                    SearchDomain.Kind.Reminder.name + "/" + SchedulerDomain.reminderIdOfChorePanel(head.entryId.orEmpty()).orEmpty(),
                                                    listOfNotNull(head.entryId),
                                                )
                                            choice.periodKind.isNotBlank() && head != null -> {
                                                val stated = choice.records.flatMap { it.entryIds.ifEmpty { listOfNotNull(it.entryId) } }
                                                val periodKey = SearchDomain.Kind.RestrictivePeriod.name + "/" + choice.periodKind
                                                if (stated.isNotEmpty()) {
                                                    openBlocksSearch(periodKey, stated)
                                                } else {
                                                    // A band the app derives (a past stretch of inactivity) is no block yet: stating it
                                                    // is adding a period there, the period's "Add to the calendar" at its start.
                                                    openPinnedSearch(
                                                        SearchDomain.calendarAddConfig(head.fullStartMillis).copy(
                                                            kinds = setOf(SearchDomain.Kind.RestrictivePeriod),
                                                            added = listOf(periodKey),
                                                            pinnedActionRow = SearchDomain.actionRowId(
                                                                SearchDomain.resolve(vm.state.value, listOf(periodKey), { emptyMap() }),
                                                                SearchDomain.AddedAction.PlaceOnCalendar,
                                                            ),
                                                        ),
                                                    )
                                                }
                                            }
                                            head != null -> {
                                                val task = head.taskId
                                                if (task != null) {
                                                    openBlocksSearch(SearchDomain.Kind.Task.name + "/" + task.value, head.entryIds.ifEmpty { listOfNotNull(head.entryId) })
                                                }
                                            }
                                        }
                                    },
                                    // PRD §8 "go to task tree" — the app's one handler, shared with the "All
                                    // tasks" window's rows (declared beside [appMessage]).
                                    onGoToTaskTree = goToTaskTree,
                                    // PRD §14 Reminders: clicking a reminder tag toggles its checked (done) state.
                                    onToggleReminder = { block ->
                                        block.entryId?.let { id ->
                                            vm.dispatch(
                                                SchedulerIntent.SetReminderChecked(
                                                    id, !block.checked, nowMillis,
                                                    // The same funnel the calendar drew the tag through, over the
                                                    // days it shows, so a tag the store does not hold yet is stored.
                                                    tag = SchedulerDomain.regenerateChorePanels(
                                                        schedulerState.panels, schedulerState.chores,
                                                        today.atStartOfDayIn(tz).toEpochMilliseconds(),
                                                        ((visibleSpanEndMillis - today.atStartOfDayIn(tz).toEpochMilliseconds()) /
                                                            (24L * 60 * 60 * 1000)).toInt().coerceAtLeast(0),
                                                        nowMillis,
                                                    ).firstOrNull { it.id == id },
                                                ),
                                            )
                                        }
                                    },
                                    // PRD §8 Overlap Mode: commit re-divided panel widths from a dragged edge.
                                    onAdjustWeights = { drag ->
                                        if (drag.values.isNotEmpty()) {
                                            vm.dispatch(if (drag.stated) SchedulerIntent.SetPanelPresence(drag.values) else SchedulerIntent.SetPanelWeights(drag.values))
                                        }
                                    },
                                        overlapArmed = schedulerState.overlapArmed,
                                        onToggleOverlap = { vm.dispatch(SchedulerIntent.ToggleCalendarOverlap) },
                                        displayMode = displayMode,
                                        lockTaskMillis = if (holdsLock) calendarLockTarget.first else null,
                                        lockOnTask = holdsLock && calendarLockOnTask,
                                        onLockOnTaskChange = { if (holdsLock) calendarLockOnTask = it },
                                        lockOnTaskNonce = if (holdsLock) calendarLockNonce else 0,
                                        openingSpan = openingSpan,
                                        followsNotifications = notificationsWindow,
                                        // PRD §8/§9: the days on screen, which the horizon and every projection cover.
                                        onVisibleDaysChanged = { firstDay, dayCount ->
                                            if (calendarSpans[searchId] != (firstDay to dayCount)) calendarSpans[searchId] = firstDay to dayCount
                                        },
                                        // ADR 0009: the finest of the open calendars' resolutions bounds the resampling.
                                        onNowLineResolutionChanged = {
                                            calendarResolutions[searchId] = it
                                            nowLineMillisPerPixel = calendarResolutions.values.min()
                                        },
                                    )
                                    }
                                }
                                // The day picked is the window's configuration: one History Unit, its Ctrl+Z.
                                org.example.project.ui.CalendarPart.Day ->
                                    org.example.project.ui.CalendarElementDay(view, selectedDate, today) { day ->
                                        setSearchConfig(searchId, searchConfigOf(searchId).copy(calendarDay = day.toString()))
                                    }
                                org.example.project.ui.CalendarPart.Display ->
                                    org.example.project.ui.CalendarElementDisplay(displayMode) { mode ->
                                        setSearchConfig(
                                            searchId,
                                            searchConfigOf(searchId).copy(calendarDayMode = mode == org.example.project.ui.CalendarDisplayMode.Day),
                                        )
                                    }
                                org.example.project.ui.CalendarPart.Locks ->
                                    org.example.project.ui.CalendarElementLocks(
                                        view = view,
                                        lockedTaskTitle =
                                            if (holdsLock) calendarLockTask?.let { schedulerState.tasks[it]?.title?.ifBlank { null } } else null,
                                        lockOnTask = holdsLock && calendarLockOnTask,
                                        lockTaskPending = holdsLock && calendarLockTarget.second,
                                        onLockOnTaskChange = { if (holdsLock) calendarLockOnTask = it },
                                    )
                            }
                        }
                    }

                    run {
                        // The calendar's own editors: where a calendar is drawn — its page, or every page while one is
                        // global (user rule 2026-10-18).
                        if (page == OmniPage.TaskScheduler || globalWindows.any { it in calendarWindowIds() }) {



                        }

                    }

                    if (page == OmniPage.TaskScheduler) {

                    }



                    // PRD §18 Alarms and timers: floating window listing the account's alarms (time, sound
                    // length, vibration) and, in its second section, its timers. Both lists are authoritative
                    // synced state, so saving one here arms every phone — and starting a timer starts it for
                    // the account, not for this device.
                    // The Alarms window and the per-object window of ONE alarm or timer (PRD §7 Search) are the
                    // same component over the same callbacks, so they are wired once, here.
                    @Composable
                    fun AccountAlarmWindow(
                        subject: AlarmWindowSubject?,
                        onDismiss: () -> Unit,
                        modifier: Modifier,
                        onShownChange: (AlarmWindowSubject) -> Unit = {},
                        // PRD §18: the window of the default configuration of a new alarm or timer ([subject]
                        // names its one row): it edits the account's defaults, not its alarms.
                        defaults: Boolean = false,
                        // The Search window's actions: the rows of exactly these elements, embedded (AlarmWindow).
                        embeddedSubjects: Set<AlarmWindowSubject>? = null,
                        embeddedRunOnly: Boolean = false,
                        embeddedCompact: Boolean = false,
                        embeddedPart: org.example.project.ui.RunPart? = null,
                        initialOffset: Offset = Offset.Zero,
                        initialSize: Size = Size.Zero,
                        onGeometryChange: (Offset, Size) -> Unit = { _, _ -> },
                        onRaise: () -> Unit = {},
                    ) {
                        AlarmWindow(
                            alarms =
                                if (defaults) listOf(schedulerState.newAlarmDefaults.copy(id = DEFAULT_CONFIGURATION_ROW_ID))
                                else schedulerState.alarms,
                            onChange = { entries, editKey ->
                                if (defaults) {
                                    entries.firstOrNull()?.let { vm.dispatch(SchedulerIntent.SetNewAlarmDefaults(it)) }
                                } else {
                                    vm.dispatch(SchedulerIntent.SetAlarms(entries, editKey))
                                }
                            },
                            timers =
                                if (defaults) listOf(schedulerState.newTimerDefaults.copy(id = DEFAULT_CONFIGURATION_ROW_ID))
                                else schedulerState.timers,
                            onTimersChange = { entries, editKey ->
                                if (defaults) {
                                    entries.firstOrNull()?.let { vm.dispatch(SchedulerIntent.SetNewTimerDefaults(it)) }
                                } else {
                                    vm.dispatch(SchedulerIntent.SetTimers(entries, editKey))
                                }
                            },
                            // The run-state writes are dispatched with the clock's instant, not the display
                            // now-line: a countdown started at 17:00:00.4 must end 5 minutes after that, not
                            // after the quantized tick the calendar is drawn against — and the same holds for
                            // a minute typed into a running timer's countdown, or a -10s press.
                            onStartTimer = { vm.dispatch(SchedulerIntent.StartTimer(it, clock.nowMillis())) },
                            onPauseTimer = { vm.dispatch(SchedulerIntent.PauseTimer(it, clock.nowMillis())) },
                            onResetTimer = { vm.dispatch(SchedulerIntent.ResetTimer(it)) },
                            onSetTimerCountdownField = { id, field, value, held ->
                                vm.dispatch(
                                    SchedulerIntent.SetTimerCountdownField(id, field, value, clock.nowMillis(), held),
                                )
                            },
                            onNudgeTimerRemaining = { id, delta ->
                                vm.dispatch(SchedulerIntent.NudgeTimerRemaining(id, delta, clock.nowMillis()))
                            },
                            // PRD §18 Chronos: none in a default configuration's window — a chrono has none.
                            chronos = if (defaults) emptyList() else schedulerState.chronos,
                            onChronosChange = { entries, editKey ->
                                if (!defaults) vm.dispatch(SchedulerIntent.SetChronos(entries, editKey))
                            },
                            onStartChrono = { vm.dispatch(SchedulerIntent.StartChrono(it, clock.nowMillis())) },
                            onPauseChrono = { vm.dispatch(SchedulerIntent.PauseChrono(it, clock.nowMillis())) },
                            onResetChrono = { vm.dispatch(SchedulerIntent.ResetChrono(it)) },
                            // Read straight off the clock (simulated under §16), and polled by the window
                            // itself while a timer runs — the engine's now-line only advances once per
                            // production tick, which is far too coarse for a countdown.
                            nowMillis = { clock.nowMillis() },
                            // PRD §5: the window's own lists are undoable, so the chord has to work from
                            // inside it — the tree's and the calendar's handlers never see a keystroke aimed
                            // at a floating window.
                            onUndo = { vm.dispatch(SchedulerIntent.Undo) },
                            onRedo = { vm.dispatch(SchedulerIntent.Redo) },
                            // Pre-fill a newly added alarm's Time field with the current clock time.
                            newRowTimeOfDayMinutes = {
                                val t = Instant.fromEpochMilliseconds(clock.nowMillis()).toLocalDateTime(tz)
                                t.hour * 60 + t.minute
                            },
                            onDismiss = onDismiss,
                            initialOffset = initialOffset,
                            initialSize = initialSize,
                            onGeometryChange = onGeometryChange,
                            onRaise = onRaise,
                            modifier = modifier,
                            subject = subject,
                            onShownChange = onShownChange,
                            newAlarm = schedulerState.newAlarmDefaults,
                            // User rule 2026-10-18: by the default configuration's rules, as every new alarm is made.
                            newAlarmEntry = { id ->
                                NewElementDefaults.newAlarm(schedulerState.newAlarmDefaults, schedulerState.newAlarmTimes, id, clock.nowMillis(), tz, null)
                            },
                            newTimer = schedulerState.newTimerDefaults,
                            onOpenDefaults = { isAlarm ->
                                openDefaultsSearch(if (isAlarm) ObjectWindowKey.Kind.AlarmDefaults else ObjectWindowKey.Kind.TimerDefaults)
                            },
                            defaults = defaults,
                            embeddedSubjects = embeddedSubjects,
                            embeddedRunOnly = embeddedRunOnly,
                            embeddedCompact = embeddedCompact,
                            embeddedPart = embeddedPart,
                        )
                    }






                    // PRD §7 Search: a task, a task category, a restrictive-period kind, an alarm, a timer or a
                    // reminder, found by name. It reads the LIVE state, and every gesture on a row goes through
                    // the handler the rest of the app already uses for it — the §13 windows hoisted above, the
                    // one "go to task tree", the lateral-menu windows that own an alarm or a reminder.
                    // How a Search row is opened — ONE mapping, for the result list and for the added elements'
                    // "Open each" in both windows that offer it.
                    val searchRowOpeners =
                        SearchRowOpeners(
                            // An element's row opens the Search window holding it alone (user rule 2026-10-01).
                            onOpenTaskEdit = { openElementSearch(SearchDomain.Kind.Task, it.value) },
                            onOpenCategory = { openElementSearch(SearchDomain.Kind.Category, it.value) },
                            onOpenPeriodKind = { openElementSearch(SearchDomain.Kind.RestrictivePeriod, it) },
                            onEditAlarmOrTimer = { subject ->
                                val kind = when (subject.kind) {
                                    AlarmWindowSubject.Kind.Alarm -> SearchDomain.Kind.Alarm
                                    AlarmWindowSubject.Kind.Timer -> SearchDomain.Kind.Timer
                                    AlarmWindowSubject.Kind.Chrono -> SearchDomain.Kind.Chrono
                                }
                                openElementSearch(kind, subject.id)
                            },
                            onEditReminder = { openElementSearch(SearchDomain.Kind.Reminder, it) },
                            onOpenAppSetting = { openElementSearch(SearchDomain.Kind.AppSetting, it) },
                            onOpenCalendar = { openNewWindow(FloatingWindow.Calendar) },
                            onOpenCalendarAt = { openLinkedSearch(SearchDomain.calendarAtConfig(it)) },
                            // A history unit's own window is the Search window holding it alone, whose "Information"
                            // action shows all of it (user rule 2026-10-03) — not the History window any more.
                            onOpenHistoryUnit = { openElementSearch(SearchDomain.Kind.HistoryUnit, it) },
                            onOpenQuota = { openElementSearch(SearchDomain.Kind.Quota, it) },
                            // The windows that own a task tree, a task relation or a shortcut — opened if closed and
                            // brought to the front either way, never closed by this.
                            onOpenTaskRelations = {
                                taskRelationsWindowOpen = true
                                focusWindow(FloatingWindow.TaskRelations)
                            },
                            onOpenShortcuts = {
                                shortcutsWindowOpen = true
                                focusWindow(FloatingWindow.Shortcuts)
                            },
                            onOpenWindow = ::showWindow,
                            onCreate = { createElement(it) },
                            onApplyWorkplaceSetup = { applyWorkplaceSetup(it) },
                            onOpenChildSearch = { parent ->
                                val from = searchSource()?.let(::searchConfigOf)?.page.orEmpty()
                                openLinkedSearch(org.example.project.scheduler.domain.ElementTree.childSearchConfig(parent, from))
                            },
                            // User rule 2026-11-19: the window a row's field is the bar of, while it is open.
                            linkedWindow = { id ->
                                val config = searchConfigs[id]
                                if (config == null || id !in openSearchFrames()) null
                                else org.example.project.ui.LinkedSearchWindow(id, config, searchOpenedConfigs[id] ?: config) { setSearchConfig(id, it) }
                            },
                        )
                    // What the actions on the added elements open or draw — the cell menu's handlers, and the Alarms
                    // window's and the reminder editor's components embedded over the same callbacks.
                    val addedActionHandlers =
                        AddedActionHandlers(
                            workplaceRuns = workplaceRuns,
                            claudeLogs = { claudeLogs },
                            // User rule 2026-11-13: every Search window open or saved, by id: the frames, the menu
                            // buttons' (saved: shown, not written from there) and the ▾ windows with an id.
                            searchWindows = {
                                // User request 2026-11-29: whether each window's added elements are drawn ([SearchDomain.AddedWindowTrait]),
                                // read off what it shows of itself, [opened] where it never changed it.
                                fun addedShown(id: String, opened: org.example.project.ui.SearchSplits) =
                                    (searchSplits[id] ?: opened).let { !it.addedRemoved && !it.addedHidden }
                                // A frame open has its tab in the window bar; nothing else has one.
                                val open = openSearchFrames().map { id ->
                                    val held = searchConfigOf(id)
                                    SearchDomain.SearchWindowState(
                                        id, SearchDomain.windowTitle(held), held, open = true, set = { setSearchConfig(id, it) },
                                        tab = true, addedShown = addedShown(id, org.example.project.ui.SearchSplits()),
                                    )
                                }
                                val saved = CustomMenuButtons.PAGES.flatMap(::menuButtonsOfPage).distinctBy { it.id }
                                    .filter { it.control == null && it.action == null && lateralWindowOf(it.windowId) == FloatingWindow.Search }
                                    .mapNotNull { button ->
                                        SearchDomain.Config.decode(button.config)
                                            ?.let { SearchDomain.SearchWindowState("button:" + button.id, button.title, it, open = false) }
                                    }
                                // The ▾ windows a saved window keeps with it: shown, as that window is.
                                val savedArrows = saved.flatMap { window ->
                                    window.config.inside.keys.sorted().mapNotNull { relative ->
                                        SearchDomain.Config.decode(window.config.inside[relative])
                                            ?.let { SearchDomain.SearchWindowState(window.id + relative, SearchDomain.windowTitle(it), it, open = false) }
                                    }
                                }
                                // The left-side menu is one of them.
                                val menuId = org.example.project.ui.LATERAL_MENU_ID
                                val menu = listOfNotNull(
                                    searchConfigs[menuId]?.let { held ->
                                        SearchDomain.SearchWindowState(
                                            menuId, "left-side menu", held, open = !menuCollapsed, set = { setSearchConfig(menuId, it, follow = false) },
                                            addedShown = addedShown(menuId, org.example.project.ui.EMBEDDED_SEARCH_SPLITS),
                                        )
                                    },
                                )
                                val arrows = (openSearchFrames() + menuId).flatMap { root ->
                                    arrowSearches.listed(root).map { relative ->
                                        val held = arrowSearches.of(root, relative)
                                        SearchDomain.SearchWindowState(
                                            root + relative, SearchDomain.windowTitle(held), held, open = (root + relative) in arrowSearches.open,
                                            set = { arrowSearches.set(root, relative, it) },
                                            addedShown = addedShown(root + relative, org.example.project.ui.CellEditPopupHost.PICKER_SPLITS),
                                        )
                                    }
                                }
                                // The windows drawn inside another (a field's list, a drop-down's, the actions section).
                                val inside = arrowSearches.embedded.keys.sorted().mapNotNull { arrowSearches.embedded[it] }
                                open + menu + inside + arrows + saved + savedArrows
                            },
                            onSetClaudeLogsDirectory = { setClaudeLogsDirectory(it) },
                            onRefreshClaudeLogs = { refreshClaudeLogs() },
                            claudeSoundsVolume = { claudeSoundsVolume },
                            onSetClaudeSoundsVolume = { setClaudeSoundsVolume(it) },
                            windowShortcuts = { windowShortcuts },
                            shortcutWindows = ::shortcutWindowTitles,
                            onWindowShortcutChange = { saveWindowShortcuts(org.example.project.ui.WindowShortcuts.with(windowShortcuts, it)) },
                            onDeleteWindowShortcuts = { ids -> saveWindowShortcuts(windowShortcuts.filterNot { it.id in ids }) },
                            // User rule 2026-10-13: a calendar window whose chips are these notifications — the one
                            // already showing exactly them is brought back, else a new one opens.
                            onOpenNotificationsCalendar = { ids ->
                                openNewWindow(FloatingWindow.Calendar, CalendarNotifications.WindowConfig(ids).encode())
                            },
                            onStartNow = { vm.dispatch(SchedulerIntent.ForceTaskStart(it)) },
                            onEdit = { openElementSearch(SearchDomain.Kind.Task, it.value) },
                            onGoToTaskTree = { taskId ->
                                goToTaskTreeAt(taskId, schedulerState.tasks[taskId]?.title.orEmpty(), null)
                            },
                            onDeepCopyCell = { openDeepCopySearch(it) },
                            // User rule 2026-11-11: the default sub-tree's window, from a task element's actions.
                            // User rule 2026-11-25: the Search window of the Default sub-tree setting, its tree pinned.
                            onOpenDefaultSubtree = { openWindowOnItsPage(FloatingWindow.DefaultSubtree) },
                            onOpenWeightWindow = { openWeightSearch(it) },
                            onOpenRelativePriority = { openRelativeSearch(it) },
                            onOpenResilienceSearch = { kind -> openLinkedSearch(SearchDomain.resilienceSearchConfig(kind)) },
                            onOpenKindSearch = { kind -> openLinkedSearch(SearchDomain.kindSearchConfig(kind)) },
                            schedulerRuns = { schedulerRuns },
                            onDragOnCalendar = { openNewWindow(FloatingWindow.Calendar) },
                            onSetNotificationsEnabled = { engine.setNotificationsEnabled(it) },
                            onOpenBlocksSearch = { owners -> openLinkedSearch(SearchDomain.blocksSearchConfig(owners)) },
                            onOpenSearch = { config -> openLinkedSearch(config) },
                            timerRun = { subjects, compact ->
                                AccountAlarmWindow(
                                    subject = null,
                                    onDismiss = {},
                                    modifier = Modifier,
                                    embeddedSubjects = subjects,
                                    embeddedRunOnly = true,
                                    embeddedCompact = compact,
                                )
                            },
                            timerRunPart = { subjects, part ->
                                AccountAlarmWindow(
                                    subject = null,
                                    onDismiss = {},
                                    modifier = Modifier,
                                    embeddedSubjects = subjects,
                                    embeddedRunOnly = true,
                                    embeddedPart = part,
                                )
                            },
                            onCreate = { createElement(it) },
                            onCreateFrom = { kind, from -> createElement(kind, from) },
                            onPlaceOnCalendar = { drafts ->
                                saveCalendarElementIntents(drafts, vm.state.value, tz).forEach(vm::dispatch)
                            },
                            onDuplicate = { intents, kind ->
                                val before = vm.state.value
                                intents.forEach(vm::dispatch)
                                SearchDomain.newElementKeys(before, vm.state.value, kind)
                            },
                            reminderEditor = { subjects ->
                                val todayStartMillis = today.atStartOfDayIn(tz).toEpochMilliseconds()
                                ChoresManagerWindow(
                                    chores = schedulerState.chores,
                                    onChange = { vm.dispatch(SchedulerIntent.SetChores(it, todayStartMillis, nowMillis)) },
                                    onDismiss = {},
                                    subject = "",
                                    embeddedSubjects = subjects,
                                    newReminder = schedulerState.newReminderDefaults,
                                    onOpenDefaults = { openDefaultsSearch(ObjectWindowKey.Kind.ReminderDefaults) },
                                    reminderMenuEntries = { SchedulerDomain.reminderMenuEntries(schedulerState, it) },
                                    titleSuggestions = { SchedulerDomain.reminderTitleSuggestions(schedulerState, it) },
                                    knownReminderIds = {
                                        SchedulerDomain.allReminderEntries(schedulerState).mapTo(mutableSetOf()) { it.id }
                                    },
                                    referencedReminderIds = { SchedulerDomain.referencedReminderIds(schedulerState) },
                                    reminderIdForTitle = { SchedulerDomain.reminderIdForTitle(schedulerState, it) },
                                    titleForReminderId = { SchedulerDomain.reminderTitleForId(schedulerState, it) },
                                )
                            },
                        )
                    androidx.compose.runtime.SideEffect {
                        menuActionContext.value = addedActionHandlers to { row -> searchRowOpeners.open(schedulerState, row) }
                        // User rule 2026-11-16, "Recent › Elsewhere": the ▾ trees read what the other Search windows changed.
                        arrowSearches.searchWindows = addedActionHandlers.searchWindows
                    }
                    // User rule 2026-11-12: a Search window inside the actions section of the Search window [ownerId] (the
                    // "List of parents"): its search section alone, over the account; what it opens and commits is that window's.
                    // [ownerId] null: drawn in no Search window of the app (a task cell's Edit Mode), so nothing is linked to one.
                    fun embeddedSearchOf(ownerId: String?): @Composable (org.example.project.ui.EmbeddedSearchRequest, Modifier) -> Unit =
                        { request, embeddedModifier ->
                            SearchWindow(
                                state = schedulerState,
                                openers = if (ownerId == null) searchRowOpeners else searchRowOpeners.askedThrough(askedFrom(ownerId)),
                                onStartTaskNow = { vm.dispatch(SchedulerIntent.ForceTaskStart(it)) },
                                onGoToTaskTree = { taskId, at -> goToTaskTreeAt(taskId, schedulerState.tasks[taskId]?.title.orEmpty(), at) },
                                onDeepCopyCell = { openDeepCopySearch(it) },
                                actionHandlers = if (ownerId == null) addedActionHandlers else addedActionHandlers.askedThrough(askedFrom(ownerId)),
                                calendarLayerKindsAt = calendarLayers::kindsAt,
                                onIntent = {
                                    if (ownerId == null) vm.dispatch(it)
                                    else vm.dispatch(SchedulerIntent.MadeIn(HistoryWindow.Search, ownerId.removePrefix(FloatingWindow.Search.name), it))
                                },
                                onSetWeightWindow = { id -> id?.let { openWeightSearch(it) } },
                                onSetRelativeWindow = { id -> id?.let { openRelativeSearch(it) } },
                                windows = if (request.config.readsWindows) searchWindowEntries() else emptyList(),
                                schedulerRuns = schedulerRuns,
                                nowMillis = clock::nowMillis,
                                claudeLogs = claudeLogs,
                                onDismiss = request.onDismiss,
                                config = request.config,
                                onConfigChange = request.onConfigChange,
                                openedConfig = request.openedConfig,
                                splits = request.splits ?: org.example.project.ui.EMBEDDED_SEARCH_SPLITS,
                                onSplitsChange = request.onSplitsChange,
                                treeList = request.treeList,
                                embedded = true,
                                summoned = request.summoned,
                                embeddedId = request.id,
                                onDrop = request.onDrop,
                                canDrop = request.canDrop,
                                picker = request.picker,
                                barOutside = request.barOutside,
                                onSelectedAdded = request.onSelectedAdded,
                                menuList = request.menuList,
                                relevantSettings = request.relevantSettings,
                                modifier = embeddedModifier,
                            )
                        }
                    // Anomaly 2026-11-19: the left-side menu is built as every Search window inside another is — the account's
                    // state, the openers, the actions' handlers, its gestures committed — not over nothing.
                    val menuEmbeddedSearch = embeddedSearchOf(null)
                    // Told at every pass, as [menuActionContext] is: it closes over that pass. Read in the menu's own scope, never App's.
                    androidx.compose.runtime.SideEffect { menuSearch.value = menuEmbeddedSearch }
                    // Anomaly 2026-11-15 (*"it doesn't open a window, even though it should use the same code as the first list
                    // of parents field … find code duplicates like this in the whole app"*): **what is drawn inside the
                    // Search window [ownerId] is given ONE set of locals**, here — the calendar element, a field's Search
                    // window, the ▾ windows kept under its id. The Search window and its Added elements configurations
                    // window each provided their own copy, and the second had lost the calendar element; a field's pop-up
                    // carries them on ([org.example.project.ui.FieldSearchPopupRequest.locals]).
                    @Composable
                    fun InsideSearchWindow(ownerId: String, content: @Composable () -> Unit) {
                        CompositionLocalProvider(
                            org.example.project.ui.LocalCalendarElement provides { part -> CalendarElementPart(ownerId, part) },
                            org.example.project.ui.LocalEmbeddedSearch provides embeddedSearchOf(ownerId),
                            // Its ▾ windows are named after it ([ArrowSearches]).
                            org.example.project.ui.LocalArrowSearches provides arrowSearches,
                            org.example.project.ui.LocalArrowOwner provides ownerId,
                            org.example.project.ui.LocalArrowRoot provides ownerId,
                            content = content,
                        )
                    }
                    // User rule 2026-10-11: a bound of the boxes' window of the Search window [target] picked by a click on
                    // the calendar — the calendar takes the focus, the click is the instant, and [back] brings the asking
                    // window back. The configurations window's, and the configurations tree's (2026-11-04).
                    LateralWindow(FloatingWindow.Search, searchWindowOpen) {
                        val searchId = windowInstanceId(FloatingWindow.Search.name)
                        val searchConfig = searchConfigOf(searchId)
                        // User rule 2026-11-12: its actions section draws the calendar element, as this window's view of it.
                        InsideSearchWindow(searchId) {
                        SearchWindow(
                            // User rule 2026-11-04: the configurations tree's box bounds are picked on the calendar too.
                            onPickOnCalendar = pickBoxBoundOnCalendar(searchId) { presentWindow(FloatingWindow.Search, searchId) },
                            state = schedulerState,
                            // What this window opens is linked to it (user rule 2026-10-18).
                            openers = searchRowOpeners.askedThrough(askedFrom(searchId)),
                            onStartTaskNow = { vm.dispatch(SchedulerIntent.ForceTaskStart(it)) },
                            onGoToTaskTree = { taskId, at ->
                                goToTaskTreeAt(taskId, schedulerState.tasks[taskId]?.title.orEmpty(), at)
                            },
                            onDeepCopyCell = { openDeepCopySearch(it) },
                            actionHandlers = addedActionHandlers.askedThrough(askedFrom(searchId)),
                            calendarLayerKindsAt = calendarLayers::kindsAt,
                            // What this window commits is its own, even when it lands after the press that left it
                            // (a row's rename is committed on blur, once the focus has already moved).
                            onIntent = {
                                vm.dispatch(SchedulerIntent.MadeIn(HistoryWindow.Search, searchId.removePrefix(FloatingWindow.Search.name), it))
                            },
                            // A row's percentage, as a tree cell's: the weight table and the relative priority.
                            onSetWeightWindow = { id -> id?.let { openWeightSearch(it) } },
                            onSetRelativeWindow = { id -> id?.let { openRelativeSearch(it) } },
                            windows = if (searchConfig.readsWindows) searchWindowEntries() else emptyList(),
                            schedulerRuns = schedulerRuns,
                            nowMillis = clock::nowMillis,
                            claudeLogs = claudeLogs,
                            onDismiss = { searchWindowOpen = false },
                            config = searchConfig,
                            onConfigChange = { setSearchConfig(searchId, it) },
                            // A menu become this window: the entries it was given (anomaly 2026-11-25).
                            options = givenSearchRows[searchId]?.value,
                            actionRevealAsked = searchActionReveals[searchId],
                            onActionRevealTaken = { searchActionReveals.remove(searchId) },
                            openedConfig = searchOpenedConfigs[searchId],
                            deployKinds = searchId in searchKindsToDeploy,
                            onKindsDeployed = { searchKindsToDeploy.remove(searchId) },
                            // THIS Search window's own configurations window: brought back, else opened.
                            // The same, for the actions on the added elements.
                            onOpenAddedConfigurations = { openConfigurationsOf(FloatingWindow.AddedConfig, searchId) },
                            splits = searchSplits[searchId],
                            onSplitsChange = {
                                if (searchSplits[searchId] != it) {
                                    searchSplits[searchId] = it
                                    saveWindowSections()
                                    followMenuButtonExpansion(searchId, it)
                                }
                            },
                            initialOffset = searchOffset,
                            initialSize = searchSize,
                            onGeometryChange = { windowOffset, windowSize ->
                                searchOffset = windowOffset
                                searchSize = windowSize
                                persistPlacement(FloatingWindow.Search, windowOffset, windowSize, true)
                            },
                            onRaise = { focusWindow(FloatingWindow.Search) },
                            modifier = Modifier
                                .align(Alignment.Center),
                        )
                        }
                    }

                    // User rule 2026-11-02: the rectangle of a task cell in Edit Mode, over every window: this Search
                    // window reduced to its search section, over the account's own state.
                    org.example.project.ui.CellEditPopupLayer(
                        host = cellEditPopups,
                        modifier = Modifier.zIndex(Float.MAX_VALUE),
                    ) { config, onConfigChange, picker, popupModifier ->
                        val account = cellEditPopups.request?.namingSource ?: schedulerState
                        // Anomaly 2026-11-15: its actions section's fields ("List of parents") open their Search window too,
                        // which no Search window of the app is around it to give.
                        CompositionLocalProvider(org.example.project.ui.LocalEmbeddedSearch provides embeddedSearchOf(null)) {
                        SearchWindow(
                            state = account,
                            openers = searchRowOpeners,
                            onStartTaskNow = { vm.dispatch(SchedulerIntent.ForceTaskStart(it)) },
                            onGoToTaskTree = { taskId, at -> goToTaskTreeAt(taskId, account.tasks[taskId]?.title.orEmpty(), at) },
                            onDeepCopyCell = { openDeepCopySearch(it) },
                            actionHandlers = addedActionHandlers,
                            onIntent = vm::dispatch,
                            nowMillis = clock::nowMillis,
                            onDismiss = {},
                            config = config,
                            onConfigChange = onConfigChange,
                            // User rule 2026-11-11: what its background menu shows of it, kept from one Edit Mode to the next.
                            splits = cellEditPopups.splits,
                            onSplitsChange = { cellEditPopups.splits = it },
                            picker = picker,
                            modifier = popupModifier,
                        )
                        }
                    }

                    // User rule 2026-11-12: the Search window popping up under a field of the actions section ("Add a
                    // parent", "List of parents"), over every window as a cell's Edit Mode rectangle is.
                    org.example.project.ui.FieldSearchPopupLayer(
                        host = fieldSearchPopups,
                        modifier = Modifier.zIndex(Float.MAX_VALUE),
                    )



                    // PRD §7 Search: every configuration of the Search window, in sections per kind. It edits
                    // the same `searchConfig` the Search window reads, so its filters narrow that list at once.
                    LateralWindow(FloatingWindow.ConfigSearch, configSearchWindowOpen) {
                        val configId = windowInstanceId(FloatingWindow.ConfigSearch.name)
                        val target = configTargetOf(configId)
                        // Anomaly 2026-11-22: the Search configurations window IS the ▾ tree's — what its pop-up becomes, drawn
                        // as that pop-up. The window by group and type it was is gone.
                        InsideSearchWindow(target) {
                            org.example.project.ui.ConfigurationTreeWindow(
                                state = schedulerState,
                                config = searchConfigOf(target),
                                openedConfig = searchOpenedConfigs[target],
                                onConfigChange = { setSearchConfig(target, it) },
                                nowMillis = clock::nowMillis,
                                windows = searchWindowEntries(),
                                claudeLogs = claudeLogs,
                                onPickOnCalendar = pickBoxBoundOnCalendar(target) { presentWindow(FloatingWindow.ConfigSearch, configId) },
                                windowId = configId,
                                onDismiss = { configSearchWindowOpen = false },
                                initialOffset = configSearchOffset,
                                initialSize = configSearchSize,
                                onGeometryChange = { windowOffset, windowSize ->
                                    configSearchOffset = windowOffset
                                    configSearchSize = windowSize
                                    persistPlacement(FloatingWindow.ConfigSearch, windowOffset, windowSize, true)
                                },
                                onRaise = { focusWindow(FloatingWindow.ConfigSearch) },
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                    }

                    // PRD §7 Search: every action on a Search window's added elements, in sections per kind — the
                    // Configuration Search window's twin. It acts on the `added` list of the Search window it was
                    // opened from, which it reads off the same `searchConfig`.
                    LateralWindow(FloatingWindow.AddedConfig, addedConfigWindowOpen) {
                        val configId = windowInstanceId(FloatingWindow.AddedConfig.name)
                        val own = configSearchOf(configId)
                        val target = configTargetOf(configId)
                        val targetConfig = searchConfigOf(target)
                        val windows = if (targetConfig.readsWindows) searchWindowEntries() else emptyList()
                        val added =
                            // Keyed on what the rows read, never on the whole state, which every tick replaces.
                            remember(
                                targetConfig.added, schedulerState.tasks,
                                schedulerState.categories, schedulerState.periodKinds, schedulerState.panels,
                                schedulerState.alarms, schedulerState.timers, schedulerState.chronos, schedulerState.quotas, schedulerState.quotas,
                                schedulerState.chores, schedulerState.histories, schedulerState.taskRelations,
                                schedulerState.shortcutBindings,
                                schedulerState.cells, schedulerState.lists, windows, schedulerState.notificationLog, schedulerRuns, claudeLogs,
                            ) {
                                SearchDomain.resolve(schedulerState, targetConfig.added, { emptyMap() }, windows, schedulerRuns, claudeLogs)
                            }
                        // User rule 2026-11-13: what is drawn here is inside the Search window it acts on — the same ids, the
                        // same kept configurations, the same calendar element as in that window's own actions section.
                        InsideSearchWindow(target) {
                        AddedElementsConfigurationWindow(
                            state = schedulerState,
                            added = added,
                            config = targetConfig,
                            onConfigChange = { setSearchConfig(target, it) },
                            // What it opens is linked to the Search window whose actions these are (user rule 2026-10-18).
                            handlers = addedActionHandlers.askedThrough(askedFrom(target)),
                            own = own,
                            onOwnChange = { setConfigSearch(configId, it) },
                            onIntent = {
                                vm.dispatch(
                                    SchedulerIntent.MadeIn(HistoryWindow.AddedConfig, configId.removePrefix(FloatingWindow.AddedConfig.name), it),
                                )
                            },
                            nowMillis = clock::nowMillis,
                            onOpenEach = { elements ->
                                askedFrom(target)() { elements.forEach { searchRowOpeners.open(schedulerState, it) } }
                            },
                            onClear = { elements ->
                                val gone = elements.mapTo(HashSet(), SearchDomain::keyOf)
                                setSearchConfig(target, targetConfig.copy(added = targetConfig.added.filterNot { it in gone }))
                            },
                            onDismiss = { addedConfigWindowOpen = false },
                            initialOffset = addedConfigOffset,
                            initialSize = addedConfigSize,
                            onGeometryChange = { windowOffset, windowSize ->
                                addedConfigOffset = windowOffset
                                addedConfigSize = windowSize
                                persistPlacement(FloatingWindow.AddedConfig, windowOffset, windowSize, true)
                            },
                            onRaise = { focusWindow(FloatingWindow.AddedConfig) },
                            modifier = Modifier.align(Alignment.Center),
                        )
                        }
                    }



                    // Debug-only time-acceleration control (gated by DebugFlags.TIME_SIMULATION).
                    if (DebugFlags.TIME_SIMULATION) {
                        TimeSimPanel(
                            clock = simClock,
                            nowMillis = nowMillis,
                            linkedCount = timeLinkCount,
                            // Debug: simulate taking a pause by INSTANTLY jumping the sim clock forward by the
                            // whole break (the now-line leaps to its end) — the engine's own loops (active-session
                            // beat, schedule advance, derived-pause seeding) then live the jumped-over window
                            // exactly as the release logic would, with the dropdown-selected device(s) forced to
                            // read as screen-inactive across it. On the phone the forced-inactivity flag rides the
                            // same time-link frames as the leaped clock, so it adopts both atomically.
                            onSimulatePause = { durationMillis, pauseScope ->
                                if (pauseLeapJob?.isActive != true) {
                                    pauseLeapJob = engineScope.launch {
                                        // Force inactivity FIRST, at the pre-leap (walk-away) instant, so the
                                        // selected device(s) finalize their active session there and not after
                                        // the jump. The desktop finalize is synchronous ([setDebugForcedInactive]);
                                        // a linked phone only finalizes once it receives the inactive frame, so
                                        // give it one frame to arrive before the clock jumps out from under it.
                                        if (pauseScope != SimPauseScope.PhoneOnly) {
                                            engine.setDebugForcedInactive(true)
                                        }
                                        if (pauseScope != SimPauseScope.ComputerOnly) {
                                            timeLink?.setPhoneForcedInactive(true)
                                            if (timeLinkCount > 0) delay(SIM_PAUSE_LEAP_SETTLE_MILLIS)
                                        }
                                        // Instantly jump the now-line forward by the whole break (no acceleration
                                        // ramp). The clock's `reconfigured` bump wakes the engine loops within a
                                        // frame: the schedule advance banks the elapsed records in one step, and
                                        // the cue sweep scans the jumped-over window.
                                        simClock.leap(durationMillis)
                                        // Let that sweep run while the screen still reads inactive, so the
                                        // look-away cues inside the jumped window are suppressed (the user "slept
                                        // through" them) instead of firing in a burst when the session reopens.
                                        delay(SIM_PAUSE_LEAP_SETTLE_MILLIS)
                                        engine.setDebugForcedInactive(false)
                                        // A linked phone lives the leap via the time-link frames and derives its
                                        // own LOCAL bands; activity is no longer synced, so there is nothing to
                                        // push or ack — just clear the phone flag and re-derive this device's
                                        // own "Inactivity" bands / reseed the rest poses from the simulated pause.
                                        timeLink?.setPhoneForcedInactive(false)
                                        engine.refreshDerivedPauses()
                                    }
                                }
                            },
                            pendingRollback = schedulerState.histories.hasPendingDebugRollback,
                            modifier = Modifier
                                // Bottom-left of the content area — just to the right of the lateral menu.
                                .align(Alignment.BottomStart)
                                .padding(12.dp)
                                // The one z left in `App`: the debug panel wears no window frame.
                                .zIndex(windowFrames.zOf(FloatingWindow.TimeSim.name))
                                .raiseOnPress { focusWindow(FloatingWindow.TimeSim) },
                        )
                    }

                    // Debug-only performance overlay (gated by DebugFlags.PERF, independent of the time sim).
                    // Top-right of the content area, above everything: it has to stay readable while a window
                    // is being dragged over the calendar, since that gesture is one of the things it measures.
                    if (DebugFlags.PERF) {
                        PerfOverlay(
                            nowMillis = nowMillis,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(12.dp)
                                .zIndex(Float.MAX_VALUE),
                        )
                    }
                }
                }
            }

            // The bar of REDUCED windows, along the bottom of the app. Drawn at the app root and over the
            // lateral menu — a window reduced while the menu is open must not be filed behind it — and
            // above the floating windows' own z-stack, which is why it is not inside the content Box.
            WindowBar(
                host = windowFrames,
                modifier = Modifier.align(Alignment.BottomStart).zIndex(135f),
                // User rule 2026-10-18: a window set global stands, and has its tab, on every page — a lateral-menu
                // window or the task tree (a per-object window is drawn on its own page only).
                isGlobal = { it in globalWindows },
                canBeGlobal = { lateralWindowOf(it) != null },
                onSetGlobal = { ids, on -> setWindowsGlobal(ids, on, record = true) },
                onUndo = { vm.dispatch(SchedulerIntent.Undo) },
                onRedo = { vm.dispatch(SchedulerIntent.Redo) },
            )

            // The menu's collapse toggle: a bookmark/tab sticking out of the menu's top-right border,
            // straddling into the content (offset by the menu's own width). Points « to push
            // the whole menu off-screen; when collapsed the menu is gone and only this bookmark remains,
            // at the far-left edge, now pointing » to pull it back.
            // At the CEILING and shorter than a window head: all it can stand over is a head at the top of the
            // content area, whose title moves out from under it (LocalHeadObstacle, published here).
            IconMenuButton(
                label = if (menuCollapsed) "»" else "«",
                onClick = { menuCollapsed = !menuCollapsed },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = if (menuCollapsed) 0.dp else org.example.project.ui.LEFT_MENU_WIDTH, y = 0.dp)
                    .zIndex(130f)
                    .onGloballyPositioned { menuToggleBounds.value = it.boundsInRoot() },
            )

            // PRD §7 the task picker (`Ctrl+Shift+Alt+T`). It is drawn at the app root like every other
            // overlay, but it is not IN the app: the actual puts it in an OS window of its own at the
            // pointer, over whatever application the chord was struck from (`ui/TaskPickerOverlay.kt`).
            taskPicker?.let { request ->
                TaskPickerOverlay(
                    anchor = request.anchor,
                    onDismiss = { taskPickerRequest.value = null },
                ) {
                    TaskPickerMenu(
                        state = schedulerState,
                        nowMillis = request.openedAtMillis,
                        // The display's own instant, not the press's: what the timeline forbids is a fact
                        // about NOW, and the menu stands open across period boundaries. It is resampled at
                        // exactly those boundaries (see the sampler above), so the rows recolour when the
                        // line enters a new period and never on a timer of their own.
                        restrictionNowMillis = nowMillis,
                        // The picker's one effect, and the very intent PRD §13's "start this task now"
                        // dispatches: the plan places this task at the now-line. The menu then leaves —
                        // it is a question, and it has been answered.
                        onPick = { taskId ->
                            vm.dispatch(SchedulerIntent.ForceTaskStart(taskId))
                            taskPickerRequest.value = null
                        },
                        onDismiss = { taskPickerRequest.value = null },
                    )
                }
            }
        }
        }
        }
    }
}

/**
 * PRD §7: one press of the task-picker chord — where the pointer was, and when it was struck.
 *
 * The instant is part of the request and not read off the clock by the menu, so that the list the user is
 * looking at is the one that was true when they asked for it (and so that a second press re-opens the menu
 * even with the pointer in the same pixel).
 */
private data class TaskPickerRequest(val anchor: ScreenPoint?, val openedAtMillis: Long)

/**
 * `docs/scheduler/scheduler_requirements.md`: how often the panel [entryId] recurs, in days (0: once) — an occurrence of a
 * repeating panel reads its pattern's.
 */
private fun repeatDaysOf(panels: List<TaskPanel>, entryId: String?): Int {
    val id = entryId?.let { org.example.project.scheduler.domain.PanelRepeats.baseIdOf(it) ?: it } ?: return 0
    return panels.firstOrNull { it.id == id }?.repeat?.everyDays ?: 0
}

/**
 * PRD §8 (uniform blocks): the intent that commits new bounds/title/pinned for any calendar [block].
 * A panel (it has an [PlacedRecord.entryId]) is updated in place; a green task-record block is pinned
 * into a new panel. Returns null when the block has no usable identity (defensive).
 */
/**
 * PRD §8, user rule 2026-10-07: **what releasing [block] over `[newStart, newEnd)` does** — said once, for the release
 * (`onCommitBounds`) and for the preview a held drag draws ([calendarMovePreview]). Null where it does nothing.
 */
internal sealed interface CalendarMove {
    /** A change of the state. */
    data class Dispatch(val intent: SchedulerIntent) : CalendarMove
}

internal fun calendarMoveOf(
    state: SchedulerState,
    block: PlacedRecord,
    newStart: Long,
    newEnd: Long,
    allowOverlap: Boolean,
    nowMillis: Long,
    tz: TimeZone,
    /**
     * The spans the block stood on while held ([org.example.project.ui.CalendarElementDrag.sweptOf]): a drag removes
     * A wherever it no longer is — "x -> no A" there ([SchedulerIntent.DragBlock]).
     */
    swept: List<org.example.project.scheduler.model.TaskTimeRange> = emptyList(),
): CalendarMove? =
    when {
        // PRD §8/§18: a ring dragged on the calendar restates its alarm's time (or the instant its timer ends at) —
        // a ring has no panel for the block path to write.
        block.alarm ->
            block.entryId?.let { id ->
                SearchDomain.calendarRingMoveIntent(state, id, block.timer, block.fullStartMillis, newStart, nowMillis, tz)
            }?.let(CalendarMove::Dispatch)
        // PRD §14 / user rule 2026-10-07: a reminder tag dragged is the tag its edit window would save at that
        // instant — pinned there, as a drag pins a block.
        block.reminder ->
            calendarElementDrafts(listOf(block)).singleOrNull()?.let { draft ->
                CalendarMove.Dispatch(
                    SchedulerIntent.AddCalendarElements(
                        listOf(draft.copy(startMillis = newStart, endMillis = newStart, reminderPinned = true)),
                    ),
                )
            }
        // `docs/scheduler/calendar_requirements.md` § drag in the calendar: a PART of an interval moved alone — "x -> no A"
        // where the part was and on what it swept, and the part laid where it is released, as a block of its own (the rest
        // of the interval stays where it is: the x laid over the part takes it there, being newer).
        block.movedPart -> {
            val part = listOf(org.example.project.scheduler.model.TaskTimeRange(block.fullStartMillis, block.fullEndMillis))
            val periodKind = org.example.project.ui.calendarPeriodKindOf(block)
            when {
                periodKind != null ->
                    CalendarMove.Dispatch(SchedulerIntent.DragBlock(SchedulerIntent.AddRestrictivePeriod(periodKind, newStart, newEnd), swept.ifEmpty { part }))
                block.taskId != null ->
                    CalendarMove.Dispatch(
                        SchedulerIntent.DragBlock(
                            SchedulerIntent.PinRecordAsPanel(
                                recordTaskId = block.taskId,
                                recordStartEpochMillis = block.fullStartMillis,
                                recordEndEpochMillis = block.fullEndMillis,
                                taskId = block.taskId,
                                title = block.title,
                                startEpochMillis = newStart,
                                endEpochMillis = newEnd,
                                pins = SchedulerDomain.pinsAfterHandPlacement(block.pins),
                                allowOverlap = allowOverlap,
                            ),
                            swept.ifEmpty { part },
                        ),
                    )
                else -> null
            }
        }
        // `docs/scheduler/calendar_requirements.md`: a break dragged — behind the line or ahead of it — is removed where
        // it no longer is ("x -> no <break>") and placed where it is released: the user's period of the break's kind,
        // synced as any edit, which the break machine reads as that break (`DynamicPeriods.Spec.placed`).
        block.screenBreak ->
            block.breakKind.takeIf { it in PeriodKinds.BREAK_KINDS }?.let { kind ->
                CalendarMove.Dispatch(
                    SchedulerIntent.DragBlock(
                        SchedulerIntent.AddRestrictivePeriod(kind, newStart, newEnd),
                        swept.ifEmpty { listOf(org.example.project.scheduler.model.TaskTimeRange(block.fullStartMillis, block.fullEndMillis)) },
                    ),
                )
            }
        else ->
            commitBoundsIntent(
                block, block.taskId, block.title, newStart, newEnd, SchedulerDomain.pinsAfterHandPlacement(block.pins), allowOverlap,
            )?.let { move -> CalendarMove.Dispatch(if (swept.isEmpty()) move else SchedulerIntent.DragBlock(move, swept)) }
    }

/**
 * User rule 2026-10-02 / 2026-10-07: **the calendar as releasing [moves] would leave it** — the stored [state] and
 * break record put through the release's own reducers, and nothing saved. What a held block makes disappear is gone
 * from the answer, what comes with it stands where it does; and since every step of a drag asks again of the stored
 * state, all of it is back the moment the block moves on. The plan is not asked again here (no fill): the release is.
 */
internal fun calendarMovePreview(
    state: SchedulerState,
    frozen: org.example.project.scheduler.domain.FrozenScreenBreaks?,
    moves: List<CalendarMove>,
    nowMillis: Long,
): Pair<SchedulerState, org.example.project.scheduler.domain.FrozenScreenBreaks?> {
    var shown = state.copy(automaticSchedule = false)
    val breaks = frozen
    for (move in moves) {
        when (move) {
            is CalendarMove.Dispatch -> shown = SchedulerReducer.reduce(shown, move.intent)
        }
    }
    // Nothing is PLANNED here: this state is an input, and the scheduler runs on it ([SchedulerEngine.planHeld]).
    return shown.copy(automaticSchedule = state.automaticSchedule) to breaks
}

/**
 * The kind of the occurrence [block] is of a RULE that lays periods — the sleep schedule's window (`sleep/{wake day}`)
 * or its hour before bed (drawn with no object of its own) — or null for a block with an object behind it.
 */
private fun derivedPeriodKind(block: PlacedRecord): String? =
    when {
        block.sleep && block.entryId?.startsWith("sleep/") == true -> PeriodKinds.SLEEP
        block.entryId == null && !block.sleep && !block.screenBreak && block.restrictiveKind == PeriodKinds.BEFORE_BED ->
            PeriodKinds.BEFORE_BED
        else -> null
    }

private fun commitBoundsIntent(
    block: PlacedRecord,
    taskId: TaskId?,
    title: String,
    startMillis: Long,
    endMillis: Long,
    pins: PanelPins,
    allowOverlap: Boolean = false,
    /** How often the panel recurs, in days (0: once); null keeps whatever it does — a drag never changes it. */
    repeatEveryDays: Int? = null,
): SchedulerIntent? {
    return when {
    // User rule 2026-10-07 (*"Any block can be dragged"*): an occurrence a RULE lays — a Sleep window of the sleep
    // schedule, its hour before bed — has no panel of its own to move: it leaves its rule and becomes a period the
    // user placed. (A screen break is the engine's: this device's break history, not the state.)
    derivedPeriodKind(block) != null ->
        SchedulerIntent.PlaceDerivedPeriod(
            derivedPeriodKind(block)!!, block.fullStartMillis, block.fullEndMillis, startMillis, endMillis,
        )
    // A merged block (several same-task panels shown as one): replace the whole group with one panel.
    block.entryIds.size > 1 ->
        SchedulerIntent.ReplaceTaskPanels(block.entryIds, taskId, title, startMillis, endMillis, pins, allowOverlap)
    block.entryId != null ->
        SchedulerIntent.UpdateTaskPanel(block.entryId, taskId, title, startMillis, endMillis, pins, allowOverlap, repeatEveryDays)
    block.taskId != null ->
        SchedulerIntent.PinRecordAsPanel(
            recordTaskId = block.taskId,
            recordStartEpochMillis = block.fullStartMillis,
            recordEndEpochMillis = block.fullEndMillis,
            taskId = taskId,
            title = title,
            startEpochMillis = startMillis,
            endEpochMillis = endMillis,
            pins = pins,
            allowOverlap = allowOverlap,
        )
    else -> null
    }
}

/**
 * PRD §8: **what the one add/edit element window is open on** — which of the two menu entries opened it,
 * the instant it is anchored at, and (for "edit…") the elements at the mouse it is confined to.
 *
 * One slot for both entries because it is one window: "at most one window per subject" (`popups.md`) is held
 * by the state that opens it, and "add here" and "edit what is here" are one subject — the point of the
 * calendar that was right-clicked.
 */
private data class CalendarElementsDraftSet(
    val mode: CalendarElementsMode,
    val atMillis: Long,
    val candidates: List<CalendarElements.Draft>,
)

/**
 * PRD §8: **the elements at the cursor with what only `App` knows added to them.**
 *
 * [calendarElementDrafts] reads the drawn records and nothing else, which is what keeps it pure and
 * testable; two of the four kinds need a value that is not on the record:
 *  - a **task panel**'s screen switch is the TASK's resilience to `no screen`, not the panel's;
 *  - an **alarm** marker is one occurrence of a rule, so its weekdays, its alert, whether it is armed, and
 *    the ring length that makes its `Ends` come off the [AlarmEntry] the marker's id names.
 */
private fun seedCalendarElementDrafts(
    drafts: List<CalendarElements.Draft>,
    state: SchedulerState,
): List<CalendarElements.Draft> =
    drafts.map { draft ->
        when (draft.kind) {
            CalendarElements.Kind.TaskPanel ->
                draft.copy(
                    noScreenResilience =
                        draft.taskId?.let { state.tasks[it]?.resilienceFor(PeriodKinds.NO_SCREEN) } ?: 0.0,
                )
            CalendarElements.Kind.Alarm ->
                state.alarms.firstOrNull { it.id == draft.existingId }?.let { alarm ->
                    draft.copy(
                        endMillis = draft.startMillis + alarm.soundSeconds * 1000L,
                        alarmDays = alarm.days,
                        alert = alarm.alert,
                        alarmArmed = alarm.enabled,
                    )
                } ?: draft
            CalendarElements.Kind.RestrictivePeriod, CalendarElements.Kind.Reminder -> draft
        }
    }

/**
 * PRD §8: **what the element window's Save dispatches** — and the one place the "one Save costs one Ctrl+Z
 * per undo stack it touched" rule is spelt out.
 *
 * Three writes at most, and each is the funnel that already owns what it writes:
 *  - everything that is a PANEL (task panels, periods, reminder tags) goes as ONE
 *    [SchedulerIntent.AddCalendarElements] — one Calendar history unit, laid against a calendar each element
 *    has already changed for the next;
 *  - a panel's **screen switch is a TASK setting**, so it rides [SchedulerIntent.SetTaskResilience] exactly
 *    as the single-panel editor sent it, once per task and only where the value really changed (no empty
 *    history unit for a switch put back where it was). Two panels of one task in the list are one write —
 *    the value is the task's, and dispatching it twice would be two units saying the same thing;
 *  - the alarms go as ONE [SchedulerIntent.SetAlarms] — a Main history unit, which is where an alarm's undo
 *    has always lived.
 */
private fun saveCalendarElementIntents(
    drafts: List<CalendarElements.Draft>,
    state: SchedulerState,
    tz: TimeZone,
): List<SchedulerIntent> {
    val out = mutableListOf<SchedulerIntent>()
    val panels = drafts.filter { it.kind != CalendarElements.Kind.Alarm }
    if (panels.isNotEmpty()) out += SchedulerIntent.AddCalendarElements(panels)
    panels
        .filter { it.kind == CalendarElements.Kind.TaskPanel }
        .mapNotNull { draft -> draft.taskId?.let { it to draft.noScreenResilience } }
        .distinctBy { it.first }
        .forEach { (taskId, resilience) ->
            val task = state.tasks[taskId] ?: return@forEach
            if (task.resilienceFor(PeriodKinds.NO_SCREEN) != resilience) {
                out += SchedulerIntent.SetTaskResilience(taskId, PeriodKinds.NO_SCREEN, resilience)
            }
        }
    val alarmDrafts = drafts.filter { it.kind == CalendarElements.Kind.Alarm }
    if (alarmDrafts.isNotEmpty()) {
        val next = applyAlarmDrafts(state, alarmDrafts, tz)
        if (next != state.alarms) out += SchedulerIntent.SetAlarms(next)
    }
    return out
}

/**
 * PRD §18: **the account's alarms with the window's alarm drafts written into them.**
 *
 * The start/end the window asked for reach an alarm as a TIME OF DAY and a RING LENGTH
 * ([CalendarElements.alarmTimeOfDayMinutes], [CalendarElements.alarmSoundSeconds]) — an alarm has no date,
 * so the day the user right-clicked is only where the occurrence was shown, never something written back; an alarm
 * that rings on ONE date only takes the start's ([CalendarElements.alarmEdited]).
 * Which days it rings on is the `Rings on` field beside the start, asked and answered in its own right; a
 * brand-new alarm keeps [AlarmEntry]'s own default (every day), the same one the §18 window's `+` gives a
 * row, with all seven chips lit in front of the user before Save.
 *
 * A blank id on a new row is filled in by [SchedulerIntent.SetAlarms]' own reducer, which is the single
 * place `alarm-{n}` is minted.
 */
private fun applyAlarmDrafts(
    state: SchedulerState,
    drafts: List<CalendarElements.Draft>,
    tz: TimeZone,
): List<AlarmEntry> {
    var out = state.alarms
    drafts.forEach { draft ->
        val dayStart =
            Instant.fromEpochMilliseconds(draft.startMillis)
                .toLocalDateTime(tz).date.atStartOfDayIn(tz).toEpochMilliseconds()
        val index = out.indexOfFirst { it.id == draft.existingId }
        val base = out.getOrNull(index) ?: NewElementDefaults.newAlarm(state.newAlarmDefaults, id = "", timeOfDayMinutes = 0)
        val startDay = Instant.fromEpochMilliseconds(draft.startMillis).toLocalDateTime(tz).date.toEpochDays().toLong()
        val updated = CalendarElements.alarmEdited(base, draft, dayStart, startDay)
        out = if (index >= 0) out.toMutableList().also { it[index] = updated } else out + updated
    }
    return out
}

/**
 * PRD §8: what the period editor ([PeriodEditWindow]) is open on — the period's KIND (a name off
 * `allPeriodKinds`, read off the panel when editing), the block
 * being edited (null while ADDING one), and the bounds the window opens with. [startMillis]/[endMillis] are
 * the pre-fill only: what is laid comes back from the window's Save, which is where "∞"/"now" are resolved.
 */
private data class PeriodDraft(
    val kind: String,
    /**
     * The periods being edited — EMPTY while adding one.
     *
     * One period per chooser row (2026-09-19: a "no screen" period no longer stands for the `no computer
     * unlocked` + `no phone unlocked` pair, so no row edits several objects at once). Kept a list so Save's
     * write path does not care.
     *
     * A member with no [PlacedRecord.entryId] is a DERIVED band (a past Inactivity stretch, the §17
     * wind-down hour). Saving MATERIALIZES it — the app was reporting that stretch, and the user is now
     * stating it — which is the one place a derived band becomes a real period, and why the outline it then
     * wears is the accent blue.
     */
    val blocks: List<PlacedRecord>,
    val startMillis: Long,
    val endMillis: Long,
)

/**
 * PRD §8 same-task merge (display): collapse the schedulable [panels] into the blocks the calendar
 * shows — consecutive panels of the same (non-null) task with the same pin state, that touch or
 * overlap, render as one block spanning the run. Each block carries every backing panel id (see
 * [CalendarRecord.entryIds]) so an edit/drag/resize/remove acts on the whole group. The underlying
 * panels stay separate in state — auto panels are distinct scheduling sessions the reschedule must be
 * able to reshape — so this fusing is purely visual. A null-task ("New task") panel never merges.
 */

/**
 * Change-detection key for the diagnostics band log: the quantized (per-minute) INTERIOR edges of the
 * derived account-wide no-screen periods + carved-sleep holes, plus their counts. The single outermost start and end
 * are dropped because they track the sliding derive window and the advancing now-line — logging on those
 * would emit a line per tick. Any real shape change (a band added/removed, a hole opening inside the
 * coverage) moves an interior edge or a count and re-logs.
 */
/**
 * ADR 0009: **the calendar's derivation read at one instant of the now-line** — what `App`'s
 * `deriveCalendarDisplay` returns. [records] is what the calendar draws; the rest is what the effects around
 * the derivation (the diagnostics timeline, the lock-history scan) and the perf gauges read off the reading
 * taken AT the line.
 */
internal data class CalendarDisplay(
    val records: List<CalendarRecord>,
    val displayFloorMillis: Long,
    val bandSignature: String,
    val noScreenPeriods: List<TaskTimeRange>,
    val sidePanelCount: Int,
    val workPlanPanelCount: Int,
)

/**
 * ADR 0009 / docs/invariants/display-hot-path.md: **the derivation is a pure function of the values listed at its call site,
 * so a state change that touches none of them cannot have changed the picture** — and re-deriving for one is
 * ~25 ms of the frame it lands in, on top of the recomposition every equal-but-new record list forces the
 * calendar into. `App`'s body recomposes for every state change there is (a log row appended, a selection
 * moved, a window navigated, a keystroke in the tree), so without this the display was re-derived for all of
 * them: a state change that drew nothing cost a 79 ms frame on the release account (2026-09-21).
 *
 * TWO slots, because the calendar reads the derivation TWICE — at the line and one millisecond later, which
 * is how the motion of each edge is read ([withLineMotion]). One slot would make the two readings evict each
 * other and the memo would never hit.
 *
 * Keyed by VALUE (`==`), not by identity: a reducer that rewrites the state leaves the collections it did not
 * touch as the same instances, and `AbstractMap`/`AbstractList` equality short-circuits on identity, so an
 * unchanged key costs a handful of reference comparisons.
 */
/**
 * The top-level hold of [CalendarDisplay], with the one shortcut a RENAME needs.
 *
 * `docs/invariants/display-hot-path.md`: the derivation is a pure function of its inputs, so an unchanged key
 * returns the same instance. A rename moves two of those inputs — the task's title, and the titles of the
 * panels the rename rewrites ([SchedulerReducer.applySetCellTitle]) — and NOTHING else: not one edge moves,
 * not one band changes shape. So when the only difference is titles, the held reading is **re-labelled**
 * rather than derived again: what a block NAMES is its task's title, which is the one thing a rename says.
 *
 * That is what lets the user's two rules hold at once — *"each time a title is renamed with a new keystroke,
 * the titles in the calendar must update at the same time"* and *"it shouldn't affect the writing in the task
 * cell"*. The titles update in the very frame the letter lands in, and they cost a walk over the records
 * instead of the ~15 ms the placement costs.
 *
 * The shortcut is refused the moment a title that is NOT a task's moved (a renamed screen break, a
 * hand-drawn period): those are named by the panel itself, and only the derivation knows where they come
 * from. Two slots, for the two readings of the line ([withLineMotion]).
 */
internal class CalendarDisplayCache {
    private class Slot(
        var key: List<Any?>,
        var tasks: Map<TaskId, Task>,
        var panels: List<TaskPanel>,
        var value: CalendarDisplay,
    )

    private val slots = arrayOfNulls<Slot>(2)
    private var next = 0

    fun get(
        key: List<Any?>,
        tasks: Map<TaskId, Task>,
        panels: List<TaskPanel>,
        derive: () -> CalendarDisplay,
    ): CalendarDisplay {
        for (slot in slots) {
            if (slot == null || slot.key != key) continue
            if (slot.tasks == tasks && slot.panels == panels) return slot.value
            if (!onlyTaskTitlesMoved(slot.tasks, tasks) || !onlyTaskPanelTitlesMoved(slot.panels, panels)) continue
            val relabelled = slot.value.copy(records = relabelledRecords(slot.value.records, tasks))
            slot.tasks = tasks
            slot.panels = panels
            slot.value = relabelled
            return relabelled
        }
        val derived = derive()
        slots[next] = Slot(key, tasks, panels, derived)
        next = (next + 1) % slots.size
        return derived
    }

}

/** [records] with each task's block named by its task's title in [tasks] — the re-label [CalendarDisplayCache] does. */
internal fun relabelledRecords(records: List<CalendarRecord>, tasks: Map<TaskId, Task>): List<CalendarRecord> =
    records.map { record ->
        val title = record.taskId?.let { tasks[it]?.title }
        if (title != null && title != record.title) record.copy(title = title) else record
    }

/** True when [now] is [before] with nothing but task TITLES changed. */
internal fun onlyTaskTitlesMoved(before: Map<TaskId, Task>, now: Map<TaskId, Task>): Boolean {
    if (before.size != now.size) return false
    for ((id, previous) in before) {
        val current = now[id] ?: return false
        if (current !== previous && current.copy(title = previous.title) != previous) return false
    }
    return true
}

/**
 * The same question about the panels — and a title that moved on a panel holding NO task fails it: a
 * screen break and a hand-drawn period name themselves, so re-labelling from the tasks would leave them
 * reading what they were called before.
 */
internal fun onlyTaskPanelTitlesMoved(before: List<TaskPanel>, now: List<TaskPanel>): Boolean {
    if (before.size != now.size) return false
    for (i in before.indices) {
        val previous = before[i]
        val current = now[i]
        if (current === previous) continue
        if (current.copy(title = previous.title) != previous) return false
        if (current.title != previous.title && current.taskId == null) return false
    }
    return true
}

/**
 * User rule 2026-10-15 (*"the dynamic change of the calendar over time must be as performant as the graph by the
 * Python program, with the scheduler engine returning a set of rules that covers all the situations over a bigger
 * time interval"*): **the calendar's rules for one set of inputs** — a chain of pieces ([CalendarPiece]) read
 * ahead of the line, which the window walks through by itself. Keyed on every value the derivation reads EXCEPT
 * the instant, so time passing never rebuilds it; only an input moving does, and then it is read again from where
 * the line is.
 *
 * [first] is the reading the chain started from (what `App`'s diagnostics and the lock-history floor read);
 * [derive] reads the rules at an instant with the inputs the chain was built for, for the readings ahead.
 */
internal class CalendarChain(
    val key: List<Any?>,
    val tasks: Map<TaskId, Task>,
    val panels: List<TaskPanel>,
    val first: CalendarDisplay,
    val derive: (Long) -> List<CalendarRecord>,
    val firstPiece: CalendarPiece,
    pieces: List<CalendarPiece> = listOf(firstPiece),
) {
    val pieces = mutableStateOf(pieces)
}

/** Holds the one [CalendarChain] in force, and answers the next one ([chainFor]). */
internal class CalendarChainHolder {
    var current: CalendarChain? = null
        private set

    /**
     * The chain for [key] / [tasks] / [panels]: the one in force when they are its own; that one RE-LABELLED when
     * only task titles moved (a keystroke in the tree reads nothing again — [CalendarDisplayCache]'s rule); otherwise
     * a new chain whose first piece is read at [startMillis] (the line, now) with [derive] (`publish` true for the
     * reading the rest of the app reads back, [CalendarDisplay]).
     */
    fun chainFor(
        key: List<Any?>,
        tasks: Map<TaskId, Task>,
        panels: List<TaskPanel>,
        tz: TimeZone,
        startMillis: () -> Long,
        derive: (instantMillis: Long, publish: Boolean) -> CalendarDisplay,
    ): CalendarChain {
        val chain = current
        if (chain != null && chain.key == key) {
            if (chain.tasks == tasks && chain.panels == panels) return chain
            if (onlyTaskTitlesMoved(chain.tasks, tasks) && onlyTaskPanelTitlesMoved(chain.panels, panels)) {
                val relabelled =
                    CalendarChain(
                        key, tasks, panels,
                        first = chain.first.copy(records = relabelledRecords(chain.first.records, tasks)),
                        derive = { relabelledRecords(chain.derive(it), tasks) },
                        firstPiece = chain.firstPiece.copy(records = relabelledRecords(chain.firstPiece.records, tasks)),
                        pieces = chain.pieces.value.map { it.copy(records = relabelledRecords(it.records, tasks)) },
                    )
                current = relabelled
                return relabelled
            }
        }
        // Perf: how often the chain is read again from scratch — an input moving, never the line (perf-profile.bat).
        Perf.count("calendar.chainRebuilt")
        var first: CalendarDisplay? = null
        val reading: (Long) -> List<CalendarRecord> = { instant ->
            if (first == null) derive(instant, true).also { first = it }.records else derive(instant, false).records
        }
        val piece = calendarPieceAt(startMillis(), tz, reading)
        val built =
            CalendarChain(key, tasks, panels, first!!, derive = { derive(it, false).records }, firstPiece = piece)
        current = built
        return built
    }
}

private class CalendarDisplayMemo<T> {
    private val keys = arrayOfNulls<List<Any?>>(2)
    private val values = arrayOfNulls<Any?>(2)
    private var next = 0

    @Suppress("UNCHECKED_CAST")
    fun get(key: List<Any?>, derive: () -> T): T {
        for (slot in keys.indices) {
            if (keys[slot] == key) return values[slot] as T
        }
        val derived = derive()
        keys[next] = key
        values[next] = derived
        next = (next + 1) % keys.size
        return derived
    }
}

private fun diagnosticsBandSignature(noScreenPeriods: List<TaskTimeRange>): String {
    val edges = noScreenPeriods.flatMap { listOf(it.startEpochMillis, it.endEpochMillis) }.sorted()
    val interior = if (edges.size > 2) edges.subList(1, edges.size - 1) else emptyList()
    return "${noScreenPeriods.size}:" +
        interior.joinToString(",") { (it / 60_000).toString() }
}

/** PRD §18: `HH:MM` for an alarm's time of day — the calendar marker's label when the alarm has none. */
/**
 * PRD §8 calendar layers: the grain of the FLOOR of the window this device's OS lock/standby history is asked
 * over. The query spawns a process, so the floor — which slides with the now-line — must not re-key it; a day
 * is coarse enough that the sliding costs one read a day. When it is read at all is the engine's screen edges.
 */
private const val LOCK_HISTORY_FLOOR_MILLIS: Long = 24L * 60 * 60 * 1000

private fun formatAlarmClockTime(minutes: Int): String {
    val m = ((minutes % AlarmEntry.MINUTES_PER_DAY) + AlarmEntry.MINUTES_PER_DAY) % AlarmEntry.MINUTES_PER_DAY
    return "${(m / 60).toString().padStart(2, '0')}:${(m % 60).toString().padStart(2, '0')}"
}

private fun mergePanelsForDisplay(
    panels: List<TaskPanel>,
    reminderPanels: List<TaskPanel>,
    sidePanels: List<TaskPanel>,
    sleepPanels: List<TaskPanel>,
    showScreenBreaks: Boolean,
    showReminders: Boolean,
    // PRD §15: the break definitions the [sidePanels] were projected from — what each band's SHAPE is, so the
    // calendar can draw the part of a 5-/15-min break that accepts off-screen tasks hollow rather than
    // covering it with a solid band.
    screenBreaks: List<ScreenBreak> = emptyList(),
    // the DEFINITIVE-SCHEDULE FRONT
    // ([SchedulerDomain.definitiveScheduleFrontMillis]). An auto panel reaching past it is the far-week display
    // fill's, not a schedule the scheduler has settled, and is marked [CalendarRecord.provisional] so the
    // calendar draws its edges blurred. The default says "everything shown is definitive", which is what a
    // caller that materialized the whole span it draws (the tests) is stating.
    definitiveFrontMillis: Long = Long.MAX_VALUE,
    /** The account's categories by id: what an interval's [TaskPanel.categoryIds] read as on its block. */
    categoryTitles: Map<org.example.project.scheduler.model.CategoryId, String> = emptyMap(),
): List<CalendarRecord> {
    // PRD §14/§15: reminder tags (zero-duration) and screen breaks (very short real durations, e.g. a 20-second
    // look-away) are NOT height-proportional blocks — drawn at scale they'd be invisible. They render on
    // their own fixed-height marker paths (CalendarRecord.reminder / .screenBreak) and never merge with panels.
    // PRD §14/§15: reminder tags ([reminderPanels]) and screen breaks ([sidePanels]) are both projected across
    // the focused week (which may run past the schedule's fixed obstacle window in [panels]) — not taken from
    // [panels]; the regular `blocks` still come from [panels]. Within the schedule window the projections are
    // identical (same `now`, same chores/screen breaks), so the blocks stay split around the screen breaks exactly
    // as scheduled and the checked state of each reminder is carried over by matching its deterministic id.
    val reminders = if (showReminders) reminderPanels else emptyList()
    val sides = sidePanels
    // A DERIVED wind-down hour is split off here because it has no object of its own behind it (below).
    // Asked by the panel's ID, not by its kind: `before bed` is a kind like any other since PRD §8's one
    // "add" entry, so a period the user drew of that kind is a real, removable block like every other
    // hand-drawn period and must stay in `blocks` — only the fill's own `before-bed/{wake day}` panels are
    // the decorative ones.
    val blocks =
        panels.filter {
            !SchedulerDomain.isReminder(it) && !it.screenBreak && !it.sleep &&
                !it.id.startsWith(SchedulerDomain.BEFORE_BED_PANEL_ID_PREFIX)
        }
    // PRD §17: the hour before bed, drawn as the empty outlined box every period is. DERIVED, like the "Sleep" window it
    // precedes and unlike the user's own periods, so it carries no `entryId`: there is no object of its own
    // behind it to edit or remove — the sleep schedule is the object, and the Sleep band an hour later is
    // where its menu leads. Its KIND is still `before bed` in the scheduler; the ORANGE outline is only what
    // the calendar says "a repeating rule put this here" with.
    val beforeBedRecords =
        panels.filter { it.id.startsWith(SchedulerDomain.BEFORE_BED_PANEL_ID_PREFIX) }.map { panel ->
            CalendarRecord(
                title = panel.title,
                range = TaskTimeRange(panel.startEpochMillis, panel.endEpochMillis),
                inactivity = true,
                restrictiveKind = panel.restrictiveKind,
                // PRD §8: the sleep schedule is a REPEATING rule, so the hour it lays is orange-outlined —
                // the same answer its "Sleep" window an hour later gets, through the same one funnel.
                outline = SchedulerDomain.panelOutline(panel),
            )
        }
    val reminderRecords =
        reminders.map { tag ->
            CalendarRecord(
                title = tag.title,
                range = TaskTimeRange(tag.startEpochMillis, tag.endEpochMillis),
                entryId = tag.id,
                entryIds = listOf(tag.id),
                reminder = true,
                checked = tag.checked,
                checkedAtMillis = tag.checkedAtMillis,
                // PRD §8: BLUE — a reminder is added from the calendar's own right-click menu. A tag is not
                // a panel, so this is its own answer rather than [SchedulerDomain.panelOutline]'s.
                outline = SchedulerDomain.reminderTagOutline(),
            )
        }
    // PRD §15 toggle: when screen breaks are hidden, draw none, and let same-task panels separated only by a
    // (now-hidden) screen break fuse into one block (cosmetic — the panels and the schedule are untouched).
    val sideRecords =
        if (!showScreenBreaks) {
            emptyList()
        } else {
            sides.map { side ->
                CalendarRecord(
                    title = side.title,
                    range = TaskTimeRange(side.startEpochMillis, side.endEpochMillis),
                    entryId = side.id,
                    entryIds = listOf(side.id),
                    screenBreak = true,
                    // Which of the break kinds it is — what decides whose panel it cuts a hole in.
                    breakKind = side.restrictiveKind,
                    // PRD §8/§15: a dynamic restrictive period — the grey outline, through the same one
                    // funnel every other block's outline comes from.
                    outline = SchedulerDomain.panelOutline(side),
                )
            }
        }
    // PRD §15: when screen breaks are hidden, fuse same-task panels across the gaps the (now-hidden) screen-break
    // pauses left — structurally, so the fused block doesn't flicker as `now` advances (a moving screen-break
    // projection would keep drifting out of alignment with the already-scheduled gaps).
    val sleepRanges = sleepPanels.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
    val blockRecords =
        SchedulerDomain.groupSameTaskPanelsForDisplay(blocks, bridgeGaps = !showScreenBreaks, sleepRegions = sleepRanges).map { group ->
            val head = group.first()
            CalendarRecord(
                title = head.title,
                range = TaskTimeRange(head.startEpochMillis, group.maxOf { it.endEpochMillis }),
                manual = true,
                entryId = head.id,
                entryIds = group.map { it.id },
                taskId = head.taskId,
                pinned = head.pinned,
                pins = head.pins,
                // PRD §8: WHO put this block here, which is the whole of what its outline says (blue for the
                // user, orange for a repeating rule). Read off the head panel, which is what every other
                // per-block attribute here is read off — a run only groups panels of one pin state anyway.
                outline = SchedulerDomain.panelOutline(head),
                layoutWeight = head.layoutWeight,
                presence = head.presence,
                // PRD §8/§9/§12: a period the user drew stays a real, removable block (drawn as an empty
                // blue-outlined box) rather than a task panel.
                //
                // **THE DRAWING IS DERIVED FROM THE KIND, HERE, ONCE.** `noScreen` and `inactivity` on a
                // CalendarRecord are the two paints the calendar has for a period — no fill + both hatches,
                // or grey — and reading them off the panel's two legacy flags meant a period of any OTHER
                // kind (`before bed`, one the account defined) carried neither and was drawn as a task
                // panel. A kind is grey unless it is, BY ITS OWN NAME, a sentence about screens
                // ([PeriodKinds.isLayerKind]) — a `before bed` period carries a no-screen one, and that
                // companion is drawn by its own pattern over the box ([PeriodKindConfig.boxDrawings]), not by
                // repainting the wind-down box as a no-screen one.
                noScreen = PeriodKinds.isLayerKind(head.restrictiveKind),
                inactivity = head.isRestrictivePeriod && !PeriodKinds.isLayerKind(head.restrictiveKind),
                restrictiveKind = head.restrictiveKind,
                // PRD §8/§12: a hand-added period saved with an open ("∞") start reads as one in the hover
                // bubble, exactly like a derived band that nothing precedes.
                openStart = SchedulerDomain.isOpenPast(head.startEpochMillis),
                // § *Progressive Calculation*: asked of EVERY panel of the merged block, not of its head — a
                // block merges consecutive same-task panels, so one may straddle the front, and a run whose
                // length the front did not bound is unsettled as a whole.
                provisional = group.any { SchedulerDomain.isProvisionalPanel(it, definitiveFrontMillis) },
                categories =
                    if (group.all { it.categoryIds.isEmpty() }) emptyList()
                    else group.flatMap { it.categoryIds }.distinct().mapNotNull(categoryTitles::get),
            )
        }
    // The sleep windows render as their own labeled band behind the task blocks (drawn first). The caller has already
    // cut out of them the task blocks the user placed (`SchedulerDomain.giveWayToPlacedTasks`).
    val sleepRecords =
        // Its "No screen" hover line is the sleep kind's companion, named by the calendar over the band's own
        // span (`companionBubbleSections`) — not read off any evidence here.
        sleepPanels.map { sleepPanel ->
            CalendarRecord(
                title = sleepPanel.title,
                range = TaskTimeRange(sleepPanel.startEpochMillis, sleepPanel.endEpochMillis),
                entryId = sleepPanel.id,
                entryIds = listOf(sleepPanel.id),
                sleep = true,
                // PRD §8: a §17 sleep window is a restrictive period a repeating rule lays — orange.
                outline = SchedulerDomain.panelOutline(sleepPanel),
            )
        }
    return sleepRecords + beforeBedRecords + blockRecords + reminderRecords + sideRecords
}

/** What the edit window of the panel [entryId] says of its pattern's exceptions ([org.example.project.scheduler.domain.PatternExceptions]). */
private fun repeatExceptionsOf(
    state: SchedulerState,
    entryId: String?,
    timeZone: TimeZone,
): List<org.example.project.scheduler.domain.PatternExceptions.Entry> =
    org.example.project.scheduler.domain.PatternExceptions.ofPanel(state, entryId, timeZone)
