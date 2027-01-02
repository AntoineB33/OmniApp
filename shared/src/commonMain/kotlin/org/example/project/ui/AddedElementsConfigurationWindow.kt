package org.example.project.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onPlaced
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.coroutineScope
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.atStartOfDayIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.key
import org.example.project.scheduler.domain.CalendarLockDomain
import org.example.project.scheduler.domain.PeriodDrawing
import org.example.project.scheduler.ui.DrawingSwatch
import org.example.project.scheduler.ui.PeriodCombinationsSection
import org.example.project.scheduler.domain.CategoryRules
import org.example.project.scheduler.domain.RelativePriorityDomain
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.TaskPathsDomain
import org.example.project.scheduler.model.AlarmEntry
import org.example.project.scheduler.model.Category
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.CellListId
import org.example.project.scheduler.model.ChoreEntry
import org.example.project.scheduler.model.TimerEntry
import org.example.project.scheduler.domain.TimerDomain
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.platform.writeSystemClipboardText
import org.example.project.scheduler.state.defaultSubtreeIsEmpty
import org.example.project.scheduler.ui.LocalCalendarGoTo
import org.example.project.scheduler.ui.ScheduleUnitEditor
import org.example.project.scheduler.domain.FormulaCoherence
import org.example.project.scheduler.domain.RowProblem
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.domain.TimeTotals
import org.example.project.scheduler.domain.UserRules
import org.example.project.scheduler.domain.WindowGoals
import org.example.project.scheduler.domain.UserGoals
import org.example.project.scheduler.state.SchedulerState

/**
 * PRD §7 *Search*: the **Added elements configurations** window, opened from the Search window's top right
 * quarter. It is the Configuration Search window's twin for the Search window's **added elements**: where that
 * one lists every configuration of the search, this one lists every action on the added elements
 * ([SearchDomain.AddedAction]) — the general ones and one section per kind — with the same configuration section
 * above them: a bar that finds an action by name, the kind drop-down ([KindsDropDown]) and a button that keeps
 * only the kinds the added list holds. The actions act on the Search window's added list ([added]) at once.
 *
 * The bar is the **actions' filter** of the Search window it acts for ([SearchDomain.Config.actionQuery], user rule
 * 2026-10-01): it is that window's, so it narrows that window's top right quarter too. The kind drop-down and "only
 * the types in the added elements" are this window's own configuration ([own], a [SearchDomain.ConfigurationSearch],
 * local-only view state kept by `App` like the Configuration Search window's).
 */
@Composable
fun AddedElementsConfigurationWindow(
    state: SchedulerState,
    /** The Search window's added elements, resolved ([SearchDomain.resolve]) — what every action acts on. */
    added: List<SearchDomain.Result>,
    /** The configuration of the Search window the actions act for: its actions' filter and their fields. */
    config: SearchDomain.Config,
    onConfigChange: (SearchDomain.Config) -> Unit,
    own: SearchDomain.ConfigurationSearch,
    onOwnChange: (SearchDomain.ConfigurationSearch) -> Unit,
    onIntent: (SchedulerIntent) -> Unit,
    nowMillis: () -> Long,
    handlers: AddedActionHandlers,
    onOpenEach: (List<SearchDomain.Result>) -> Unit,
    onClear: (List<SearchDomain.Result>) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    initialOffset: Offset = Offset.Zero,
    initialSize: Size = Size.Zero,
    onGeometryChange: (Offset, Size) -> Unit = { _, _ -> },
    onRaise: () -> Unit = {},
) {
    val frame = rememberWindowFrameState(ADDED_CONFIGURATION_FRAME_ID, initialOffset, initialSize)
    val addedKinds = SearchDomain.actionKindsOf(added)
    val sections =
        SearchDomain.addedActions(config.actionQuery, own.kinds, addedKinds.takeIf { own.onlyResultKinds })

    // The calendar right-click the Search window came from, for the time fields drawn here ([RightClickTimeButton]).
    androidx.compose.runtime.CompositionLocalProvider(LocalCalendarClickMillis provides config.calendarClickMillis) {
    AppWindowFrame(
        title = "Added elements configurations",
        state = frame,
        onClose = onDismiss,
        sizeContext = org.example.project.scheduler.domain.ContextDomain.frameContextId("Added elements configurations"),
        modifier = modifier,
        onRaise = onRaise,
        onGeometryChange = onGeometryChange,
        claimsKeyboard = true,
        // docs/general/window_row.md: its content is rows of its Search window — what it searches, then the configurations (a Search
        // window of rows itself, as tall as the list shows).
        rows = listOf(
            org.example.project.ui.WindowRow("configuration", "Search a configuration") {
                CompactFields {
                    Column(
                        modifier = Modifier.fillMaxWidth().keepsWidthAbove(COMPACT_SECTION_MIN_WIDTH),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().fitsShownWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SearchBar(
                                config.actionQuery, { onConfigChange(config.copy(actionQuery = it)) }, "Search a configuration",
                                modifier = Modifier.weight(1f).leaveFocusOnOutsidePress(),
                            )
                            KindsDropDown("AddedElementsConfigurationWindow", kinds = own.kinds, onKindsChange = { onOwnChange(own.copy(kinds = it)) })
                            ResetButton(enabled = config.actionQuery.isNotEmpty() || own.kinds.isNotEmpty()) {
                                onConfigChange(config.copy(actionQuery = ""))
                                onOwnChange(own.copy(kinds = emptySet()))
                            }
                        }
                        ToggleChip(
                            text = "Only the types in the added elements",
                            on = own.onlyResultKinds,
                            onToggle = { onOwnChange(own.copy(onlyResultKinds = it)) },
                        )
                    }
                }
            },
            org.example.project.ui.WindowRow("configurations", "Configurations", fill = true) {
                CompactFields {
                    // User rule 2026-11-12: a Search window, its bar the one above ("Search a configuration").
                    AddedActionList(
                        state, sections, added, config, onConfigChange, handlers, onIntent, nowMillis, onOpenEach, onClear,
                        ownBar = false,
                        highlighted = config.actionQuery,
                        noneListed = "No configuration matches.",
                        modifier = Modifier.fillMaxWidth().weight(1f).keepsWidthAbove(COMPACT_SECTION_MIN_WIDTH),
                    )
                }
            },
        ),
    )
    }
}

/** The frame id of the Added elements configurations window — also its `FloatingWindow` name in `App`. */
const val ADDED_CONFIGURATION_FRAME_ID: String = "AddedConfig"

/**
 * What the actions that open or reach something need from `App` — never a second path to any of them. The task
 * ones are a task cell's right-click menu's own handlers ([org.example.project.scheduler.ui.TaskCellMenuActions]);
 * "go to calendar" is read off [org.example.project.scheduler.ui.LocalCalendarGoTo] like the menu's.
 *
 * [timerRun] and [reminderEditor] draw the given elements as the Alarms window and the reminder editor draw them —
 * embedded, the same component over the same callbacks (user rule 2026-10-01: the actions on the added elements
 * replaced each element's own window). [timerRun] is a timer's RUN alone: its countdown and the countdown in reverse.
 */
data class AddedActionHandlers(
    val onStartNow: (TaskId) -> Unit,
    val onEdit: (TaskId) -> Unit,
    val onGoToTaskTree: (TaskId) -> Unit,
    /** "Default sub-tree": its window, opened or brought to the front (user rule 2026-11-11). */
    val onOpenDefaultSubtree: () -> Unit = {},
    /** "Priority weights" / "Relative priority" (user rule 2026-11-20): a chain cell's percentage opens these windows, as the tree's does. */
    val onOpenWeightWindow: (CellListId) -> Unit = {},
    val onOpenRelativePriority: (CellId) -> Unit = {},
    val onDeepCopyCell: (CellId) -> Unit,
    /** A period's "Search its tasks": the Search window of its tasks' resilience ([SearchDomain.resilienceSearchConfig]). */
    val onOpenResilienceSearch: (String) -> Unit,
    /** A creation row's "Search every element of the kind": the Search window on that kind ([SearchDomain.kindSearchConfig]). */
    val onOpenKindSearch: (SearchDomain.Kind) -> Unit,
    /**
     * The run of each timer or chrono of [subjects] — the Alarms window's own row, its run alone. [compact]: each on ONE
     * row — a timer's countdown, buttons, Elapsed and when it ends side by side; a chrono's title, count and buttons.
     */
    val timerRun: @Composable (subjects: Set<AlarmWindowSubject>, compact: Boolean) -> Unit,
    /** User 2026-12-09: one line of each timer's run alone ([RunPart]) — a row of its own under "Run". */
    val timerRunPart: @Composable (subjects: Set<AlarmWindowSubject>, part: RunPart) -> Unit = { _, _ -> },
    val reminderEditor: @Composable (Set<String>) -> Unit,
    /**
     * "New": one element of the kind, made the way its "creation" row makes it (`App.createElement`). It joins this
     * window's added elements, its actions shown (user rule 2026-11-01, every kind).
     */
    val onCreate: (SearchDomain.Kind) -> Unit,
    /** "Duplicate": these intents ([SearchDomain.duplicateIntents]) dispatched; the keys of the kind's elements they made. */
    val onDuplicate: (List<SchedulerIntent>, SearchDomain.Kind) -> List<String>,
    /** "Add to the calendar": these drafts saved as the calendar's element window saves its own. */
    val onPlaceOnCalendar: (List<org.example.project.scheduler.domain.CalendarElements.Draft>) -> Unit,
    /** The workplace setups being applied: `App`'s, shared with a double-click on their rows. */
    val workplaceRuns: WorkplaceRuns = WorkplaceRuns(),
    /** "Constrained in": the constraint picker over these reminders (by id) at once; what it saves, all of them get. */
    val onEditReminderConstraint: (List<String>) -> Unit = {},
    /** "Blocks on the calendar": the Search window of these elements' (by key) blocks ([SearchDomain.blocksSearchConfig]). */
    val onOpenBlocksSearch: (List<String>) -> Unit = {},
    /** "Drag on the calendar": the press took hold of blocks — the calendar comes to the front and takes the focus. */
    val onDragOnCalendar: () -> Unit = {},
    /**
     * The Notifications switch's write ([SearchDomain.AddedAction.NotificationsSwitch]): through the ENGINE, which
     * also withdraws what the OS is still showing — never a plain intent (`SchedulerEngine.setNotificationsEnabled`).
     */
    val onSetNotificationsEnabled: (Boolean) -> Unit = {},
    /** The scheduler engine's runs, for the history units' "Information" (they are the view model's, kept in memory). */
    val schedulerRuns: () -> List<org.example.project.scheduler.state.SchedulerRunEntry> = { emptyList() },
    /**
     * User rule 2026-10-12, the chords mapped to a window ([WindowShortcuts]) — the device's, so `App`'s to hold and
     * to write: the mappings, the windows one can name (frame id to the name it goes by), a mapping changed, and
     * mappings deleted (by id).
     */
    val windowShortcuts: () -> List<WindowShortcut> = { emptyList() },
    val shortcutWindows: () -> List<Pair<String, String>> = { emptyList() },
    val onWindowShortcutChange: (WindowShortcut) -> Unit = {},
    val onDeleteWindowShortcuts: (List<String>) -> Unit = {},
    /** "Calendar" on notifications: a calendar window showing these (by id) as chips ([org.example.project.scheduler.domain.CalendarNotifications]). */
    val onOpenNotificationsCalendar: (List<String>) -> Unit = {},
    /**
     * The Claude Code logs as last read (`App` reads them), what their entries' actions show
     * ([SearchDomain.CLAUDE_ENTRY_ACTIONS]); the directory they are read from set, and read again.
     */
    val claudeLogs: () -> org.example.project.claudelogs.ClaudeLogCatalog = { org.example.project.claudelogs.ClaudeLogCatalog.EMPTY },
    /** User rule 2026-11-13: every Search window open or saved, by id ([SearchDomain.AddedAction.ConfigurationStates]). */
    val searchWindows: () -> List<SearchDomain.SearchWindowState> = { emptyList() },
    /** User rule 2026-11-25: a Search window opened on [SearchDomain.Config] (a context row's, "State in each context"). */
    val onOpenSearch: (SearchDomain.Config) -> Unit = {},
    val onSetClaudeLogsDirectory: (String) -> Unit = {},
    val onRefreshClaudeLogs: () -> Unit = {},
    /** How loud Claude Code's own sounds are, null where nothing here sets it, and the change. */
    val claudeSoundsVolume: () -> Double? = { null },
    val onSetClaudeSoundsVolume: (Double) -> Unit = {},
    /**
     * User rule 2026-10-18: "New" pressed in the group of ONE element of the kind ([from]) — what the default
     * configuration's "the day / the time of the one it is made from" reads ([org.example.project.scheduler.domain.NewElementTimes]).
     * Null: pressed anywhere else, which is [onCreate].
     */
    val onCreateFrom: (SearchDomain.Kind, SearchDomain.Result?) -> Unit = { kind, _ -> onCreate(kind) },
) {
    /**
     * These handlers, each one that opens a Search window run inside [around] (user rule 2026-10-18): what a Search
     * window is handed, so `App` knows which window an action ("New", "Search every element of the kind", "Blocks on the
     * calendar", "Search its tasks", "Edit") was pressed in and links the window it opens to it. The lateral menu's
     * items keep the plain ones: nothing they open is any Search window's.
     */
    fun askedThrough(around: (() -> Unit) -> Unit): AddedActionHandlers =
        copy(
            onEdit = { around { onEdit(it) } },
            onCreate = { around { onCreate(it) } },
            onCreateFrom = { kind, from -> around { onCreateFrom(kind, from) } },
            onOpenResilienceSearch = { around { onOpenResilienceSearch(it) } },
            onOpenKindSearch = { around { onOpenKindSearch(it) } },
            onOpenBlocksSearch = { around { onOpenBlocksSearch(it) } },
        )
}

/**
 * The Search window's top right quarter: the actions on every added element, for the kinds the list holds, narrowed
 * by the window's actions' filter ([SearchDomain.Config.actionQuery]) — the window of them all is a button away, as the
 * Configuration Search window is from the search.
 */
@Composable
internal fun AddedActionsSection(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    config: SearchDomain.Config,
    onConfigChange: (SearchDomain.Config) -> Unit,
    handlers: AddedActionHandlers,
    onIntent: (SchedulerIntent) -> Unit,
    nowMillis: () -> Long,
    onOpenEach: (List<SearchDomain.Result>) -> Unit,
    onClear: (List<SearchDomain.Result>) -> Unit,
    /** Whether the section is retracted to its head, and its arrow's press ([SectionArrow], user rule 2026-10-04). */
    collapsed: Boolean = false,
    onToggleCollapsed: () -> Unit = {},
    /** User 2026-12-20: its head — title, count, fold arrow — shown ([SearchSplits.sectionHeadsRemoved]); hidden, its line's drag opens it. */
    headShown: Boolean = true,
    /**
     * The group to scroll to ([SearchDomain.ActionGroup.id]) and the count of the request, so that asking twice for
     * the same group scrolls twice — the added elements' "show only its actions" (user rule 2026-10-13).
     */
    reveal: Pair<String, Int>? = null,
    /** User rule 2026-11-06: what stands at the right of the section's bar — the arrow to every search configuration. */
    configurationArrow: @Composable () -> Unit = {},
    /** What is selected in it, held by the window it is a section of ([SectionSelection]). */
    section: SectionSelection? = null,
    modifier: Modifier = Modifier,
    /** The room between the section's edges and what it shows — inside the area whose scroll it takes. */
    contentPadding: androidx.compose.foundation.layout.PaddingValues = androidx.compose.foundation.layout.PaddingValues(),
) {
    // User rule 2026-11-26: how many actions it lists, as the added elements' title says theirs ([AddedActionList] counts
    // them; a group of elements is no action).
    var listedActions by remember { androidx.compose.runtime.mutableIntStateOf(0) }  // its root rows ([AddedActionList])
    CompactFields {
    Column(modifier.padding(contentPadding), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // No "All configurations" button (removed 2026-10-04): every action is listed right here.
        if (headShown) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().semantics { this[GeneralMdMarks.Head] = Unit }) {
            SectionArrow(collapsed, onToggleCollapsed)
            Text(
                text = "Actions on the added elements" + if (added.isEmpty() || listedActions == 0) "" else "  ·  $listedActions",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f).togglesSection(onToggleCollapsed),
            )
        }
        if (collapsed) return@Column
        // A row above the list stands in line with the list's own rows, whose Search window leaves this around them.
        val inLine = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp)
        // The filter is set in the configurations window; said here, with its way off, so a quarter showing one
        // action is never a mystery.
        if (config.actionQuery.isNotBlank()) {
            // A row of the section (docs/general/window_row.md: *"The UI of the app is composed of rows … and windows"*).
            LoneRow("action filter") { asRow -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = inLine.then(asRow)) {
                // The way off first: it is the part a narrow section must keep in view.
                FrameButton("Show all") { onConfigChange(config.copy(actionQuery = "")) }
                NoteText("Only the actions matching “${config.actionQuery.trim()}”")
            } }
        }
        if (added.isEmpty()) {
            LoneRow("nothing added") { asRow -> NoteText("Nothing is added yet: the actions act on every added element at once.", modifier = inLine.then(asRow)) }
            return@Column
        }
        val sections =
            SearchDomain.actionsOver(
                state,
                SearchDomain.actionsFor(
                    SearchDomain.addedActions(
                        config.actionQuery, SearchDomain.Kind.entries.toSet(), SearchDomain.actionKindsOf(added),
                    ),
                    added,
                ),
            )
        // User rule 2026-11-12: the section IS a Search window — its search section alone, its bar the section's
        // ("Search an action", which sorts or filters, [SearchDomain.Config.actionSearchSortsOnly]), its arrow the section's
        // configurations; typing brings its list back to the top, as in any Search window.
        AddedActionList(
            state, sections, added, config, onConfigChange, handlers, onIntent, nowMillis, onOpenEach, onClear,
            ownBar = true,
            highlighted = config.actionSearch,
            noneListed = "No action matches.",
            reveal = reveal,
            section = section,
            onListed = { listedActions = it },
            // Anomaly 2026-11-15 (*"shift+scrolls, so it horizontally scrolls, but not enough to show the scrollbar"*): no
            // cut of its own around the list. The Search window it is cuts its list itself, and scrolls that cut
            // sideways ([SideCut]); a second cut here hid the rest, the scrollbar included, out of the scroll's reach.
            // In a pop-up it is as tall as its rows ([LocalFitsItsList]).
            modifier = Modifier.fillMaxWidth().weight(1f, fill = !LocalFitsItsList.current),
        )
    }
    }
}

/**
 * User rule 2026-11-12: *"The action section is a Search window (hiding its header and its own action and added elements
 * list sections)."* **The actions, as the Search window lists them**, one drawing for the quarter and for the window of them
 * all: the real [SearchWindow], its search section alone, its rows the section's ([SearchDomain.actionListRows]: each group
 * a row whose children are its actions, every row closed by default) — result rows like any other, each opened by its
 * arrow, an open action's controls under it ([AddedActionEditor]). A lazy list, so a keystroke over hundreds of long log
 * entries lays out the rows on screen alone (measured 2026-11-02: 2 s as a plain column).
 *
 * [ownBar]: its bar is the section's ("Search an action", [SearchDomain.Config.actionSearch]); else the caller has one (the
 * window of them all's "Search a configuration") and [highlighted] is what it holds. The configurations arrow of the bar
 * edits the section's own: grouped or not, expanded, the bar sorting or filtering.
 */
@Composable
private fun AddedActionList(
    accountState: SchedulerState,
    sections: List<Pair<SearchDomain.Kind?, List<SearchDomain.AddedAction>>>,
    listedAdded: List<SearchDomain.Result>,
    config: SearchDomain.Config,
    onConfigChange: (SearchDomain.Config) -> Unit,
    handlers: AddedActionHandlers,
    accountIntent: (SchedulerIntent) -> Unit,
    nowMillis: () -> Long,
    onOpenEach: (List<SearchDomain.Result>) -> Unit,
    onClear: (List<SearchDomain.Result>) -> Unit,
    ownBar: Boolean,
    /** What the bar over the list holds, highlighted in it (user rule 2026-11-02, [HighlightsSearch]). */
    highlighted: String,
    /** Said in place of the rows where no action is listed. */
    noneListed: String,
    modifier: Modifier = Modifier,
    /** The group the list is to start at ([AddedActionsSection]'s). */
    reveal: Pair<String, Int>? = null,
    /** Told how many actions the list holds (user rule 2026-11-26: the section's title says it). */
    onListed: ((Int) -> Unit)? = null,
    /** What is selected in it ([AddedActionsSection]'s); null: its Search window holds its own. */
    section: SectionSelection? = null,
) {
    // User 2026-12-16 (*"even the default value has a default value and so on…"*): a "New …" row of a level past the first
    // is shown and edited as level 1's, through the same actions — the account read with that level in level 1's fields,
    // and what they write turned into that level's ([org.example.project.scheduler.domain.DefaultLevels]). One funnel.
    val levels = remember(listedAdded) { org.example.project.scheduler.domain.DefaultLevels.levelsOf(listedAdded) }
    // docs/general/window_row.md § user edit errors: a change made from a row of the section and refused is drawn as made, until
    // that row is hidden ([EditRefusals]); every change is still worked out on the account ([held]).
    val refusals = LocalEditRefusals.current
    val refusalSurface = remember { Any() }
    if (refusals != null) androidx.compose.runtime.DisposableEffect(refusals) { onDispose { refusals.surfaceGone(refusalSurface) } }
    val held = if (levels.isEmpty()) accountState else remember(accountState, levels) { org.example.project.scheduler.domain.DefaultLevels.stateAt(accountState, levels) }
    if (refusals?.stale(refusalSurface, held) == true) androidx.compose.runtime.SideEffect { refusals.surfaceGone(refusalSurface) }
    val state = refusals?.displayed(refusalSurface, held) ?: held
    // Its rows keep their ids: a level's "New …" row reads the shifted fields as level 1's, and its own values by its key.
    val added = listedAdded
    val latestAccount by rememberUpdatedState(accountState)
    val sendIntent: (SchedulerIntent) -> Unit =
        if (levels.isEmpty()) accountIntent
        else remember(levels, accountIntent) { { i: SchedulerIntent -> accountIntent(org.example.project.scheduler.domain.DefaultLevels.atLevel(latestAccount, levels, i)) } }
    // What a row [under] P changes, P being the row its controls stand under: an action's row, or a row an action lists.
    // One the list does not show (what it draws is drawn by a row above it) leaves P to the nearest row above that it shows.
    val rowsRef = remember { arrayOf<List<SearchDomain.ActionListRow>>(emptyList()) }
    fun changeUnder(under: String, change: () -> Unit) {
        var p = under
        while (p.isNotEmpty() && rowsRef[0].none { it.id == p }) p = p.substringBeforeLast('/', "")
        if (refusals == null || p.isEmpty()) change() else refusals.from("$under/body", refusalSurface, parentOf = { p }, change = change)
    }
    // Several intents of one command are ONE change: a refusal of the first stands, the rest made or not.
    fun send(p: String, intents: List<SchedulerIntent>) { if (intents.isNotEmpty()) changeUnder(p) { intents.forEach(sendIntent) } }
    val onIntent: (SchedulerIntent) -> Unit = sendIntent
    // User rule 2026-10-10: the groups from the widest reach to the narrowest — every element, each kind holding
    // several, then each element's own ([SearchDomain.actionGroups]). A group's actions act on ITS elements.
    // User rule 2026-11-12: the bar sorts and hides nothing ([SearchDomain.Config.actionSearchSortsOnly]), else filters.
    // User 2026-12-05: made once, where "Actions of the elements added in window" reads them ([SearchDomain.ActionsSource]):
    // the section's Search window lists them through its own search, never as rows handed to it.
    // User 2026-12-16 (*"If timer A and B suddenly share the same minute count but not timer C … this group is created"*):
    // the groups of elements sharing a value read in [state] ([SearchDomain.ActionsSource]'s `values`). A running
    // countdown's minutes change as time passes: while one of the added timers runs, the groups are read again each
    // second (display-only, as the timer window's countdown; nothing written, nothing asked).
    val running = state.timers.any { t -> t.running && added.any { (it as? SearchDomain.ItemResult)?.id == t.id && it.kind == SearchDomain.Kind.Timer } }
    var second by remember { mutableStateOf(0L) }
    LaunchedEffect(running) {
        while (running) {
            val now = nowMillis()
            kotlinx.coroutines.delay(1_000L - (now % 1_000L + 1_000L) % 1_000L + 20L)
            second = nowMillis() / 1_000L
        }
    }
    @Suppress("UNUSED_EXPRESSION") second // read here: a new second recomposes the list, its groups read again
    val base = run {
        SearchDomain.ActionsSource(added, config, sections, handlers.claudeLogs(), values = state, laidOut = accountState.contextDefaults)
    }
    val groups = base.groups
    val listed = SearchDomain.listedGroupIds(groups)
    val baseRows = base.baseRows
    // User rule 2026-11-26 (*"there should be three rows, each with two children … when it can be rows it must be rows"*):
    // an open "Contexts and states" lists its pairs as rows under it, each with its "context" and "states" rows
    // ([contextPairRows]) — of the actions of the section this one is the actions section OF.
    // User rule 2026-11-26 (*"when it can be rows it must be rows"*): an open action of [SUB_ROW_ACTIONS] lists rows under
    // it ([SubRowSpec]) — "Contexts and states" those of the section this one is the actions section OF.
    val outerHost = LocalActionSectionHost.current
    var closedParts by remember { mutableStateOf(emptySet<String>()) }
    val subContents = HashMap<String, @Composable () -> Unit>()
    // User 2026-12-01: what a row under an action draws before its name — a weight-table row's task colour.
    val subLeadings = HashMap<String, @Composable () -> Unit>()
    // User 2026-12-09: what a row draws at its end — a pair's bin, the + of a row listing pairs.
    val subTrailings = HashMap<String, @Composable () -> Unit>()
    // User 2026-12-16: what a row under an action adds to its right-click menu ([SubRowSpec.menu]).
    val subMenus = HashMap<String, List<MenuAction>>()
    val addPair = HashMap<String, () -> Unit>()
    val subSpecs = HashMap<String, List<SubRowSpec>>()
    // User 2026-12-12: what is wrong with each row, whatever found it - the row is then red ([RowProblem], the one shape).
    val problems = HashMap<String, List<RowProblem>>()
    fun red(rowId: String, problem: RowProblem) { problems[rowId] = problems[rowId].orEmpty() + problem }
    // Anomaly 2026-11-27: a "Contexts and states" row's menu creates a pair — no pair without contexts is listed.
    val rowMenus = HashMap<String, List<MenuAction>>()
    // A change made by a row under [p] ([changeUnder]).
    val rawIntent = { p: String, members: List<SearchDomain.Result> ->
        { intent: SchedulerIntent -> send(p, SearchDomain.addedIntents(held, members, SearchDomain.AddedCommand.Raw(intent), nowMillis())) }
    }
    // This section as its own rows' pairs see it ([ownHost], made from [editor] below): read by the editor as it draws.
    val ownHostRef = arrayOfNulls<ActionSectionHost>(1)
    // The right-click rows of an action row, by its id: read by its controls as they draw, set once the rows are known (below).
    val othersRef = arrayOfNulls<(String) -> List<MenuAction>>(1)
    // The default value's rows of an action row (below), first among its right-click rows.
    val defaultRowsRef = arrayOfNulls<(SearchDomain.ActionListRow) -> List<MenuAction>>(1)
    // One action over some of its elements, as the section shows it — and what a row under an action draws ([SubRowSpec]).
    val editor: @Composable (SearchDomain.ActionListRow, List<SearchDomain.Result>, String) -> Unit = { row, members, rowId ->
        val action = row.action
        val subContent = if (row.sub != null) subContents[row.id] else null
        if (subContent != null) {
            subContent()
        } else if (action != null) {
            // Every action goes through the app's own intents ([SearchDomain.addedIntents]), over its group's elements.
            val run = { command: SearchDomain.AddedCommand -> send(rowId, SearchDomain.addedIntents(held, members, command, nowMillis())) }
            // User rule 2026-11-21: its fields' windows are called by this group's elements — another set, another caller,
            // whose windows open with no added element of this one's ([LocalFieldCaller]).
            // User 2026-12-10: a chrono's run holds a start and a reset button, each with its B in a pop-up ([RunButtonB]).
            val host = ownHostRef[0]
            val runB: (@Composable (RunButton, @Composable () -> Unit) -> Unit)? =
                if (action == SearchDomain.AddedAction.ChronoRun && host != null && row.sub == null) { b, button ->
                    RunButtonB(b, host, row, action, SearchDomain.Kind.Chrono, members.map(SearchDomain::keyOf), onIntent, nowMillis, button)
                } else LocalRunButtonB.current
            androidx.compose.runtime.CompositionLocalProvider(
                LocalFieldCaller provides SearchDomain.fieldCallerOf(members.map(SearchDomain::keyOf)),
                LocalRunButtonB provides runB,
                // User 2026-12-16: every input among the row's own controls offers the row's right-click rows.
                LocalOthersRows provides { value -> if (rowId == row.id && (value == null || value == action)) othersRef[0]?.invoke(row.id).orEmpty() else emptyList() },
            ) {
                AddedActionEditor(
                    state, action, members, config, onConfigChange, handlers, run, nowMillis,
                    onOpenEach = { onOpenEach(members) }, onClear = { onClear(members) }, titled = false, rowId = rowId,
                )
            }
        }
    }
    // User rule 2026-12-09: an action row whose value is read off each element carries the "every value" button
    // ([SearchDomain.hasValuePairs]); pressed, the action's pairs — those of "Contexts and states", every element of its
    // kind gathered by the value it holds — are listed under the row, the pair holding the row's own elements first. The
    // same pairs, fields and writes ([rememberContextPairs], [contextPairSpecs]): one funnel. Shown or not is view state.
    var shownValues by remember { mutableStateOf(emptySet<String>()) }
    val valueRows = HashSet<String>()
    for (row in baseRows) {
        val action = row.action ?: continue
        // User 2026-12-10: a chrono's run holds two buttons, each with its B in a pop-up ([RunButtonB]), never one at the row's end.
        if (row.sub == null && action !in SUB_ROW_ACTIONS && action != SearchDomain.AddedAction.ChronoRun &&
            SearchDomain.hasValuePairs(state, action, row.group.members)) valueRows += row.id
    }
    // This section as the pairs of one of its own rows see it: a pair's "states" row is drawn by this section's editor.
    val ownHost = ActionSectionHost(state, emptyMap(), editor, outerHost)
    ownHostRef[0] = ownHost
    // User rule 2026-12-10 (*"If the user wants to do an action for several elements at once, but it is not a value, a button
    // B will show a single element selector as a child of the action row"*; *"the value changer applies to all the rows
    // selected"*): an action row that does something ([SearchDomain.hasElementSelector]) carries B; shown, its "elements" row
    // under it holds the elements the row's own control then acts on — the row's own first, chosen in the selector's pop-up
    // window's added elements. One of another kind turns the row red, said why, and the row does nothing
    // ([SearchDomain.selectorProblem]). View state, as the pairs shown.
    var shownSelectors by remember { mutableStateOf(emptySet<String>()) }
    var selections by remember { mutableStateOf(emptyMap<String, List<String>>()) }
    val selectorRows = HashSet<String>()
    val actingMembers = HashMap<String, List<SearchDomain.Result>>()
    val blocked = HashSet<String>()
    for (row in baseRows) {
        val action = row.action ?: continue
        if (row.sub != null || action in SUB_ROW_ACTIONS || row.id in valueRows || !SearchDomain.hasElementSelector(action)) continue
        selectorRows += row.id
        if (!row.open || row.id !in shownSelectors) continue
        val keys = selections[row.id] ?: row.group.members.map(SearchDomain::keyOf)
        val chosen = SearchDomain.resolve(state, keys, { emptyMap() })
        val rowIdHere = row.id
        val problem = SearchDomain.selectorProblem(action, chosen)
            ?.let { p -> p.withFix(RowProblem.TAKE_THEM_OUT) { selections = selections + (rowIdHere to keys.filter { it !in p.keys }) } }
        if (problem != null) {
            red(row.id, problem)
            blocked += row.id
        } else actingMembers[row.id] = chosen
        val rowId = row.id
        subSpecs[row.id] = listOf(
            SubRowSpec(
                "elements", SearchDomain.SELECTOR_ROW_TITLE, ids = keys,
                content = { ElementSelectorField(state, action.section, keys, { next -> selections = selections + (rowId to next) }, "$rowId/elements") },
            ),
        )
    }
    for (row in baseRows) {
        val action = row.action ?: continue
        if (!row.open || row.id !in valueRows || row.id !in shownValues) continue
        androidx.compose.runtime.key(row.id) {
            val model = rememberContextPairs(ownHost, row, action, first = row.group.members.mapTo(HashSet(), SearchDomain::keyOf)) { writes ->
                send(row.id, writes.flatMap { w -> SearchDomain.addedIntents(held, w.to, w.command, nowMillis()) })
            }
            model.problem()?.let { red(row.id, it) }
            rowMenus[row.id] = listOf(MenuAction(SearchDomain.NEW_PAIR_MENU_LABEL, id = NEW_PAIR_MENU_ID) { model.setPairs(SearchDomain.withNewPair(model.pairs)) })
            addPair[row.id] = { model.setPairs(SearchDomain.withNewPair(model.pairs)) }
            subSpecs[row.id] = contextPairSpecs(model)
        }
    }
    for (row in baseRows) {
        val action = row.action
        if (!row.open || action !in SUB_ROW_ACTIONS) continue
        val members = row.group.members
        androidx.compose.runtime.key(row.id) {
            subSpecs[row.id] = when (action) {
                SearchDomain.AddedAction.ActionContexts -> members.flatMap { item ->
                    val outerRow = (item as? SearchDomain.ItemResult)?.takeIf { it.kind == SearchDomain.Kind.Action }?.let { outerHost?.rows?.get(it.id) }
                    val outerAction = outerRow?.action
                    if (outerHost == null || outerRow == null || outerAction == null) emptyList()
                    else androidx.compose.runtime.key(item.name) {
                        val model = rememberContextPairs(outerHost, outerRow, outerAction) { writes ->
                            send(row.id, writes.flatMap { w -> SearchDomain.addedIntents(held, w.to, w.command, nowMillis()) })
                        }
                        model.problem()?.let { red(row.id, if (members.size > 1) it.copy(warning = item.name + ": " + it.warning) else it) }
                        rowMenus[row.id] = rowMenus[row.id].orEmpty() + MenuAction(
                            if (members.size > 1) SearchDomain.NEW_PAIR_MENU_LABEL + " of " + item.name else SearchDomain.NEW_PAIR_MENU_LABEL,
                            id = NEW_PAIR_MENU_ID,
                        ) { model.setPairs(SearchDomain.withNewPair(model.pairs)) }
                        val add = { model.setPairs(SearchDomain.withNewPair(model.pairs)) }
                        if (members.size == 1) addPair[row.id] = add
                        headed(item.name, members.size, contextPairSpecs(model), add)
                    }
                }
                // User 2026-12-09 (*"Under the 'run' row, the row is on 3 lines when it could be 3 rows instead. And at the
                // right of each row, a button to show all pairs of element-value"*): each timer's run as three rows — its
                // countdown and buttons, Elapsed, when it ends — each with the button (user 2026-12-10: Elapsed too — given by moving the countdown).
                SearchDomain.AddedAction.TimerRun -> {
                    val timers = members.filter { it.kind == SearchDomain.Kind.Timer }
                    val writes = { pairs: List<SearchDomain.StateWrite> ->
                        pairs.forEach { w -> SearchDomain.addedIntents(state, w.to, w.command, nowMillis()).forEach(onIntent) }
                    }
                    // User 2026-12-16 (*"right-clicking the minute field of the countdown row … shows a row that when clicked shows
                    // element-value pairs"*): a countdown row whose fields are each a value ([SearchDomain.countdownActionOf]) —
                    // a field's right-click has its "every element's value" ([LocalOthersRows]); clicked, the pairs of that
                    // field's value are listed under the row, those of [firstKeys] first; one field's at a time.
                    @Composable
                    fun countdownRow(rowKey: String, title: String, shownKey: String, firstKeys: List<String>, draw: @Composable () -> Unit): SubRowSpec {
                        val field = org.example.project.scheduler.domain.TimerDomain.TimerField.entries.firstOrNull { "$shownKey|${it.name}" in shownValues }
                        val value = field?.let(SearchDomain::countdownActionOf)
                        val model = if (value != null) {
                            androidx.compose.runtime.key(value) { rememberContextPairs(ownHost, row.copy(action = value), value, first = firstKeys.toSet(), write = writes) }
                        } else null
                        val rowsOf = { action: SearchDomain.AddedAction? ->
                            SearchDomain.countdownFieldOf(action ?: SearchDomain.AddedAction.TimerRun)?.let { f ->
                                val k = "$shownKey|${f.name}"
                                val shown = k in shownValues
                                listOf(everyValueRow(shown) {
                                    shownValues = if (shown) shownValues - k else shownValues.filterNotTo(HashSet()) { it.startsWith("$shownKey|") } + k
                                })
                            }.orEmpty()
                        }
                        return SubRowSpec(
                            rowKey, title,
                            // User 2026-12-10 (*"If a row has several B buttons, for example the countdown row of a timer which
                            // can have a resume and a reset button, the rows don't appear as children of the row, but in a
                            // pop-up window"*): its start's and its reset's B are their right-click rows ([RunButtonB]).
                            content = {
                                androidx.compose.runtime.CompositionLocalProvider(
                                    LocalRunButtonB provides { b, button ->
                                        RunButtonB(b, ownHost, row, SearchDomain.AddedAction.TimerRun, SearchDomain.Kind.Timer, firstKeys, onIntent, nowMillis, button)
                                    },
                                    LocalOthersRows provides rowsOf,
                                ) { draw() }
                            },
                            children = model?.let(::contextPairSpecs).orEmpty(),
                            trailing = model?.let { m -> { NewPairButton { m.setPairs(SearchDomain.withNewPair(m.pairs)) } } },
                            problem = model?.problem(),
                            inlineWithRows = true,
                        )
                    }
                    val perTimer = timers.flatMap { timer ->
                        val tKey = SearchDomain.keyOf(timer)
                        val subject = setOf(AlarmWindowSubject((timer as SearchDomain.ItemResult).id, AlarmWindowSubject.Kind.Timer))
                        androidx.compose.runtime.key(tKey) {
                            // One row of the run; [value]: the action its pairs read and give.
                            @Composable
                            fun part(part: RunPart, value: SearchDomain.AddedAction): SubRowSpec = androidx.compose.runtime.key(part) {
                                val shownKey = row.id + "|" + tKey + "|" + part.name
                                val shown = shownKey in shownValues
                                val model = if (shown) rememberContextPairs(ownHost, row.copy(action = value), value, first = setOf(tKey), write = writes) else null
                                val add = model?.let { m -> { m.setPairs(SearchDomain.withNewPair(m.pairs)) } }
                                SubRowSpec(
                                    part.name.lowercase(), part.label,
                                    // Its own field's right-click: this row's value, not the run's ([LocalOthersRows]).
                                    content = {
                                        androidx.compose.runtime.CompositionLocalProvider(LocalOthersRows provides { listOf(everyValueRow(shown) { shownValues = if (shown) shownValues - shownKey else shownValues + shownKey }) }) {
                                            handlers.timerRunPart(subject, part)
                                        }
                                    },
                                    children = model?.let(::contextPairSpecs).orEmpty(),
                                    trailing = add?.let { { NewPairButton(it) } },
                                    // User 2026-12-16: "every element's value" is a row of the row's right-click menu.
                                    menu = listOf(everyValueRow(shown) { shownValues = if (shown) shownValues - shownKey else shownValues + shownKey }),
                                    problem = model?.problem(),
                                    inlineWithRows = true,
                                )
                            }
                            headed(
                                timer.name, timers.size,
                                listOf(
                                    countdownRow("countdown", RunPart.Countdown.label, row.id + "|" + tKey + "|" + RunPart.Countdown.name, listOf(tKey)) {
                                        handlers.timerRunPart(subject, RunPart.Countdown)
                                    },
                                    part(RunPart.Elapsed, SearchDomain.AddedAction.TimerElapsed),
                                    part(RunPart.Ends, SearchDomain.AddedAction.TimerEnds),
                                ),
                            )
                        }
                    }
                    // User 2026-12-16 (*"in the group that involves the three timers, if one of the timers has a different minute
                    // count, the minute field is empty there"*): several, ONE countdown over them all first ([GroupCountdown]) —
                    // each field their shared value or empty, acting on them all, its start/pause and reset too.
                    val all = if (timers.size < 2) emptyList() else {
                        val entries = timers.mapNotNull { t -> state.timers.firstOrNull { it.id == (t as SearchDomain.ItemResult).id } }
                        listOf(
                            countdownRow("all", "Every timer", row.id + "|all", timers.map(SearchDomain::keyOf)) {
                                GroupCountdown(
                                    entries, nowMillis,
                                    write = onIntent,
                                    run = { command -> SearchDomain.addedIntents(state, timers, command, nowMillis()).forEach(onIntent) },
                                )
                            },
                        )
                    }
                    all + perTimer
                }
                // User 2026-12-12: "Open or remove from the list" lists a row per command, each its button on it.
                SearchDomain.AddedAction.OpenEach -> listOf(
                    SubRowSpec("open", if (members.size == 1) "Its window" else "Their windows", content = {
                        FrameButton(if (members.size == 1) "Open" else "Open all", enabled = members.isNotEmpty()) { onOpenEach(members) }
                    }),
                    SubRowSpec("remove", "The added elements", content = {
                        FrameButton("Remove from list", enabled = members.isNotEmpty()) { onClear(members) }
                    }),
                )
                SearchDomain.AddedAction.ConfigurationContextStates ->
                    configurationContextStateRows(state, members, rawIntent(row.id, members), handlers.onOpenSearch, handlers.claudeLogs())
                SearchDomain.AddedAction.ElementPresses -> elementPressRows(state, members, handlers.onOpenSearch, onIntent)
                SearchDomain.AddedAction.ElementCallers -> elementCallerRows(state, members, rawIntent(row.id, members), nowMillis)
                SearchDomain.AddedAction.OptionPresences -> optionPresenceRows(state, members, rawIntent(row.id, members), handlers.onOpenSearch)
                // User rule 2026-12-01 (*"when it can be rows it must be rows"*): the weight table of each sub-list, as rows.
                SearchDomain.AddedAction.TaskPriorityWeights ->
                    org.example.project.scheduler.ui.priorityWeightSubRows(state, SearchDomain.addedTaskIds(state, members)) { under -> rawIntent(if (under == null) row.id else row.id + "/sub/" + under, members) }
                else -> emptyList()
            }
        }
    }
    // The goals of the group's tasks, incoherent: their action's row is red, open or not ([FormulaCoherence]).
    for (row in baseRows) {
        val target = when (row.action.takeIf { row.sub == null }) {
            SearchDomain.AddedAction.TaskPresenceFormula -> org.example.project.scheduler.domain.EvolutionTarget.Presence
            SearchDomain.AddedAction.TaskMinimumFormula -> org.example.project.scheduler.domain.EvolutionTarget.Minimum
            else -> continue
        }
        FormulaCoherence.problemsOf(state, target, SearchDomain.addedTaskIds(state, row.group.members))
            .forEach { red(row.id, FormulaCoherence.rowProblem(state, it)) }
    }
    // What an open action lists under it, and what is wrong with a row: drawn by the section, laid in the source's rows.
    val source = base.decorated { all ->
        all.flatMap { row -> listOf(problems[row.id]?.let { row.copy(problem = RowProblem.of(it)) } ?: row) +
            // User 2026-12-13: every open action's controls are a child row of it ([SearchDomain.SubRow.body]), the rest after.
            (if (!row.open || row.sub != null || row.action == null || row.action in SUB_ROW_ACTIONS) emptyList()
            else listOf(bodyRowOf(row, subContents) {
                // User 2026-12-10: a row whose B is shown acts on its selector's elements; red, on none.
                if (row.id in blocked) NoteText("Nothing is done while this row is red.")
                else editor(row, actingMembers[row.id] ?: row.group.members, row.id)
            })) + subSpecs[row.id]?.let { subRowsOf(row, it, closedParts, subContents, subLeadings, subTrailings, subMenus) }.orEmpty() }
            // docs/general/window_row.md § user edit errors: P of a refused change is red, whichever row of the list it is.
            .let { listed ->
                if (refusals == null || refusals.shown?.parentSurface !== refusalSurface) listed
                else listed.map { row -> refusals.problemOf(row.id, refusalSurface)?.let { p -> row.copy(problem = RowProblem.of(listOfNotNull(row.problem, p))) } ?: row }
            }
    }
    val rows = source.rows
    rowsRef[0] = rows
    // A, under P, is hidden once P is closed or gone.
    val refusedUnder = refusals?.shown?.takeIf { it.surface === refusalSurface }
    if (refusedUnder != null && rows.none { it.id == refusedUnder.parentP && it.open }) {
        androidx.compose.runtime.SideEffect { refusals?.surfaceGone(refusalSurface) }
    }
    // Anomaly 2026-11-27 (*"right-clicking … 'Contexts and states' doesn't show available deep copy"*): a row with rows under
    // it copies its sub-tree, closed rows included ([subRowsCopyText]). Then (*"Shouldn't the deep copy open a window to select
    // what kind of deep copy I want?"*): its "deep copy" shows the "Deep copy" group's rows first ([SubRowDeepCopy]).
    val deepCopies = HashMap<String, SubRowSpec>()
    for (row in baseRows) subSpecs[row.id]?.takeIf { it.isNotEmpty() }?.let { specs -> subRowCopies(row, specs, deepCopies) }
    // User rule 2026-11-26: the section's title counts the rows at the root of its list, not those an open row shows.
    val rootCount = rows.count { it.depth == 0 }
    if (onListed != null) LaunchedEffect(rootCount) { onListed(rootCount) }
    val latestConfig by rememberUpdatedState(config)
    val latestRowsById by rememberUpdatedState(rows.associateBy { it.id })
    // A pair's rows open and close as view state, open by default; every other row as the section's configuration says.
    val toggle = { id: String ->
        if (latestRowsById[id]?.sub != null) closedParts = if (id in closedParts) closedParts - id else closedParts + id
        else onConfigChange(SearchDomain.withActionGroupToggled(latestConfig, id, listed))
    }
    // User 2026-12-16 (*"Every input component allowing the user to directly change the value of a variable … has a right-click
    // option"*, and the same of one triggering an action): the right-click rows of the action row [actionRowId] — "every
    // element's value" of a value, "on other elements" of an action ([everyValueRow], [onOthersRow]). One answer: the row's
    // menu, its controls' row's, and every input among its controls with a menu of its own ([LocalOthersRows]).
    othersRef[0] = { actionRowId ->
        val actionRow = baseRows.firstOrNull { it.id == actionRowId }
        val defaults = actionRow?.let { defaultRowsRef[0]?.invoke(it) }.orEmpty()
        defaults + when {
            actionRow == null -> emptyList()
            actionRowId in valueRows -> {
                val shown = actionRowId in shownValues && actionRow.open
                listOf(everyValueRow(shown) {
                    shownValues = if (shown) shownValues - actionRowId else shownValues + actionRowId
                    // A closed row opens with them: they are listed under its controls.
                    if (!shown && !actionRow.open) toggle(actionRowId)
                })
            }
            actionRowId in selectorRows -> {
                val shown = actionRowId in shownSelectors && actionRow.open
                listOf(onOthersRow(shown) {
                    shownSelectors = if (shown) shownSelectors - actionRowId else shownSelectors + actionRowId
                    if (!shown && !actionRow.open) toggle(actionRowId)
                })
            }
            else -> emptyList()
        }
    }
    // User 2026-12-16 (*"For every action in the app, there is an option to apply it to other elements, but it must also have
    // an option to set the default value. This means that even the default value has a default value and so on…"*): a value
    // held by a default configuration has, in its right-click, its default — opened in a window of its own, the "New …" row
    // of the next level ([org.example.project.scheduler.domain.DefaultLevels]) — this value made it, and back to it.
    defaultRowsRef[0] = { actionRow ->
        val action = actionRow.action
        val members = actingMembers[actionRow.id] ?: actionRow.group.members
        val kind = action?.let { org.example.project.scheduler.domain.DefaultLevels.defaultKindOf(it, members) }
        if (action == null || kind == null) emptyList() else {
            val level = org.example.project.scheduler.domain.DefaultLevels.levelOfMembers(members)
            listOfNotNull(
                MenuAction(DEFAULT_VALUE_LABEL, id = DEFAULT_VALUE_LABEL, onClick = {
                    handlers.onOpenSearch(
                        SearchDomain.Config(
                            kinds = setOf(SearchDomain.Kind.Creation),
                            added = listOf(org.example.project.scheduler.domain.DefaultLevels.nextLevelKey(kind, level)),
                            actionQuery = action.label,
                        ),
                    )
                }),
                members.singleOrNull()?.let { member ->
                    MenuAction(MAKE_DEFAULT_LABEL, id = MAKE_DEFAULT_LABEL, onClick = {
                        org.example.project.scheduler.domain.DefaultLevels.makeDefaultValue(latestAccount, kind, action, level, member, nowMillis()).forEach(accountIntent)
                    })
                },
                MenuAction(BACK_TO_DEFAULT_LABEL, id = BACK_TO_DEFAULT_LABEL, onClick = {
                    org.example.project.scheduler.domain.DefaultLevels.backToDefaultValue(latestAccount, kind, action, level, members, nowMillis()).forEach(accountIntent)
                }),
            )
        }
    }
    // The row menu's "collapse sub-trees": every open row under one closed at once — the configuration's in one change.
    val close = { ids: List<String> ->
        val (sub, own) = ids.partition { latestRowsById[it]?.sub != null }
        // A row closed by default is closed by leaving the set ([subRowsOf]).
        if (sub.isNotEmpty()) closedParts = sub.fold(closedParts) { set, id -> if (latestRowsById[id]?.sub?.closedByDefault == true) set - id else set + id }
        if (own.isNotEmpty()) onConfigChange(own.fold(latestConfig) { c, id -> SearchDomain.withActionGroupToggled(c, id, listed) })
    }
    // User rule 2026-11-25: the row to start at — what the window asks ([reveal]) or the pinned row, the later ask winning.
    var asks by remember { mutableStateOf(0) }
    var shownReveal by remember { mutableStateOf<Pair<String, Int>?>(null) }
    LaunchedEffect(reveal) { reveal?.let { shownReveal = it.first to ++asks } }
    // User rule 2026-11-25: **the pinned row** ([SearchDomain.Config.pinnedActionRow]) — whenever the added elements change,
    // and as the window opens, it and its ancestors are opened where it can be reached, and the list scrolls it to its top.
    // Pinned from its menu it is opened, never scrolled (anomaly 2026-11-26: *"I click 'pin this row', and the row gets
    // selected then unselected and the 'add' row gets selected"* — the scroll took the row from under its open menu, which
    // was placed afresh on its first entry, and the row lost its selection).
    // User rule 2026-11-26: the rows a pin opened that no pin needs any more are closed at the change ([withPinOpeningsUndone]).
    val latestGroups by rememberUpdatedState(groups)
    val latestRows by rememberUpdatedState(rows)
    val latestAdded by rememberUpdatedState(added)
    val addedKeys = remember(added) { added.map(SearchDomain::keyOf) }
    var seenAdded by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(addedKeys, config.pinnedActionRow) {
        val opening = seenAdded == null
        val addedChanged = !opening && seenAdded != addedKeys
        seenAdded = addedKeys
        var next = latestConfig
        // User 2026-12-09: a rule of "Pinned by the added elements" pins its action, or unpins it.
        if (opening || addedChanged) next = SearchDomain.withConditionalPins(next, latestAdded)
        if (addedChanged) next = SearchDomain.withPinOpeningsUndone(next, latestGroups)
        next = SearchDomain.withPinnedActionRowOpen(next, latestGroups) ?: next
        if (next != latestConfig) onConfigChange(next)
        // A pin naming an action ([SearchDomain.ANY_GROUP_PIN]): the row it stands for now.
        val pinned = SearchDomain.pinnedRowOf(next, latestGroups) ?: return@LaunchedEffect
        if (!opening && !addedChanged) return@LaunchedEffect
        // The rows it opened are listed a frame or two later.
        repeat(3) { androidx.compose.runtime.withFrameNanos { } }
        val key = latestRows.firstOrNull { it.id == pinned }?.key ?: return@LaunchedEffect
        shownReveal = key to ++asks
    }
    // User rule 2026-11-13: the section is a Search window with its OWN added elements (rows of it, added by their menu),
    // its own actions section over them and that section's bar and open rows — kept with the window it stands in, under
    // the section's id ([rememberInsideConfig]). The rows open in the section itself stay this window's
    // ([SearchDomain.Config.toggledActionRows], through [toggle]): two lists of rows, two sets.
    val sectionId = embeddedSearchId(ACTIONS_SECTION_PART)
    var own by rememberInsideConfig(sectionId, ACTIONS_SECTION_OWN)
    // Its configuration: the actions its type, its bar the section's, and of this window's only what lays out its actions
    // (grouped, expanded, what the bar does); what it changes of it comes back. User rule 2026-11-21 (*"every search window
    // of the app always respect only what is in 'Currently on'"*): never this window's filters, sorting or types, which its
    // ▾'s "Currently on" listed and which narrow nothing here; its rows are its "Actions of window"'s answer.
    val inner = ACTIONS_SECTION_OWN.copy(
        // Its own types and filters, set in its ▾, kept with it ([keptOfSection]).
        kinds = own.kinds, filters = own.filters,
        query = highlighted,
        added = own.added, toggledActionRows = own.toggledActionRows, actionSearch = own.actionSearch, actionQuery = own.actionQuery,
        actionsGrouped = config.actionsGrouped, actionsExpanded = config.actionsExpanded, actionSearchSortsOnly = config.actionSearchSortsOnly,
        pinWhen = config.pinWhen,
    )
    val onInner = { next: SearchDomain.Config ->
        val current = latestConfig
        val changed =
            current.copy(
                actionSearch = if (ownBar) next.query else current.actionSearch,
                actionsGrouped = next.actionsGrouped,
                actionsExpanded = next.actionsExpanded,
                actionSearchSortsOnly = next.actionSearchSortsOnly,
                // User 2026-12-09: set in the actions section's ▾, it is the window's ([SearchDomain.Config.pinWhen]).
                pinWhen = next.pinWhen,
            )
        if (changed != current) onConfigChange(changed)
        // After the window's own: what the section keeps is written into the window's configuration as it then stands.
        val kept = keptOfSection(own, next)
        if (kept != own) own = kept
    }
    // The section its own actions are about is the one it stands in ([ActionSectionHost.parent]).
    val host = ActionSectionHost(state, rows.associateBy { it.key }, editor, LocalActionSectionHost.current)
    // Its search section alone as it opens — with its own actions and added elements where it holds some (user rule
    // 2026-11-13: what was added to it comes back shown, a restart later).
    // Anomaly 2026-11-14: what its background menu shows or hides since is kept with the window ([rememberKeptParts]).
    var splits by rememberKeptParts(
        sectionId,
        opened = if (own.added.isEmpty()) EMBEDDED_SEARCH_SPLITS else EMBEDDED_SEARCH_SPLITS.copy(actionsRemoved = false, addedRemoved = false),
        fixed = { if (ownBar) it else it.copy(barRemoved = true) },
    )
    RegisterEmbeddedSearch(sectionId, "actions", config, open = true, saved = true, set = onConfigChange, parts = splits)
    HighlightsSearch(highlighted) {
      // What is drawn in the section is inside IT: its id names its fields' windows and its own actions section's.
      androidx.compose.runtime.CompositionLocalProvider(
          LocalArrowOwner provides sectionId,
          LocalActionSectionHost provides host,
          // User 2026-12-10: a menu of its rows (a countdown field's steps) has B over the account ([NudgeMenu]).
          LocalSelectorContext provides SelectorContext(state, onIntent, nowMillis),
      ) {
        SearchWindow(
            state = state,
            openers = OPTION_OPENERS,
            onStartTaskNow = {},
            onGoToTaskTree = { _, _ -> },
            onDeepCopyCell = {},
            actionHandlers = handlers,
            onIntent = onIntent,
            onDismiss = {},
            config = inner,
            onConfigChange = onInner,
            splits = splits,
            onSplitsChange = { splits = it },
            embedded = true,
            actionRows = ActionSearchRows(
                source = source,
                onToggle = toggle,
                content = { row ->
                    // A control with a callback of its own (the rules' field, the calendar), and a drawing of the tree here,
                    // are of this row too: P is the row its controls stand under.
                    val p = remember(rows, row.id) {
                        if (row.sub?.body == true) row.id.removeSuffix("/body")
                        else rows.indexOfFirst { it.id == row.id }.let { i -> (i - 1 downTo 0).firstOrNull { rows[it].depth < row.depth } }?.let { rows[it].id } ?: row.id
                    }
                    val fromRow = remember(p, refusals) { { change: () -> Unit -> changeUnder(p, change) } }
                    val holder = remember(p) { RefusalHolder(refusalSurface, p) }
                    androidx.compose.runtime.CompositionLocalProvider(LocalChangeFromRow provides fromRow, LocalRefusalHolder provides holder, LocalHeldAccount provides held) {
                        subContents[row.id]?.invoke()
                    }
                },
                // User rule 2026-10-08: while the lateral menu is being customized, a right-click on an action offers "add in
                // the left-side menu" — the action, with the elements it acts on here ([AddableAction]).
                wrap = { row, draw ->
                    val action = row.action
                    if (action == null) draw() else AddableAction(action, row.group.members, config) { draw() }
                },
                reveal = shownReveal,
                noneListed = noneListed,
                pinned = remember(config.pinnedActionRow, groups) { SearchDomain.pinnedRowOf(config, groups) },
                onPin = { id -> onConfigChange(SearchDomain.withActionRowPinned(latestConfig, id)) },
                // Anomaly 2026-11-26: its head, shown, drags a copy — the window it is the actions section of.
                copyOf = { latestConfig },
                onClose = close,
                // User 2026-12-16 (*"Replace the point buttons by a right-click option (a row in the right-click menu)"*): the
                // "every value" button of an action row whose value is read off each element (user rule 2026-12-09) and B of an
                // action row that does something (user 2026-12-10) are rows of its right-click menu — the action's row's and
                // that of the row holding its controls ([bodyRowOf]), whose input components they are about.
                menuOf = { row ->
                    val actionRowId = if (row.sub?.body == true) row.id.removeSuffix("/body") else row.id
                    othersRef[0]!!(actionRowId) + rowMenus[row.id].orEmpty() + subMenus[row.id].orEmpty() +
                        if (row.sub != null && row.sub.body != true) emptyList()
                        else baseRows.firstOrNull { it.id == actionRowId }?.let { of ->
                            actionRowLayoutMenu(of, accountState.contextDefaults, searching = config.actionSearch.isNotBlank()) { accountIntent(SchedulerIntent.SetContextDefaults(it)) }
                        }.orEmpty()
                },
                leadingOf = { row -> if (row.sub != null) subLeadings[row.id] else null },
                // User 2026-12-09: a row under an action draws its own (a pair's bin); a row listing pairs, their +.
                trailingOf = { row ->
                    val add = addPair[row.id]
                    when {
                        row.sub != null -> subTrailings[row.id]
                        add != null -> { { NewPairButton(add) } }
                        else -> null
                    }
                },
                // User 2026-11-27 (*"'deep copy' must work on any row in the app"*): every row — one with rows an open action
                // lists under it, those; any other, the rows under it however open, read when its pop-up shows.
                deepCopyOf = { row ->
                    val root = deepCopies[row.id]
                    if (root != null) { { SubRowDeepCopy(root, state, onIntent) } }
                    else { { SubRowDeepCopy(remember(row.id, groups, config) { actionRowTree(SearchDomain.actionListRows(groups, config, expandAll = true), row, state) }, state, onIntent) } }
                },
            ),
            section = section,
            modifier = modifier,
        )
      }
    }
}

/**
 * What the actions section keeps of its own from what it changed ([next]): its added elements, its open rows, its bar —
 * and, user rule 2026-11-21, the types and filters its ▾ sets, which narrow its rows ([SearchDomain.results]). Before
 * that day they were dropped here, while its ▾'s "Currently on" listed the window's own.
 */
internal fun keptOfSection(own: SearchDomain.Config, next: SearchDomain.Config): SearchDomain.Config =
    own.copy(
        added = next.added, toggledActionRows = next.toggledActionRows, actionSearch = next.actionSearch, actionQuery = next.actionQuery,
        kinds = next.kinds, filters = next.filters,
    )

/**
 * What the actions section keeps of its own, as it opens: nothing added, no bar text. Its type is the action
 * ([SearchDomain.Kind.Action]); the rest of its configuration is the window's it stands in.
 */
internal val ACTIONS_SECTION_OWN: SearchDomain.Config by lazy {
    SearchDomain.contextDefault(SearchDomain.ACTIONS_SECTION_CONTEXT)
}

/**
 * User rule 2026-11-13: **the actions section, as the actions over ITS rows see it** ([ContextPairs]): its rows
 * by key, the account they are read from, and what draws one of its actions over some of that action's elements — the
 * very editor the section shows under the row ([draw]: the row, the elements, and what names its fields' windows).
 */
internal class ActionSectionHost(
    val state: SchedulerState,
    val rows: Map<String, SearchDomain.ActionListRow>,
    val draw: @Composable (SearchDomain.ActionListRow, List<SearchDomain.Result>, String) -> Unit,
    /** The actions section this one is the actions section OF: where the rows added to its list come from. */
    val parent: ActionSectionHost? = null,
)

/** User rule 2026-11-25: what the Default sub-tree window showed ([DefaultSubtreeTree]), given by `App`. */
internal val LocalDefaultSubtreeContent = androidx.compose.runtime.compositionLocalOf<(@Composable () -> Unit)?> { null }

/** User rule 2026-11-25: what the Online window showed ([org.example.project.scheduler.ui.OnlineContent]), given by `App`. */
internal val LocalOnlineContent = androidx.compose.runtime.compositionLocalOf<(@Composable () -> Unit)?> { null }

/** The actions section the composition stands in ([ActionSectionHost]); null outside one. */
internal val LocalActionSectionHost = androidx.compose.runtime.compositionLocalOf<ActionSectionHost?> { null }

/**
 * User rule 2026-11-13, anomaly 2026-11-26: **the contexts and states of an added action** ([SearchDomain.AddedAction.ActionContexts])
 * — its pairs ([SearchDomain.actionContextPairs]): every element of the action's kind gathered by the state it has for them,
 * the "no state" pair over every other element, a new pair. User rule 2026-11-26 (*"it doesn't really seem to be real rows
 * … there should be three rows, each with two children"*): **each pair is a row of the actions section** ([contextPairRows]),
 * its children a **context** row — the field opening pop-up window B, every context in its results and the pair's in its
 * added elements — and a **states** row: the action's own editor over the pair's contexts (*"the exact … element the user
 * would find in the action section of A, B or C"*), "no state" for the pair the action is about none of. What the pairs
 * are, for the action row [row] of the section [host].
 */
internal class ContextPairs(
    val host: ActionSectionHost,
    val row: SearchDomain.ActionListRow,
    val action: SearchDomain.AddedAction,
    val kind: SearchDomain.Kind?,
    val pairs: List<SearchDomain.ContextPair>,
    val byKey: Map<String, SearchDomain.Result>,
    /** Every other element of the account, the "no state" pair's; null while not listed yet. */
    val listedOthers: List<String>?,
    /** Their names, by key: what the "no state" pair's title lists. */
    val otherNames: Map<String, String>,
    val setPairs: (List<SearchDomain.ContextPair>) -> Unit,
    /** What its pairs ask of the account ([SearchDomain.contextPairsOutcome]). */
    val outcome: SearchDomain.PairsOutcome,
    /** The pairs the account holds: what its red row's fix sets them back to. */
    val derived: List<SearchDomain.ContextPair> = emptyList(),
) {
    val others: List<String> get() = listedOthers.orEmpty()

    fun keysOf(pair: SearchDomain.ContextPair): List<String> = pair.keys ?: others

    /**
     * What its "Contexts and states" row warns of: why its pairs make no sense ([SearchDomain.contextPairsOutcome]) — an
     * element in no pair or in two, a state that cannot be given — or null.
     */
    fun problem(): RowProblem? = (outcome as? SearchDomain.PairsOutcome.Problem)?.problem
        // User 2026-12-16: its button sets the pairs back to what the account holds, which always makes sense.
        ?.withFix(RowProblem.BACK_TO_ACCOUNT) { setPairs(derived) }

    /** The pair's contexts, as rows: never the "no state" pair's (it has no state to edit; its title says how many). */
    fun valuesOf(pair: SearchDomain.ContextPair): List<SearchDomain.Result> =
        if (pair.keys == null) emptyList() else pair.keys.mapNotNull { byKey[it] }
}

/** The pairs of [row]'s action in [host] ([ContextPairs]), kept as the state changes; what B changes is view state. */
@Composable
internal fun rememberContextPairs(
    host: ActionSectionHost,
    row: SearchDomain.ActionListRow,
    action: SearchDomain.AddedAction,
    /** User 2026-12-09: the keys whose pair is listed first ([SearchDomain.actionContextPairs]'s `first`). */
    first: Set<String> = emptySet(),
    /** What writes the states a change of the pairs gives ([SearchDomain.StateWrite]). */
    write: (List<SearchDomain.StateWrite>) -> Unit,
): ContextPairs {
    val members = row.group.members
    val kind = action.section.takeUnless { SearchDomain.isSetAction(action) }
    // Every element of the action's kind — the account's, not this window's added ones (anomaly 2026-11-26: *"I must find
    // the minimum time of all task elements"*); an action about a set as such, its group's. Listed again only when what the
    // kind's elements are read from changes ([SearchDomain.contextSourceOf]): listed at every state change, on the UI
    // thread, they held it 33 s of the app's first 77 (anomaly 2026-11-26).
    val source = SearchDomain.contextSourceOf(host.state, kind)
    val elements = remember(source, kind, members) {
        if (kind == null) members
        else SearchDomain.results(host.state, setOf(kind), "", allPaths = { emptyMap() }).filter { it.kind == kind }
    }
    // The "no state" pair's contexts: every other element of the account (user rule 2026-11-26) — about 1,700 on the release
    // account, 25 ms to list: listed OFF the UI thread once the state has settled ([CONTEXTS_SETTLE_MILLIS]).
    // User rule 2026-12-09: an action about any element whose value each holds ("Parents", "Notes":
    // [SearchDomain.ANY_ELEMENT_VALUE_ACTIONS]) has those as ITS elements, gathered by their value there too, off the UI
    // thread; until listed, its group's alone.
    val anyElement = action in SearchDomain.ANY_ELEMENT_VALUE_ACTIONS
    val latestState by rememberUpdatedState(host.state)
    val latestFirst by rememberUpdatedState(first)
    var listedOthers by remember(action) { mutableStateOf<List<SearchDomain.Result>?>(null) }
    var listedPairs by remember(action) { mutableStateOf<List<SearchDomain.ContextPair>?>(null) }
    LaunchedEffect(action) {
        // User 2026-12-09: no "no state" pair any more — only an action about any element lists the account's every element.
        if (!anyElement) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow { latestState to latestFirst }.collectLatest { (settled, asked) ->
            delay(CONTEXTS_SETTLE_MILLIS)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val others = SearchDomain.otherContexts(settled, action)
                val pairs = if (anyElement) SearchDomain.actionContextPairs(settled, action, others, asked) else null
                others to pairs
            }.let { (others, pairs) ->
                listedOthers = others
                listedPairs = pairs
            }
        }
    }
    val everyElement = if (anyElement) listedOthers else null
    val shownElements = everyElement ?: elements
    val byKey = remember(shownElements) { shownElements.associateBy(SearchDomain::keyOf) }
    val ofElements = remember(host.state, action, elements, first) { SearchDomain.actionContextPairs(host.state, action, elements, first) }
    val derived = listedPairs?.takeIf { anyElement && everyElement != null } ?: ofElements
    val othersKeys = remember(listedOthers, anyElement) { if (anyElement) null else listedOthers?.map(SearchDomain::keyOf) }
    val otherNames = remember(listedOthers) { listedOthers.orEmpty().associate { SearchDomain.keyOf(it) to it.name } }
    // The pairs as B changed them: shown as they are while they make no sense (the row warns why), set back to the account's
    // whenever it changes — and, making sense, written at once (user rule 2026-11-27: *"If the user changes it, then it is
    // … a question of what are the contexts of this pair, which are now changed. Of course if the change makes no sense
    // (with a warning message in 'Contexts and states'), then the change is not saved when the 'Contexts and states' row
    // is retracted or the window is closed."*): every context moved into a pair given that pair's state, after which the
    // account's pairs are those.
    var pairs by remember(row.id) { mutableStateOf(derived) }
    LaunchedEffect(derived) { pairs = derived }
    fun outcomeOf(next: List<SearchDomain.ContextPair>): SearchDomain.PairsOutcome =
        SearchDomain.contextPairsOutcome(host.state, action, kind, next, derived, byKey, othersKeys) { k ->
            byKey[k]?.name ?: otherNames[k] ?: SearchDomain.resolve(host.state, listOf(k), { emptyMap() }).firstOrNull()?.name ?: k.substringAfter('/')
        }
    val outcome = remember(pairs, derived, othersKeys) { outcomeOf(pairs) }
    val latestWrite by rememberUpdatedState(write)
    return ContextPairs(host, row, action, kind, pairs, byKey, othersKeys, otherNames, setPairs = { next ->
        pairs = next
        val writes = (outcomeOf(next) as? SearchDomain.PairsOutcome.Writes)?.writes.orEmpty()
        if (writes.isNotEmpty()) latestWrite(writes)
    }, outcome = outcome, derived = derived)
}

/**
 * User rule 2026-11-26 (*"there should be three rows, each with two children … There are some places where it can't be
 * normal rows, for example the calendar view, but when it can be rows it must be rows"*): **a row an open action lists
 * under it**, in the actions section's own list — its [title], what stands beside it ([detail]), the rows under it
 * ([children]: open by default) and the controls drawn under it when open ([content]; none: a row that only says).
 * "Contexts and states", "State in each context", "Clicks and keys" and "Default presences" are such rows.
 */
internal class SubRowSpec(
    val key: String,
    val title: String,
    val detail: String = "",
    val children: List<SubRowSpec> = emptyList(),
    val content: (@Composable () -> Unit)? = null,
    /** The elements the row stands for, by key — a pair's contexts: what its deep copy's "Copy the ids" writes under it. */
    val ids: List<String> = emptyList(),
    /**
     * User rule 2026-11-27: what its deep copy writes beside its title ([subRowsCopyText]) — [detail], or, for a row whose
     * controls show its value, that value as text, which the row does not draw twice.
     */
    val copyDetail: String = detail,
    /**
     * User 2026-12-01 (*"Make sure the version not in rows doesn't have any advantages over the version in rows"*): drawn
     * before its name — the colour of the task a weight-table row names, as the window's task cell wore it. Null: nothing.
     */
    val leading: (@Composable () -> Unit)? = null,
    /** True: [content] is drawn under the row while open, never on it — what no row can be (a chart). */
    val under: Boolean = false,
    /** User 2026-12-09: drawn at the end of the row — a pair's bin, the + of the row listing pairs. Null: nothing. */
    val trailing: (@Composable () -> Unit)? = null,
    /** User 2026-12-09: closed until opened (a pair of "every element's value": *"they must not be expanded by default"*). */
    val closedByDefault: Boolean = false,
    /** User 2026-12-09: the names [title] lists, drawn on one line ([SearchDomain.ActionListRow.names]). Null: [title]. */
    val names: List<String>? = null,
    /** User 2026-12-09: what is wrong with what the row holds: the row is red ([RowProblem]). */
    val problem: RowProblem? = null,
    /** User 2026-12-10: its controls stay on the row itself while rows are listed under it (a run's row and its pairs). */
    val inlineWithRows: Boolean = false,
    /** User 2026-12-16: rows of its right-click menu, after the menu every row has ("every element's value"). */
    val menu: List<MenuAction> = emptyList(),
) {
    /** User 2026-11-26: its controls on the row itself, after its title ([SearchDomain.SubRow.inline]) — none under it. */
    val inline: Boolean get() = content != null && (children.isEmpty() || inlineWithRows) && !under
}

/** The actions whose open row lists rows under it ([SubRowSpec]) and draws nothing of its own. */
internal val SUB_ROW_ACTIONS: Set<SearchDomain.AddedAction> = setOf(
    SearchDomain.AddedAction.ActionContexts,
    SearchDomain.AddedAction.ConfigurationContextStates,
    SearchDomain.AddedAction.ElementPresses,
    SearchDomain.AddedAction.ElementCallers,
    SearchDomain.AddedAction.OptionPresences,
    SearchDomain.AddedAction.TaskPriorityWeights,
    // User 2026-12-09 (*"the row is on 3 lines when it could be 3 rows"*): a timer's run, its countdown, elapsed and end.
    SearchDomain.AddedAction.TimerRun,
    // User 2026-12-12 (*"Clicking on the expansion button of the row … should show children rows below"*): its two commands.
    SearchDomain.AddedAction.OpenEach,
)

/**
 * User 2026-12-13: **the controls an open row [parent] shows, as a child row of it** ([SearchDomain.SubRow.body]), what it
 * draws put in [contents] — the one way an arrow of the section shows controls.
 */
internal fun bodyRowOf(
    parent: SearchDomain.ActionListRow,
    contents: MutableMap<String, @Composable () -> Unit>,
    content: @Composable () -> Unit,
): SearchDomain.ActionListRow {
    val id = parent.id + "/body"
    contents[id] = content
    return SearchDomain.ActionListRow(
        id, id, parent.title, "", parent.depth + 1, open = false, parent.group, null, SearchDomain.SubRow(hasContent = true, body = true),
    )
}

/**
 * **[specs] as rows of the actions section** under [parent]: each a row one level deeper, its id the parent's and its
 * keys', open but where [closed] holds it, its children listed while it is open; what each draws under it put in
 * [contents] by its id.
 */
internal fun subRowsOf(
    parent: SearchDomain.ActionListRow,
    specs: List<SubRowSpec>,
    closed: Set<String>,
    contents: MutableMap<String, @Composable () -> Unit>,
    leadings: MutableMap<String, @Composable () -> Unit> = HashMap(),
    trailings: MutableMap<String, @Composable () -> Unit> = HashMap(),
    menus: MutableMap<String, List<MenuAction>> = HashMap(),
): List<SearchDomain.ActionListRow> {
    val out = ArrayList<SearchDomain.ActionListRow>()
    fun walk(prefix: String, list: List<SubRowSpec>, depth: Int) {
        for (spec in list) {
            val id = prefix + "/" + spec.key
            // [closed] holds the rows toggled from their default: closed for most, opened for one closed by default.
            val open = if (spec.closedByDefault) id in closed else id !in closed
            out += SearchDomain.ActionListRow(
                id, id, spec.title, spec.detail, depth, open, parent.group, null,
                SearchDomain.SubRow(hasContent = spec.content != null, inline = spec.inline, closedByDefault = spec.closedByDefault),
                problem = spec.problem, names = spec.names,
            )
            spec.leading?.let { leadings[id] = it }
            spec.trailing?.let { trailings[id] = it }
            if (spec.menu.isNotEmpty()) menus[id] = spec.menu
            val content = spec.content
            if (content != null && spec.inline) contents[id] = content
            if (open) {
                if (content != null && !spec.inline) out += bodyRowOf(out.last(), contents, content)
                walk(id, spec.children, depth + 1)
            }
        }
    }
    walk(parent.id + "/sub", specs, parent.depth + 1)
    return out
}

/** The id of the "Contexts and states" row menu's "create a context-state": the row menus' "create" entry. */
internal const val NEW_PAIR_MENU_ID: String = "create"

/**
 * Anomaly 2026-11-27: **the deep copy of a row with rows under it** ([root]) — its title (and what stands beside it after
 * " — "), then each row under it a tab further in, closed or open, as [SearchDomain.elementsCopyText] lays out an element's
 * sub-tree: down to [maxDepth] levels (the row itself the first); the keys it stands for ([SubRowSpec.ids]) as "- id:" lines
 * under it where [includeIds]; a row titled [excludeTitle] left out with what is under it. The settings are the "Deep copy"
 * group's ([SubRowDeepCopy]).
 */
internal fun subRowsCopyText(root: SubRowSpec, maxDepth: Int, includeIds: Boolean, excludeTitle: String, includeTitles: Boolean = true): String {
    val sb = StringBuilder()
    fun walk(spec: SubRowSpec, depth: Int) {
        if (depth >= maxDepth || (excludeTitle.isNotEmpty() && spec.title == excludeTitle)) return
        repeat(depth) { sb.append('\t') }
        // Titles off ([SchedulerDomain.CopyOptions.includeTitles]): a row standing for elements is their ids alone, one line;
        // a row standing for none keeps its title, so the tree keeps its shape.
        val idsOnly = !includeTitles && spec.ids.isNotEmpty()
        if (idsOnly) sb.append(spec.ids.joinToString(", ") { SearchDomain.copiedId(it) })
        else {
            sb.append(spec.title)
            if (spec.copyDetail.isNotEmpty()) sb.append(" — ").append(spec.copyDetail.replace("\n", "\n" + "\t".repeat(depth + 1)))
        }
        sb.append('\n')
        if (includeIds && !idsOnly) for (key in spec.ids) {
            repeat(depth + 1) { sb.append('\t') }
            sb.append("- id: ").append(SearchDomain.copiedId(key)).append('\n')
        }
        for (child in spec.children) walk(child, depth + 1)
    }
    walk(root, 0)
    return sb.toString()
}

/** The deep copy's "Copied down to" of [root] ([subRowsCopyText]): the titles along its deepest copied branch, its own first. */
internal fun subRowsDeepestPath(root: SubRowSpec, maxDepth: Int, excludeTitle: String): List<String> {
    fun deepest(spec: SubRowSpec, depth: Int): List<String>? {
        if (depth >= maxDepth || (excludeTitle.isNotEmpty() && spec.title == excludeTitle)) return null
        val below = spec.children.mapNotNull { deepest(it, depth + 1) }.maxByOrNull { it.size }.orEmpty()
        return listOf(spec.title) + below
    }
    return deepest(root, 0).orEmpty()
}

/** Each row of [specs] under [parent] — and [parent] — as the root of its deep copy, by row id. */
private fun subRowCopies(parent: SearchDomain.ActionListRow, specs: List<SubRowSpec>, into: MutableMap<String, SubRowSpec>) {
    into[parent.id] = SubRowSpec(parent.id, parent.title, parent.detail, specs, ids = actionRowIds(parent))
    fun walk(prefix: String, list: List<SubRowSpec>) {
        for (spec in list) {
            val id = prefix + "/" + spec.key
            into[id] = spec
            walk(id, spec.children)
        }
    }
    walk(parent.id + "/sub", specs)
}

/**
 * User 2026-11-27: **the deep copy of the actions section's row [row]** — it and every row under it in [all] (the section's
 * rows, every one open: [SearchDomain.actionListRows]' `expandAll`), a level further per level. Its ids ([actionRowIds]).
 */
internal fun actionRowTree(all: List<SearchDomain.ActionListRow>, row: SearchDomain.ActionListRow, state: SchedulerState? = null): SubRowSpec {
    // User rule 2026-11-27 (*"I want the app to easily get the user any info they want"*): an action row's copy says what it
    // holds for its elements ([SearchDomain.actionRowValues]) — beside it where they all hold the same, else a row each.
    fun spec(r: SearchDomain.ActionListRow, below: List<SubRowSpec>): SubRowSpec {
        val values = if (state != null && r.action != null) SearchDomain.actionRowValues(state, r.action, r.group.members) else emptyList()
        val shared = values.singleOrNull()?.takeIf { it.first.isEmpty() }?.second
        val detail = listOf(r.detail, shared.orEmpty()).filter { it.isNotEmpty() }.joinToString(" — ")
        val each = if (shared != null) emptyList() else values.mapIndexed { i, (name, value) -> SubRowSpec("value$i", name, value) }
        return SubRowSpec(r.id, r.title, detail, each + below, ids = actionRowIds(r))
    }
    val start = all.indexOfFirst { it.id == row.id }
    if (start < 0) return spec(row, emptyList())
    var i = start + 1
    fun children(depth: Int): List<SubRowSpec> {
        val out = ArrayList<SubRowSpec>()
        while (i < all.size && all[i].depth > depth) {
            val r = all[i++]
            out += spec(r, children(r.depth))
        }
        return out
    }
    val top = all[start]
    return spec(top, children(top.depth))
}

/** What a row of the actions section stands for, by key: an action itself (as "copy id" names it), a group its elements. */
private fun actionRowIds(row: SearchDomain.ActionListRow): List<String> =
    if (row.action != null) listOf(SearchDomain.Kind.Action.name + "/" + row.key) else row.group.members.map(SearchDomain::keyOf)

/** [specs] under a row naming [item] when the action is about [count] of them ([ElementHeading]'s rule), else as they are. */
private fun headed(item: String, count: Int, specs: List<SubRowSpec>, addPair: (() -> Unit)? = null): List<SubRowSpec> =
    if (count > 1) listOf(SubRowSpec(item, item, children = specs, trailing = addPair?.let { { NewPairButton(it) } })) else specs

/**
 * User rule 2026-12-09: **"every element's value"** of an action row ([SearchDomain.hasValuePairs]) lists under the row
 * every element of its kind gathered by the value it holds, as "Contexts and states" does, the row's own pair first; clicked
 * again, hides them. User 2026-12-16: a row of the row's right-click menu, no longer a point on it.
 */
internal fun everyValueRow(shown: Boolean, onPress: () -> Unit): MenuAction =
    MenuAction(if (shown) EVERY_VALUE_HIDE_LABEL else EVERY_VALUE_LABEL, id = EVERY_VALUE_LABEL, onClick = onPress)

/** User 2026-12-09 (*"There should be a bin button for every pair, and a + button to add a new pair"*): the + of a row listing pairs. */
@Composable
internal fun NewPairButton(onPress: () -> Unit) {
    InfoHint(text = "A new pair, empty: choose its elements in its \"context\" row.") {
        Text(
            SearchDomain.NEW_PAIR_BUTTON,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 6.dp).clickable(onClick = onPress),
        )
    }
}

/** User 2026-12-09: a pair's bin — its elements are in no pair until moved to another (the row says so, red). */
@Composable
internal fun PairBinButton(onPress: () -> Unit) {
    InfoHint(text = "Remove this pair. Its elements are then in no pair: move them to another, or the row stays red and nothing is written.") {
        Text(
            SearchDomain.PAIR_BIN_BUTTON,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 6.dp).clickable(onClick = onPress),
        )
    }
}

/** The "every value" button's words, shown and hidden ([everyValueRow]). */
internal const val EVERY_VALUE_LABEL: String = "every element's value"
internal const val EVERY_VALUE_HIDE_LABEL: String = "hide every element's value"

/** User 2026-12-16: a value's default, opened in a window of its own, the "New …" row of the next level. */
internal const val DEFAULT_VALUE_LABEL: String = "its default value"
/** User 2026-12-16: the value made its default's. */
internal const val MAKE_DEFAULT_LABEL: String = "make it its default value"
/** User 2026-12-16: the value given its default's. */
internal const val BACK_TO_DEFAULT_LABEL: String = "back to its default value"

/** The "context" row of a group of contexts: a click on its link opens a Search window of them, added. */
@Composable
private fun ContextsLink(contextIds: List<String>, onOpenSearch: (SearchDomain.Config) -> Unit) {
    Text(
        "open them in a Search window",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.clickable { onOpenSearch(SearchDomain.contextsSearchConfig(contextIds)) },
    )
}

/** What a group of contexts is called: "every context", else their names. */
private fun contextsNamed(contexts: List<org.example.project.scheduler.domain.ContextDomain.SearchContext>): String =
    if (contexts.size == org.example.project.scheduler.domain.ContextDomain.CONTEXTS.size) "every context" else contexts.joinToString(", ") { it.title }

/**
 * **The rows of an open "Contexts and states"** ([ContextPairs]): per added action, each pair a row — titled by every one of its contexts,
 * its state beside — with its "context" row (the field opening pop-up window B) and its "states" row (the action's editor).
 */
private fun contextPairSpecs(model: ContextPairs): List<SubRowSpec> =
    model.pairs.mapIndexedNotNull { index, pair ->
        if (pair.removed) return@mapIndexedNotNull null
        val names = pairNames(pair, model)
        pairRowSpec(
            "pair$index",
            names?.let(SearchDomain::contextPairTitle) ?: SearchDomain.LISTING_OTHERS_TITLE,
            stateSaid(pair, model),
            context = { ContextPairContext(model, index) },
            values = listOf(
                SubRowSpec("states", "states", content = { ContextPairStates(model, index) }, copyDetail = stateSaid(pair, model).takeIf { pair.stated }.orEmpty()),
            ),
            ids = model.keysOf(pair),
            trailing = { PairBinButton { model.setPairs(SearchDomain.withoutPair(model.pairs, index)) } },
            // User 2026-12-09: *"When shown, they must not be expanded by default, and only 1 line of height."*
            closedByDefault = true,
            names = names,
        )
    }

/**
 * User rule 2026-12-09 (*"'Contexts and states' is just an example where the element selector selects contexts and the
 * value selector selects states"*): **ONE shape for a pair of an element selector and a value selector** — a row titled
 * by its elements, the value they share beside, and under it its "context" row (what selects the elements) then its
 * value rows (what selects the value, a row per value where there are several, as "Clicks and keys"' presses). "Contexts
 * and states" and the "every value" button ([contextPairSpecs]), "State in each context", "Clicks and keys" and "Default
 * presences" are all drawn through it; a new list of pairs is too.
 */
private fun pairRowSpec(
    key: String,
    title: String,
    said: String,
    context: @Composable () -> Unit,
    values: List<SubRowSpec>,
    ids: List<String> = emptyList(),
    /** User 2026-12-09: the pair's bin, where its list can lose a pair. */
    trailing: (@Composable () -> Unit)? = null,
    /** User 2026-12-09: closed until opened, its title's names on one line ([SubRowSpec.closedByDefault], [SubRowSpec.names]). */
    closedByDefault: Boolean = false,
    names: List<String>? = null,
): SubRowSpec =
    SubRowSpec(
        key, title, said, listOf(SubRowSpec("context", "context", content = context)) + values, ids = ids, trailing = trailing,
        closedByDefault = closedByDefault, names = names,
    )

/**
 * User 2026-11-26: a pair's title — every one of its contexts by name ([SearchDomain.contextPairTitle]); the "no state" pair's
 * every other element of the account, once listed.
 */
internal fun pairNames(pair: SearchDomain.ContextPair, model: ContextPairs): List<String>? {
    if (pair.keys == null && model.listedOthers == null) return null
    val keys = model.keysOf(pair)
    val missing = keys.filter { it !in model.byKey && it !in model.otherNames }
    val resolved = if (missing.isEmpty()) emptyMap()
    else SearchDomain.resolve(model.host.state, missing, { emptyMap() }).associate { SearchDomain.keyOf(it) to it.name }
    return keys.map { k -> model.byKey[k]?.name ?: model.otherNames[k] ?: resolved[k] ?: k.substringAfter('/') }
}

/** What a pair's row says of its state: "no state", or the value the action holds for its contexts where it is a plain one. */
private fun stateSaid(pair: SearchDomain.ContextPair, model: ContextPairs): String {
    if (!pair.stated) return "no state"
    val first = model.valuesOf(pair).firstOrNull { model.kind == null || it.kind == model.kind } ?: return ""
    // User rule 2026-11-27: every state said, through the one funnel ([SearchDomain.actionValueText]) — a list, a time, a
    // text included, not a number alone, so the pair's deep copy carries it.
    return SearchDomain.pairValueText(model.host.state, model.action, first).orEmpty()
}

/** A pair's "context" row: the field opening pop-up window B, every context in its results, the pair's added. */
@Composable
internal fun ContextPairContext(model: ContextPairs, index: Int) {
    val pair = model.pairs.getOrNull(index) ?: return
    val keys = model.keysOf(pair)
    val fieldId = model.row.id + "/context/" + index
    // What B opens with; what it is left with (its bar, its sorting…) is kept with the window it stands in, as every field's
    // window's ([rememberInsideConfig]) — comes back as left for the same caller, forgotten with that window (user rule
    // 2026-11-27). Its added elements are not its own: they are the pair's contexts, given here.
    val opened = SearchDomain.contextFieldConfig(emptyList())
    var fieldConfig by rememberInsideConfig(embeddedSearchId("field:$fieldId"), opened)
    PopupSearchField(
        placeholder = contextsSaid(pair, model.valuesOf(pair), model.action, keys.size),
        state = model.host.state,
        config = fieldConfig.copy(added = keys),
        onConfigChange = { next ->
            fieldConfig = next.copy(added = emptyList())
            if (next.added != keys) model.setPairs(SearchDomain.withPairValues(model.pairs, index, next.added))
        },
        openedConfig = opened.copy(added = keys),
        fieldId = fieldId,
        modifier = Modifier.fillMaxWidth(),
        openedParts = EMBEDDED_SEARCH_SPLITS.copy(addedRemoved = false),
        caller = "",
    )
}

/** A pair's "states" row: the action's own editor over the pair's contexts of its kind, or why there is none. */
@Composable
private fun ContextPairStates(model: ContextPairs, index: Int) {
    val pair = model.pairs.getOrNull(index) ?: return
    val host = model.host
    val keys = model.keysOf(pair)
    // Contexts B put in that are of no kind listed here are read off the account.
    val missingAny = pair.keys != null && keys.any { it !in model.byKey }
    val values = remember(keys, model.byKey, if (missingAny) host.state else null) {
        if (pair.keys == null) return@remember emptyList()
        val missing = keys.filter { it !in model.byKey }
        val resolved = if (missing.isEmpty()) emptyMap() else SearchDomain.resolve(host.state, missing).associateBy(SearchDomain::keyOf)
        keys.mapNotNull { model.byKey[it] ?: resolved[it] }
    }
    val acted = if (model.kind == null) values else values.filter { it.kind == model.kind }
    when {
        !pair.stated -> NoteText("no state")
        values.isEmpty() -> NoteText("Choose the contexts first.")
        acted.isEmpty() -> NoteText("no state: none of these contexts is a ${model.kind?.label}")
        else -> host.draw(model.row, acted, model.row.id + "/context/" + index)
    }
}

/** How long the state must stay unchanged before "Contexts and states" lists the "no state" pair's contexts again. */
private const val CONTEXTS_SETTLE_MILLIS = 500L

/**
 * What a context field says of its pair's [values]: their names while few, else how many of each kind — a pair can hold
 * every task of the account, which no field shows by name. The "no state" pair untouched: every element the action is not
 * about.
 */
private fun contextsSaid(pair: SearchDomain.ContextPair, values: List<SearchDomain.Result>, action: SearchDomain.AddedAction, count: Int): String =
    when {
        pair.keys == null -> "every element that is not a " + (action.section?.label ?: "context of it") +
            if (count == 0) "" else " ($count)"
        values.isEmpty() -> "new: choose its contexts"
        values.size <= 5 -> values.joinToString(", ") { it.name }
        else -> values.groupingBy { it.kind }.eachCount().entries.joinToString(", ") { (k, n) -> "$n " + if (n == 1) k.label else k.plural }
    }

/** How far right the actions inside a micro group stand of it (user rule 2026-10-18: "set them a little to the right"). */
private val NESTED_ACTION_INDENT = 16.dp

/**
 * How far right a micro group's title stands of its group of elements' (user rule 2026-10-19: *"the micro group titles a
 * little more to the right (with sub titles even more to the right)"*). A title inside a micro group is set this far right
 * of the actions it stands among, which are [NESTED_ACTION_INDENT] in already: a level further.
 */
private val MICRO_TITLE_INDENT = 12.dp

/**
 * **The title of a micro group** of the actions section — one action, or a group of them inside a group of elements
 * (the default configuration of a kind). ONE style for all of them (user rule 2026-10-11: *"right now Configuration is
 * bold, but not Add to the calendar"*): the label's medium weight, in the text's own colour — a group of ELEMENTS
 * keeps the accent colour, so the two levels still read apart.
 *
 * [nested]: an action inside a micro group (anomaly 2026-10-18: *"in 'Default configuration of a new alarm', there are
 * sub groups that have the same title typo as a micro groups"*) — the next size down, in the muted colour, so the three
 * levels read apart: the group of elements, the micro group, what is inside it.
 */
@Composable
private fun MicroGroupTitle(text: String, nested: Boolean = false) {
    Text(
        searchHighlighted(text),
        style = if (nested) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
        color = if (nested) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    )
}

/**
 * The actions that ARE a control of the app the menu already knows ([MenuControl]): added as that control. User rule
 * 2026-11-04: **every control of the menu is one of them** — each item of the menu is a window, or an action found in
 * the Search window's action section (`MenuControlsAreActionsTest`).
 */
internal val ACTION_MENU_CONTROLS: Map<SearchDomain.AddedAction, MenuControl> =
    mapOf(
        SearchDomain.AddedAction.VoiceSwitch to MenuControl.Voice,
        SearchDomain.AddedAction.NotificationsSwitch to MenuControl.Notifications,
        SearchDomain.AddedAction.SoundVolume to MenuControl.SoundVolume,
        SearchDomain.AddedAction.PeriodSleepSchedule to MenuControl.SleepSchedule,
        SearchDomain.AddedAction.ClaudeLogsDirectory to MenuControl.ClaudeLogsDirectory,
        SearchDomain.AddedAction.ClaudeSoundsVolume to MenuControl.ClaudeSoundsVolume,
        SearchDomain.AddedAction.MuteSwitch to MenuControl.MuteAll,
        SearchDomain.AddedAction.LookAwayNowControl to MenuControl.LookAwayNow,
        SearchDomain.AddedAction.SwitchTaskControl to MenuControl.SwitchTask,
        SearchDomain.AddedAction.SleepWorkControl to MenuControl.SleepWork,
        SearchDomain.AddedAction.AwayControl to MenuControl.Away,
        SearchDomain.AddedAction.OnlineControl to MenuControl.Online,
        SearchDomain.AddedAction.AutoScheduleControl to MenuControl.AutoSchedule,
        SearchDomain.AddedAction.RemindersControl to MenuControl.Reminders,
        SearchDomain.AddedAction.ScreenBreaksControl to MenuControl.ScreenBreaks,
        SearchDomain.AddedAction.CalendarDisplayControl to MenuControl.CalendarDisplay,
        SearchDomain.AddedAction.PlanTimeLimitControl to MenuControl.PlanTimeLimit,
        SearchDomain.AddedAction.MinimumTimeWeightControl to MenuControl.MinimumTimeWeight,
        SearchDomain.AddedAction.UserRulesControl to MenuControl.UserRules,
        SearchDomain.AddedAction.GeneratedScriptControl to MenuControl.GeneratedScript,
        SearchDomain.AddedAction.SupabaseUsageControl to MenuControl.SupabaseUsage,
        SearchDomain.AddedAction.MemoryLimitsControl to MenuControl.MemoryLimits,
        SearchDomain.AddedAction.ServerControl to MenuControl.Server,
        SearchDomain.AddedAction.PopupsFarFromBottomRightControl to MenuControl.PopupsFarFromBottomRight,
        SearchDomain.AddedAction.ModeIntensiveWhenScreenOnControl to MenuControl.ModeIntensiveWhenScreenOn,
        SearchDomain.AddedAction.ModeReadingABookControl to MenuControl.ModeReadingABook,
        SearchDomain.AddedAction.ModeLessIntensiveWhenScreenOnControl to MenuControl.ModeLessIntensiveWhenScreenOn,
        SearchDomain.AddedAction.ModeLessIntensiveControl to MenuControl.ModeLessIntensive,
        SearchDomain.AddedAction.ModeInactivityControl to MenuControl.ModeInactivity,
    )

/**
 * User rule 2026-11-12: the calendar element's actions that are the account's switches the calendar window held —
 * drawn by the menu's own code, as the app settings' are ([ACTION_MENU_CONTROLS]).
 */
internal val CALENDAR_ACTION_CONTROLS: Map<SearchDomain.AddedAction, MenuControl> =
    mapOf(
        SearchDomain.AddedAction.CalendarAutoSchedule to MenuControl.AutoSchedule,
        SearchDomain.AddedAction.CalendarReminders to MenuControl.Reminders,
        SearchDomain.AddedAction.CalendarScreenBreaks to MenuControl.ScreenBreaks,
        SearchDomain.AddedAction.CalendarPlanTimeLimit to MenuControl.PlanTimeLimit,
        SearchDomain.AddedAction.CalendarMinimumTimeWeight to MenuControl.MinimumTimeWeight,
        SearchDomain.AddedAction.CalendarRules to MenuControl.UserRules,
        SearchDomain.AddedAction.CalendarGeneratedScript to MenuControl.GeneratedScript,
        SearchDomain.AddedAction.CalendarSleepSchedule to MenuControl.SleepSchedule,
    )

/** The calendar element's actions that are parts of the calendar itself, drawn by `App` ([LocalCalendarElement]). */
private val CALENDAR_ACTION_PARTS: Map<SearchDomain.AddedAction, CalendarPart> =
    mapOf(
        SearchDomain.AddedAction.CalendarGrid to CalendarPart.Grid,
        SearchDomain.AddedAction.CalendarDay to CalendarPart.Day,
        SearchDomain.AddedAction.CalendarDisplay to CalendarPart.Display,
        SearchDomain.AddedAction.CalendarLocks to CalendarPart.Locks,
    )

/**
 * User rule 2026-10-08 (anomaly: a right-click on an action in customize mode did nothing): **an action of the Search
 * window can be added to the lateral menu** — with this window's configuration as it stands, its added elements
 * included, so the item acts on THOSE elements. Named after the action, and after the element when there is one.
 */
@Composable
private fun AddableAction(
    action: SearchDomain.AddedAction,
    added: List<SearchDomain.Result>,
    config: SearchDomain.Config,
    content: @Composable () -> Unit,
) {
    MenuAddableBox(
        key = action,
        onAdd = { customizer ->
            val control = ACTION_MENU_CONTROLS[action] ?: CALENDAR_ACTION_CONTROLS[action]
            if (control != null) {
                customizer.add(control)
            } else {
                val reached = added.filter { action.section == null || SearchDomain.actionKindOf(it) == action.section || it.kind == action.section }
                val title = action.label + (reached.singleOrNull()?.let { "  ·  " + it.name } ?: "")
                // The item acts on the elements of the group it was taken from, not on the whole list.
                customizer.addAction(action.name, title, config.copy(added = added.map(SearchDomain::keyOf)).encode())
            }
        },
        modifier = Modifier.fillMaxWidth(),
        content = content,
    )
}

/**
 * User rule 2026-10-08: **an action of the Search window, as an item of the lateral menu** ([CustomMenuButton.action])
 * — its own editor ([AddedActionEditor]) over the elements the item was added with ([configText], that window's
 * configuration then), read against the account as it is NOW. *"If then the button or field can't do anything, for
 * example it is the button 'duplicate' for a task that doesn't exist anymore, then the button is grayed"*:
 * [SearchDomain.actionCanAct] — greyed, and deaf to a press.
 */
@Composable
internal fun MenuActionItem(
    state: SchedulerState,
    actionName: String,
    title: String,
    configText: String?,
    onConfigChange: (String) -> Unit,
    handlers: AddedActionHandlers,
    onIntent: (SchedulerIntent) -> Unit,
    nowMillis: () -> Long,
    onOpen: (SearchDomain.Result) -> Unit,
) {
    val action = SearchDomain.AddedAction.entries.firstOrNull { it.name == actionName } ?: return
    val config = remember(configText) { SearchDomain.Config.decode(configText) ?: SearchDomain.Config() }
    // Walked when the account changes, as the Search window's own added list is.
    val added =
        remember(state.tasks, state.cells, state.lists, state.alarms, state.timers, state.chores, state.categories, config.added) {
            SearchDomain.resolve(state, config.added, claudeLogs = handlers.claudeLogs())
        }
    val can = SearchDomain.reachOf(action.section, added) > 0
    val run = { command: SearchDomain.AddedCommand ->
        SearchDomain.addedIntents(state, added, command, nowMillis()).forEach(onIntent)
    }
    Column(
        modifier = Modifier.fillMaxWidth().greyedAndDeaf(!can),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            title.ifBlank { action.label },
            style = MaterialTheme.typography.labelMedium,
            maxLines = 2,
        )
        // The editor is the Search window's: compact, and cut at the menu's width rather than squeezed.
        Box(Modifier.fillMaxWidth().cutAtBounds()) {
            CompactFields {
                AddedActionEditor(
                    state, action, added, config, { onConfigChange(it.encode()) }, handlers, run, nowMillis,
                    onOpenEach = { added.forEach(onOpen) }, onClear = null,
                )
            }
        }
    }
}

/**
 * The control of one action — every one of them acts on the added elements of its kind. **Its blocks stand one under the
 * other wherever it is held** (anomaly 2026-11-02: *"the Lowest countdown group title is overlapped by the text of the
 * group"*): many actions draw several, and a caller's `Box` laid them on one another — a title line under what follows
 * it in the section, every such action as an item of the lateral menu. So the column is here, not in each caller.
 * `ActionEditorLayoutTest`.
 */
@Composable
private fun AddedActionEditor(
    state: SchedulerState,
    action: SearchDomain.AddedAction,
    added: List<SearchDomain.Result>,
    config: SearchDomain.Config,
    onConfigChange: (SearchDomain.Config) -> Unit,
    handlers: AddedActionHandlers,
    run: (SearchDomain.AddedCommand) -> Unit,
    nowMillis: () -> Long,
    onOpenEach: () -> Unit,
    /** Takes the elements off the added elements list; null where there is no list to take them off (the lateral menu). */
    onClear: (() -> Unit)?,
    /** The action's title is the editor's to write, for the ones that put buttons beside it; else its caller wrote it. */
    titled: Boolean = false,
    /** The action's row ([SearchDomain.microGroupId]), which its children rows are known under; the menu's item has its own. */
    rowId: String = "menu/" + action.name,
) {
    Column(verticalArrangement = Arrangement.spacedBy(COMPACT_ROW_GAP)) {
        AddedActionBlocks(state, action, added, config, onConfigChange, handlers, run, nowMillis, onOpenEach, onClear, titled, rowId)
    }
}

/** What [AddedActionEditor] draws: as many blocks as the action has, so never called but from it. */
@Composable
private fun AddedActionBlocks(
    state: SchedulerState,
    action: SearchDomain.AddedAction,
    added: List<SearchDomain.Result>,
    config: SearchDomain.Config,
    onConfigChange: (SearchDomain.Config) -> Unit,
    handlers: AddedActionHandlers,
    run: (SearchDomain.AddedCommand) -> Unit,
    nowMillis: () -> Long,
    onOpenEach: () -> Unit,
    onClear: (() -> Unit)?,
    titled: Boolean,
    rowId: String,
) {
    val taskIds = SearchDomain.addedTaskIds(state, added)
    val tasks = taskIds.mapNotNull { state.tasks[it] }
    fun idsOf(kind: SearchDomain.Kind) =
        added.filterIsInstance<SearchDomain.ItemResult>().filter { it.kind == kind }.mapTo(HashSet()) { it.id }
    when (action) {
        // User rule 2026-11-04: a control of the lateral menu, as its setting's action — drawn by the menu's own code.
        SearchDomain.AddedAction.LookAwayNowControl, SearchDomain.AddedAction.SwitchTaskControl,
        SearchDomain.AddedAction.SleepWorkControl, SearchDomain.AddedAction.AwayControl,
        SearchDomain.AddedAction.AutoScheduleControl, SearchDomain.AddedAction.RemindersControl,
        SearchDomain.AddedAction.ScreenBreaksControl, SearchDomain.AddedAction.CalendarDisplayControl,
        SearchDomain.AddedAction.PlanTimeLimitControl, SearchDomain.AddedAction.MinimumTimeWeightControl,
        SearchDomain.AddedAction.UserRulesControl, SearchDomain.AddedAction.GeneratedScriptControl,
        SearchDomain.AddedAction.SupabaseUsageControl, SearchDomain.AddedAction.MemoryLimitsControl,
        SearchDomain.AddedAction.ServerControl,
        SearchDomain.AddedAction.PopupsFarFromBottomRightControl,
        SearchDomain.AddedAction.ModeIntensiveWhenScreenOnControl, SearchDomain.AddedAction.ModeReadingABookControl,
        SearchDomain.AddedAction.ModeLessIntensiveWhenScreenOnControl, SearchDomain.AddedAction.ModeLessIntensiveControl,
        SearchDomain.AddedAction.ModeInactivityControl,
        ->
            ACTION_MENU_CONTROLS[action]?.let { control ->
                LocalMenuControlHost.current?.let { host -> MenuControlItem(control, null, host) }
            }
        // User rule 2026-11-25: the Online window is no more — what it showed is this action ([LocalOnlineContent]); the
        // menu's item opens the Search window holding it.
        SearchDomain.AddedAction.OnlineControl -> LocalOnlineContent.current?.invoke()
        // User rule 2026-11-25: the Default sub-tree window is no more — its switch and its tree are these two actions.
        SearchDomain.AddedAction.DefaultSubtreeApplied ->
            CompactSwitch(
                checked = state.defaultSubtreeEnabled,
                onCheckedChange = { run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetDefaultSubtreeEnabled(it))) },
            )
        SearchDomain.AddedAction.DefaultSubtreeTree -> LocalDefaultSubtreeContent.current?.invoke()
        // User rule 2026-11-12: the calendar element — the calendar and its view, drawn by `App` for this window; and the
        // account's switches the calendar window held, by the menu's code.
        SearchDomain.AddedAction.CalendarGrid, SearchDomain.AddedAction.CalendarDay, SearchDomain.AddedAction.CalendarDisplay,
        SearchDomain.AddedAction.CalendarLocks,
        -> CALENDAR_ACTION_PARTS[action]?.let { part -> LocalCalendarElement.current?.invoke(part) }
        SearchDomain.AddedAction.CalendarAutoSchedule, SearchDomain.AddedAction.CalendarReminders,
        SearchDomain.AddedAction.CalendarScreenBreaks, SearchDomain.AddedAction.CalendarPlanTimeLimit,
        SearchDomain.AddedAction.CalendarMinimumTimeWeight, SearchDomain.AddedAction.CalendarSleepSchedule,
        SearchDomain.AddedAction.CalendarRules, SearchDomain.AddedAction.CalendarGeneratedScript,
        ->
            CALENDAR_ACTION_CONTROLS[action]?.let { control ->
                LocalMenuControlHost.current?.let { host -> MenuControlItem(control, null, host) }
            }
        // User rule 2026-10-13: the two buttons about the group's elements as rows of the list, in ONE micro group —
        // the first of every group of elements ([SearchDomain.actionGroups]).
        // User 2026-12-12: in an actions section its buttons are rows under it ([SUB_ROW_ACTIONS]); here, what a lateral-menu
        // item made from it ("menu/…") and a pair's "states" row ("/context/") draw.
        SearchDomain.AddedAction.OpenEach ->
            if (rowId.startsWith("menu/") || "/context/" in rowId) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                FrameButton(if (added.size == 1) "Open" else "Open all", enabled = added.isNotEmpty(), onClick = onOpenEach)
                if (onClear != null) FrameButton("Remove from list", enabled = added.isNotEmpty(), onClick = onClear)
            }
        // No longer listed ([SearchDomain.RETIRED_ACTIONS]): what an item of the lateral menu made from it still draws.
        SearchDomain.AddedAction.ClearList ->
            FrameButton("Remove from list", enabled = added.isNotEmpty() && onClear != null, onClick = { onClear?.invoke() })
        // A creation row leads to every element of the kind it makes: one button per kind among the added rows.
        SearchDomain.AddedAction.CreationSearchAll -> {
            val kinds = SearchDomain.creationKinds(added)
            if (kinds.isEmpty()) {
                NoteText("No creation row is added.", color = MaterialTheme.colorScheme.onSurface)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                kinds.forEach { kind -> FrameButton("Every " + kind.label) { handlers.onOpenKindSearch(kind) } }
            }
        }
        // The calendar's "add…": where its start and end say ([CalendarPlacementEditor]).
        SearchDomain.AddedAction.PlaceOnCalendar ->
            CalendarPlacementEditor(state, added, config, onConfigChange, handlers, run, nowMillis)
        SearchDomain.AddedAction.DragOnCalendar -> CalendarDragEditor(state, added, config, handlers, nowMillis)
        // User rule 2026-10-11: the blocks themselves, picked from a check-box list and edited in place
        // ([CalendarBlocksEditor]) — it was a button opening another Search window on them.
        SearchDomain.AddedAction.CalendarBlocks -> CalendarBlocksEditor(state, added, config, onConfigChange, handlers, run, nowMillis)
        SearchDomain.AddedAction.ElementParents -> ElementParentsEditor(state, added, config, onConfigChange, run, rowId)
        // User rule 2026-11-19: the md elements associated with the added elements, and the md element's own actions.
        SearchDomain.AddedAction.ElementMd -> MdElementsEditor(state, added, run)
        SearchDomain.AddedAction.ElementDisplayMode -> DisplayModeChips(state, added, run)
        SearchDomain.AddedAction.ElementAssociations -> AssociationsField(state, added, run, rowId)
        SearchDomain.AddedAction.ElementAssociatedIn -> AssociatedInField(state, added, run, rowId)
        SearchDomain.AddedAction.ElementTitledLists -> ElementListsEditor(state, added, run, rowId)
        SearchDomain.AddedAction.ElementAllCategories -> CategoriesField(state, added, run, rowId)
        SearchDomain.AddedAction.ElementSubList -> SubListField(state, added, run, rowId)
        SearchDomain.AddedAction.ElementQuickAdd -> QuickAddField(state, added.map(SearchDomain::keyOf), run, rowId)
        SearchDomain.AddedAction.ElementNever -> GraphRulesFields(state, added, run, rowId)
        SearchDomain.AddedAction.ElementInCategory -> CategoryMembersField(state, added, run, rowId)
        SearchDomain.AddedAction.ElementPriority -> ElementPriorityEditor(state, added, run)
        SearchDomain.AddedAction.ElementTimers -> ElementTimersEditor(state, added, handlers, run, rowId)
        SearchDomain.AddedAction.MdText -> MdTextEditor(state, added, run)
        SearchDomain.AddedAction.AudioSource -> AudioSourceEditor(state, added, run)
        SearchDomain.AddedAction.AudioCut -> AudioCutEditor(state, added, run)
        SearchDomain.AddedAction.AudioListen -> AudioListenButtons(state, added, run)
        SearchDomain.AddedAction.AudioPlaylists -> AudioPlaylistsEditor(state, added, run)
        SearchDomain.AddedAction.PlaylistPlay -> PlaylistPlayer(state, added, run)
        SearchDomain.AddedAction.PlaylistAudios -> PlaylistAudiosEditor(state, added, run)
        SearchDomain.AddedAction.PlaylistRandom -> PlaylistSwitch(state, added, run, { it.random }) { p, on -> p.copy(random = on) }
        SearchDomain.AddedAction.PlaylistEarbuds -> PlaylistSwitch(state, added, run, { it.onlyWithEarbuds }) { p, on -> p.copy(onlyWithEarbuds = on) }
        SearchDomain.AddedAction.BedtimeControl -> BedtimeEditor(state, run)
        SearchDomain.AddedAction.MdAskClaude -> MdAskClaudeButton(state, added)
        // Retired ([SearchDomain.RETIRED_ACTIONS]): what an item of the lateral menu made from one before still draws.
        SearchDomain.AddedAction.MdAssociated -> AssociationsField(state, added.filter { it.kind == SearchDomain.Kind.Md }, run, rowId)
        SearchDomain.AddedAction.ElementAddParent -> ElementParentEditor(state, added, config, run)
        SearchDomain.AddedAction.ElementRemoveParent -> {
            val children = added.map(SearchDomain::keyOf)
            val categories = state.categories.mapTo(HashSet()) { org.example.project.scheduler.domain.ElementTree.categoryKey(it.id) }
            val parents = children.flatMap { org.example.project.scheduler.domain.ElementTree.parentsOf(state, it) }.distinct().filterNot { it in categories }
            ElementChooser("search/element-remove-parent", SearchDomain.resolve(state, parents, { emptyMap() }).map { SearchDomain.keyOf(it) to it.name }) {
                run(SearchDomain.AddedCommand.ElementParent(it, on = false))
            }
        }
        SearchDomain.AddedAction.ElementAddCategory ->
            ElementChooser(
                "search/element-add-category",
                state.categories.filter { it.kind == org.example.project.scheduler.model.CategoryKind.TaskId }.sortedBy { it.title.lowercase() }
                    .map { org.example.project.scheduler.domain.ElementTree.categoryKey(it.id) to it.title },
                // User 2026-12-01: a name no category has makes it, given at once.
                onCreate = { run(SearchDomain.AddedCommand.NewCategory(it)) },
            ) { run(SearchDomain.AddedCommand.ElementParent(it, on = true)) }
        // User 2026-12-01: what the category sets in every context it is given, in a configurations tree of its own.
        SearchDomain.AddedAction.CategoryContextSettings -> {
            val contexts = org.example.project.scheduler.domain.ContextDomain
            val ids = idsOf(SearchDomain.Kind.Category).toList()
            val shown = ids.firstOrNull()?.let { contexts.categorySettingsOf(state.contextDefaults, it) } ?: SearchDomain.Config()
            ConfigurationTreeOf(state, shown, { next ->
                val defaults = ids.fold(state.contextDefaults) { acc, id ->
                    val own = contexts.categorySettingsOf(acc, id) ?: SearchDomain.Config()
                    contexts.withCategorySettings(acc, id, contexts.withChange(own, shown, next))
                }
                if (defaults != state.contextDefaults) run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetContextDefaults(defaults)))
            }, nowMillis)
        }
        // User 2026-12-01: the added contexts' own configurations, a change made in each of them field by field.
        SearchDomain.AddedAction.ContextSettings -> {
            val contexts = org.example.project.scheduler.domain.ContextDomain
            val ids = idsOf(SearchDomain.Kind.Context).toList()
            val effective = contexts.effectiveDefaults(state)
            val shown = ids.firstOrNull()?.let { contexts.configOf(effective, it) } ?: SearchDomain.Config()
            ConfigurationTreeOf(state, shown, { next ->
                val defaults = ids.fold(state.contextDefaults) { acc, id ->
                    contexts.written(acc, id, contexts.withChange(contexts.configOf(acc, id), shown, next))
                }
                if (defaults != state.contextDefaults) run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetContextDefaults(defaults)))
            }, nowMillis)
        }
        SearchDomain.AddedAction.ElementRemoveCategory -> {
            val carried = added.flatMapTo(HashSet()) { org.example.project.scheduler.domain.ElementTree.parentsOf(state, SearchDomain.keyOf(it)) }
            ElementChooser(
                "search/element-remove-category",
                state.categories.map { org.example.project.scheduler.domain.ElementTree.categoryKey(it.id) to it.title }.filter { it.first in carried }.sortedBy { it.second.lowercase() },
            ) { run(SearchDomain.AddedCommand.ElementParent(it, on = false)) }
        }
        // User 2026-12-01: the added tasks' name, and "back to the default name" ([TaskNaming.defaultNameOf]).
        SearchDomain.AddedAction.TaskName -> {
            val shared = tasks.map { it.title }.distinct().singleOrNull()
            val system = org.example.project.scheduler.domain.TaskNaming.system(state.newTaskDefaults.naming, 0)
            // Each its own default name, given one after the other: two tasks given it are "New task" and "New task 2".
            val defaults = kotlin.run {
                val ids = tasks.mapTo(HashSet()) { it.id }
                val taken = state.tasks.values.filter { it.id !in ids }.mapTo(ArrayList()) { it.title }
                tasks.associate { task ->
                    val name = org.example.project.scheduler.domain.TaskNaming.name(system, taken)
                    taken += name
                    task.id to name
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        CommitTextField(
                            value = shared.orEmpty(),
                            placeholder = if (tasks.size > 1 && shared == null) "several names" else "",
                            enabled = tasks.isNotEmpty(),
                        ) { text ->
                            val title = text.trim()
                            // A blank name is how a tree's cell deletes; here it is no name: nothing is written.
                            if (title.isNotEmpty()) {
                                tasks.filter { it.title != title }.forEach { run(SearchDomain.AddedCommand.Raw(SchedulerIntent.RenameTask(it.id, title))) }
                            }
                        }
                    }
                    FrameButton("back to the default name", enabled = tasks.any { defaults[it.id] != it.title }) {
                        tasks.forEach { task ->
                            defaults[task.id]?.takeIf { it != task.title }?.let { run(SearchDomain.AddedCommand.Raw(SchedulerIntent.RenameTask(task.id, it))) }
                        }
                    }
                }
                Text(
                    "The default name is the one the naming system of a new task gives (\u201c" + system + "\u201d): " +
                        "Default configuration of a new task \u203a Name of a new task.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // User 2026-12-01: the naming system of a new task and its chain of defaults, each level a field and its way back.
        SearchDomain.AddedAction.TaskNewName -> {
            val naming = state.newTaskDefaults.naming
            fun write(next: List<String?>) =
                run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetNewTaskDefaults(state.newTaskDefaults.copy(naming = next))))
            // Every level the user gave a system of its own, and the one after the last: there is always a default to change.
            val shown = maxOf(2, naming.indexOfLast { it != null } + 2).coerceAtMost(org.example.project.scheduler.domain.TaskNaming.MAX_LEVELS)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (level in 0 until shown) {
                    val own = org.example.project.scheduler.domain.TaskNaming.isOwn(naming, level)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(org.example.project.scheduler.domain.TaskNaming.levelLabel(level), style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(150.dp))
                        Box(Modifier.weight(1f)) {
                            CommitTextField(value = org.example.project.scheduler.domain.TaskNaming.system(naming, level), placeholder = "", enabled = true) { text ->
                                write(org.example.project.scheduler.domain.TaskNaming.withLevel(naming, level, text))
                            }
                        }
                        FrameButton("back to its default", enabled = own) { write(org.example.project.scheduler.domain.TaskNaming.withLevel(naming, level, null)) }
                    }
                    Text(
                        if (own) "its own" else "follows its default, the row below",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 158.dp),
                    )
                }
                Text(
                    "Below the last row: the app\u2019s, \u201c" + org.example.project.scheduler.domain.TaskNaming.APP_NAMING + "\u201d. " +
                        "{n} in a name is a number: \u201cTask {n}\u201d names Task 1, Task 2\u2026; without it, a second one ends in \u201c 2\u201d.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // User 2026-12-01: the categories a new task is given ("can use token" by default).
        SearchDomain.AddedAction.TaskNewCategories -> {
            val chosen = state.newTaskDefaults.categoryIds
            fun write(next: List<String>) =
                run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetNewTaskDefaults(state.newTaskDefaults.copy(categoryIds = next))))
            CategoryList(
                cellId = "search/task-new-categories",
                chosen = chosen.mapNotNull { id -> state.categoryById(CategoryId(id)) }.map { it.id to it.title },
                options = state.categories.filter { it.kind == org.example.project.scheduler.model.CategoryKind.TaskId && it.id.value !in chosen }
                    .sortedBy { it.title.lowercase() }.map { it.id to it.title },
                onAdd = { write(chosen + it.value) },
                onRemove = { write(chosen - it.value) },
            )
        }
        // User 2026-12-01: the categories of tasks the quotas carrying the added categories progress on.
        SearchDomain.AddedAction.CategoryQuotasProgressOn -> {
            val categories = SearchDomain.addedIds(added, SearchDomain.Kind.Category).mapNotNull { state.categoryById(CategoryId(it)) }
            val shared = categories.map { it.quotasProgressOn }.distinct().singleOrNull()
            fun write(next: List<CategoryId>) =
                run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetCategoryQuotasProgressOn(categories.map { it.id }, next)))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (categories.size > 1 && shared == null) {
                    Text(
                        "They differ: what is chosen here is given to them all.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val on = shared.orEmpty()
                CategoryList(
                    cellId = "search/category-quotas-on",
                    chosen = on.mapNotNull { state.categoryById(it) }.map { it.id to it.title },
                    options = state.categories.filter { c -> c.id !in on && categories.none { it.id == c.id } }
                        .sortedBy { it.title.lowercase() }.map { it.id to it.title },
                    onAdd = { write(on + it) },
                    onRemove = { write(on - it) },
                )
                Text(
                    if (on.isEmpty()) "Its quotas progress whatever is done." else "Its quotas move only while a task of these is on the line.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // User 2027-01-01: the quotas that stand still while a task of the added categories is on the line.
        SearchDomain.AddedAction.CategoryStopsQuotas -> {
            val categories = SearchDomain.addedIds(added, SearchDomain.Kind.Category).mapNotNull { state.categoryById(CategoryId(it)) }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                for (quota in state.quotas) {
                    val stopping = categories.count { quota.id in it.stopsQuotas }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.callerRow(0, SearchDomain.AddedAction.CategoryStopsQuotas.name + "/" + quota.id),
                    ) {
                        androidx.compose.material3.Switch(
                            checked = categories.isNotEmpty() && stopping == categories.size,
                            enabled = categories.isNotEmpty(),
                            onCheckedChange = { on ->
                                // Each category keeps what it says of the other quotas.
                                for (category in categories) {
                                    val next = if (on) category.stopsQuotas + quota.id else category.stopsQuotas - quota.id
                                    run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetCategoryStopsQuotas(listOf(category.id), next)))
                                }
                            },
                        )
                        Text(
                            quota.title.ifBlank { quota.id } + (if (stopping in 1 until categories.size) " (mixed)" else ""),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Text(
                    if (state.quotas.isEmpty()) "There is no quota." else "A quota that is on stands still while a task of this category is on the line.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        SearchDomain.AddedAction.TaskAddCategory, SearchDomain.AddedAction.TaskAddCategoryUnder -> {
            val underToo = action == SearchDomain.AddedAction.TaskAddCategoryUnder
            CategoryChooser(
                cellId = if (underToo) "search/task-add-category-under" else "search/task-add-category",
                // A task cell category is given to one occurrence ("Task cell categories"), never to a task.
                options = state.categories.filter { it.kind == org.example.project.scheduler.model.CategoryKind.TaskId }
                    .sortedBy { it.title.lowercase() }.map { it.id to it.title },
                enabled = tasks.isNotEmpty(),
                // User 2026-12-09: a name no category has makes it, given at once — the element's "Add a category" does.
                onCreate = { run(SearchDomain.AddedCommand.NewTaskCategory(it, underToo)) },
            ) { run(SearchDomain.AddedCommand.Category(it, carried = true, underToo = underToo)) }
        }
        // Only the categories an added task carries (or, from its branch, a task under it): the others have nothing to take off.
        SearchDomain.AddedAction.TaskRemoveCategory, SearchDomain.AddedAction.TaskRemoveCategoryUnder -> {
            val underToo = action == SearchDomain.AddedAction.TaskRemoveCategoryUnder
            val carried = SearchDomain.categoryTargets(state, tasks.map { it.id }, underToo)
                .flatMapTo(HashSet()) { state.tasks[it]?.categoryIds.orEmpty() }
            CategoryChooser(
                cellId = if (underToo) "search/task-remove-category-under" else "search/task-remove-category",
                options = state.categories.filter { it.id in carried }.sortedBy { it.title.lowercase() }.map { it.id to it.title },
                enabled = carried.isNotEmpty(),
            ) { run(SearchDomain.AddedCommand.Category(it, carried = false, underToo = underToo)) }
        }
        SearchDomain.AddedAction.TaskMinimumTime -> {
            // The value the tasks share, when they share one, is what the field starts from.
            val shared = tasks.map { it.minimumMinutes }.distinct().singleOrNull()
            var draft by remember(shared) { mutableStateOf(shared?.toString().orEmpty()) }
            val minutes = draft.trim().toIntOrNull()?.takeIf { it >= 0 }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { typed -> draft = typed.filter { it.isDigit() }.take(5) },
                    singleLine = true,
                    placeholder = { Text(if (shared == null && tasks.isNotEmpty()) "mixed" else "min") },
                    modifier = Modifier.width(110.dp),
                )
                Text("min", style = MaterialTheme.typography.bodyMedium)
                FrameButton("Apply", enabled = minutes != null && tasks.any { it.minimumMinutes != minutes }) {
                    minutes?.let { run(SearchDomain.AddedCommand.MinimumTime(it)) }
                }
            }
        }
        // --- A task cell's right-click menu ----------------------------------------------------------
        // Starting, revealing and locking the calendar are about ONE task: offered when the list holds exactly one.
        SearchDomain.AddedAction.TaskStartNow -> {
            val placeable = taskIds.filter { SchedulerDomain.isPlaceableTask(state, it) }
            OneTaskButton("Start", placeable) { handlers.onStartNow(it) }
        }
        SearchDomain.AddedAction.TaskEdit ->
            FrameButton(if (taskIds.size == 1) "Edit" else "Edit ${taskIds.size}", enabled = taskIds.isNotEmpty()) {
                taskIds.forEach(handlers.onEdit)
            }
        SearchDomain.AddedAction.TaskGoToTree -> OneTaskButton("Go", taskIds) { handlers.onGoToTaskTree(it) }
        SearchDomain.AddedAction.TaskDefaultSubtree -> FrameButton("Open") { handlers.onOpenDefaultSubtree() }
        SearchDomain.AddedAction.TaskGoToCalendar -> {
            val calendar = LocalCalendarGoTo.current
            val single = taskIds.singleOrNull()
            val reach = remember(single, calendar) { single?.let { calendar?.reach(it) } }
            when {
                calendar == null || reach == null -> OneTaskButton("Go", taskIds) {}
                reach == CalendarLockDomain.Reach.None ->
                    NoteText("No panel of it can come")
                else -> FrameButton(if (reach == CalendarLockDomain.Reach.Pending) "Go (being placed)" else "Go") { single?.let(calendar.go) }
            }
        }
        SearchDomain.AddedAction.TaskCopyIds -> {
            val ids = taskIds.filter(SchedulerDomain::isUserTaskId)
            FrameButton(if (ids.size == 1) "Copy" else "Copy ${ids.size}", enabled = ids.isNotEmpty()) {
                writeSystemClipboardText(ids.joinToString("\n") { SchedulerDomain.TASK_ID_REFERENCE_PREFIX + it.value })
            }
        }
        // The entries that act on a CELL act on each task's first live one; a task no cell holds has none.
        // User rule 2026-11-25: the calendar block editors' fields, over the checked blocks.
        SearchDomain.AddedAction.BlockTask, SearchDomain.AddedAction.BlockPins, SearchDomain.AddedAction.BlockRepeat,
        SearchDomain.AddedAction.BlockOpenBounds, SearchDomain.AddedAction.BlockReminderTag, SearchDomain.AddedAction.BlockCategories ->
            CheckedBlocksActionEditor(state, action, added, config, nowMillis) { run(SearchDomain.AddedCommand.Raw(it)) }
        // User rule 2026-11-25: the Task relations window's buttons, over the added pairs.
        SearchDomain.AddedAction.TaskRelationKeep, SearchDomain.AddedAction.TaskRelationDrop -> {
            val keys = added.filterIsInstance<SearchDomain.ItemResult>().filter { it.kind == SearchDomain.Kind.TaskRelation }.mapNotNull { SearchDomain.relationKeyOf(it.id) }
            val kept = remember(state.taskRelations, keys) {
                org.example.project.scheduler.domain.TaskRelationsDomain.rows(state).filter { it.kept }.mapTo(HashSet()) { it.key }
            }
            val keep = action == SearchDomain.AddedAction.TaskRelationKeep
            val acted = keys.filter { (it in kept) != keep }
            FrameButton(if (keep) "Keep" else "Strike off", enabled = acted.isNotEmpty()) {
                acted.forEach { key ->
                    run(
                        SearchDomain.AddedCommand.Raw(
                            if (keep) SchedulerIntent.KeepTaskRelation(key.taskId, key.relativeTo)
                            else SchedulerIntent.DropTaskRelation(key.taskId, key.relativeTo),
                        ),
                    )
                }
            }
        }
        // User rule 2026-11-25: the deep copy window's controls, each a row of the "Deep copy" group.
        SearchDomain.AddedAction.TaskDeepCopy, SearchDomain.AddedAction.DeepCopyMaxDepth, SearchDomain.AddedAction.DeepCopyWholeSubtree,
        SearchDomain.AddedAction.DeepCopyIds, SearchDomain.AddedAction.DeepCopyTitles, SearchDomain.AddedAction.DeepCopyWeightTables, SearchDomain.AddedAction.DeepCopyPercentages,
        SearchDomain.AddedAction.DeepCopyMinimumTime, SearchDomain.AddedAction.DeepCopyText, SearchDomain.AddedAction.DeepCopyExcludeTitle,
        SearchDomain.AddedAction.DeepCopyPath, SearchDomain.AddedAction.DeepCopyReset ->
            DeepCopyActionEditor(state, action, added) { run(SearchDomain.AddedCommand.Raw(it)) }
        SearchDomain.AddedAction.TaskCollapseSubtrees ->
            FrameButton("Collapse", enabled = SearchDomain.addedTaskCells(state, added).isNotEmpty()) {
                run(SearchDomain.AddedCommand.CollapseSubtrees)
            }
        SearchDomain.AddedAction.TaskAddDefaultSubtree ->
            if (state.defaultSubtreeIsEmpty) {
                NoteText("No default sub-tree")
            } else {
                FrameButton("Add", enabled = SearchDomain.addedTaskCells(state, added).isNotEmpty()) {
                    run(SearchDomain.AddedCommand.AddDefaultSubtree)
                }
            }
        // --- The task edit window's sections ---------------------------------------------------------
        SearchDomain.AddedAction.TaskAddUnder -> AddUnderEditor(state, taskIds, run)
        SearchDomain.AddedAction.TaskInputs ->
            TaskInputsEditor(state, taskIds) { run(SearchDomain.AddedCommand.Raw(it)) }
        SearchDomain.AddedAction.TaskResilience -> ResilienceEditor(state, added, config, onConfigChange, run)
        SearchDomain.AddedAction.TaskScheduleUnit -> ScheduleUnitActionEditor(state, added, run)
        // User rule 2026-11-20: the weight table of each sub-list an added task stands in, and each added task's relative
        // priority — their windows' own drawings, unframed: what the default presence ratio target evolutions read.
        // User rule 2026-12-01: rows under the action ([SUB_ROW_ACTIONS], [org.example.project.scheduler.ui.priorityWeightSubRows]).
        SearchDomain.AddedAction.TaskPriorityWeights -> Unit
        SearchDomain.AddedAction.TaskRelativePriority -> {
            val cells = SearchDomain.addedTaskCells(state, added)
            CategoryPriorityRows(state, added, run)
            if (cells.isEmpty()) NoteText("No added task stands in the tree")
            // User 2026-12-01: a chain cell's percentage opens its sub-list's weights in a pop-up window ([WeightsPopup]).
            androidx.compose.runtime.CompositionLocalProvider(LocalWeightsPopup provides rememberAccountWeightsPopups(state) { run(SearchDomain.AddedCommand.Raw(it)) }) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (cellId in cells) androidx.compose.runtime.key(cellId) {
                    if (cells.size > 1) NoteText(SchedulerDomain.taskTitleLabel(state, state.cells[cellId]?.taskId))
                    org.example.project.scheduler.ui.RelativePriorityWindow(
                        state = state,
                        cellId = cellId,
                        onIntent = { run(SearchDomain.AddedCommand.Raw(it)) },
                        onDismiss = {},
                        onOpenWeightWindow = handlers.onOpenWeightWindow,
                        onOpenRelativePriority = handlers.onOpenRelativePriority,
                        embedded = true,
                    )
                }
            }
            }
        }
        // User rule 2026-11-16: the evolution of a task's presence ratio target and minimum length, formulas of the instant.
        // User rule 2026-11-19: rows only — the evolutions, their tasks, what they are relative to, the periods, the
        // formula, the categories; and what is incoherent.
        SearchDomain.AddedAction.TaskPresenceFormula ->
            EvolutionRows(org.example.project.scheduler.domain.EvolutionTarget.Presence, state, added, rowId) { run(SearchDomain.AddedCommand.Raw(it)) }
        // User rule 2026-11-20: the minimum length target is the same thing — its evolutions, edited in the same rows.
        SearchDomain.AddedAction.TaskMinimumFormula ->
            EvolutionRows(org.example.project.scheduler.domain.EvolutionTarget.Minimum, state, added, rowId) { run(SearchDomain.AddedCommand.Raw(it)) }
        // User rule 2026-11-13: the name of the tree(s) the added tasks belong to — the title of the task at its root.
        SearchDomain.AddedAction.TaskTreeName -> {
            val roots = SearchDomain.treeRootsOf(added).mapNotNull { state.tasks[it] }
            val shared = roots.map { it.title }.distinct().singleOrNull()
            var draft by remember(shared) { mutableStateOf(shared.orEmpty()) }
            Row(Modifier.fitsShownWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    label = { Text("Tree name") },
                    placeholder = { if (shared == null && roots.isNotEmpty()) Text("mixed") },
                    modifier = Modifier.weight(1f),
                )
                FrameButton("Apply", enabled = draft.isNotBlank() && roots.any { it.title != draft }) { run(SearchDomain.AddedCommand.TreeName(draft)) }
            }
        }
        SearchDomain.AddedAction.AlarmOnOff -> {
            // Lit when every added alarm (and the default configuration, where it is added) is in that state.
            val shared = SearchDomain.sharedValue(SearchDomain.addedAlarmsOrDefault(state, added)) { it.enabled }
            Choices(listOf(true, false), shared, { if (it == true) "on" else "off" }) { on ->
                run(SearchDomain.AddedCommand.AlarmsEdit { it.copy(enabled = on == true) })
            }
        }
        SearchDomain.AddedAction.AlarmTimeNow ->
            FrameButton("Now", enabled = added.any { it.kind == SearchDomain.Kind.Alarm }) {
                run(SearchDomain.AddedCommand.AlarmsTimeNow)
            }
        SearchDomain.AddedAction.ReminderTimeNow ->
            FrameButton("Now", enabled = added.any { it.kind == SearchDomain.Kind.Reminder }) {
                run(SearchDomain.AddedCommand.RemindersTimeNow)
            }
        SearchDomain.AddedAction.AlarmTitle, SearchDomain.AddedAction.TimerTitle,
        SearchDomain.AddedAction.ChronoTitle, SearchDomain.AddedAction.ReminderTitle, SearchDomain.AddedAction.QuotaTitle,
        SearchDomain.AddedAction.WorkplaceTitle, SearchDomain.AddedAction.AudioTitle, SearchDomain.AddedAction.PlaylistTitle ->
            SharedTitleField(state, added, SearchDomain.TITLED_KINDS.getValue(action), run)
        // The sound setting's control: the app's global volume. Written on release, so a drag is one write.
        // User rule 2026-10-08: the voice's and the notifications' switches, the lateral menu's own by default — here
        // too, so a menu emptied of them can be given them back ([MenuAddable], while the menu is being customized).
        SearchDomain.AddedAction.VoiceSwitch ->
            androidx.compose.material3.Switch(
                checked = state.notificationVoiceEnabled,
                onCheckedChange = { run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetNotificationVoice(it))) },
                enabled = SearchDomain.appSettingAdded(added, SearchDomain.AppSettingEntry.Voice),
            )
        // User rule 2026-10-18: every sound of the app off on this device — the lateral menu's switch, here too.
        // User rule 2026-11-13: an added search configuration's state in each Search window, by window id.
        SearchDomain.AddedAction.ConfigurationStates -> ConfigurationStatesAction(state, added, handlers.searchWindows(), handlers.claudeLogs())
        // User rule 2026-11-26 (*"when it can be rows it must be rows"*): these four list rows under their row
        // ([SUB_ROW_ACTIONS], [SubRowSpec]) — nothing drawn here.
        SearchDomain.AddedAction.OptionPresences, SearchDomain.AddedAction.ElementPresses, SearchDomain.AddedAction.ElementCallers,
        SearchDomain.AddedAction.ConfigurationContextStates -> Unit
        // User rule 2026-11-13: an action added to the actions section's own list — its contexts, and its state in each.
        SearchDomain.AddedAction.ActionContexts -> Unit
        SearchDomain.AddedAction.MuteSwitch ->
            androidx.compose.material3.Switch(
                checked = state.soundMuted,
                onCheckedChange = { run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetSoundMuted(it))) },
                enabled = SearchDomain.appSettingAdded(added, SearchDomain.AppSettingEntry.Mute),
            )
        SearchDomain.AddedAction.NotificationsSwitch ->
            androidx.compose.material3.Switch(
                checked = state.notificationsEnabled,
                onCheckedChange = handlers.onSetNotificationsEnabled,
                enabled = SearchDomain.appSettingAdded(added, SearchDomain.AppSettingEntry.Notifications),
            )
        SearchDomain.AddedAction.SoundVolume -> run {
            val enabled = SearchDomain.appSettingAdded(added, SearchDomain.AppSettingEntry.Sound)
            var draft by remember(state.soundVolume) { mutableStateOf(state.soundVolume.toFloat()) }
            Row(Modifier.fitsShownWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.Slider(
                    value = draft,
                    onValueChange = { draft = it },
                    onValueChangeFinished = { run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetSoundVolume(draft.toDouble()))) },
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                )
                Text("${SearchDomain.volumePercent(draft.toDouble())} %", style = MaterialTheme.typography.labelMedium)
            }
        }
        SearchDomain.AddedAction.TimerLowestCountdown ->
            LowestCountdownEditor(state, added, config, onConfigChange, handlers, run, nowMillis, action.label.takeIf { titled })
        SearchDomain.AddedAction.TimerRun -> {
            // PRD §18 / `alarms-and-timers.md`: a timer's run IS its countdown — the three fields reading down (and
            // editable, each by its own unit) and Elapsed, the countdown in reverse. Each added timer's own, drawn by
            // the Alarms window's row over the same callbacks; the buttons below them act on every added timer at once.
            // User 2026-12-09 (*"you added the three rows after the 3 line tall row instead of replacing it"*): in an actions
            // section the open row draws nothing — its three rows are under it ([SUB_ROW_ACTIONS]); a pair's "states" row
            // is the countdown and its buttons alone. A lateral-menu item made from it ("menu/…") still draws the whole run.
            if ("/context/" in rowId) TimerPartRows(SearchDomain.addedTimers(state, added), handlers, RunPart.Countdown)
            else if (rowId.startsWith("menu/")) TimerRunBlocks(SearchDomain.addedTimers(state, added), handlers, onStep = { run(SearchDomain.AddedCommand.TimersRun(it)) })
        }
        // User 2026-12-09: "Ends", a row of "Run" ([SearchDomain.PART_ACTIONS]) — its pairs' "states" row.
        SearchDomain.AddedAction.TimerEnds -> TimerPartRows(SearchDomain.addedTimers(state, added), handlers, RunPart.Ends)
        SearchDomain.AddedAction.TimerElapsed -> TimerPartRows(SearchDomain.addedTimers(state, added), handlers, RunPart.Elapsed)
        // User 2026-12-16: a countdown field's value over a pair's timers: their countdown, each field shared or empty.
        SearchDomain.AddedAction.TimerCountdownHours, SearchDomain.AddedAction.TimerCountdownMinutes, SearchDomain.AddedAction.TimerCountdownSeconds ->
            GroupCountdown(SearchDomain.addedTimers(state, added), nowMillis, write = { run(SearchDomain.AddedCommand.Raw(it)) }, run = run, buttons = false)
        // User rule 2026-10-14 (anomaly: the chrono had only three buttons where the timer has its countdown): a chrono's
        // run IS its count — the Alarms window's row, its count and its buttons, each added chrono's own.
        SearchDomain.AddedAction.ChronoRun ->
            ChronoRunBlocks(
                SearchDomain.addedChronos(state, added), handlers, compact = config.compactChronos,
                onCompactChange = { onConfigChange(config.copy(compactChronos = it)) },
                onStep = { run(SearchDomain.AddedCommand.ChronosRun(it)) },
            )
        SearchDomain.AddedAction.ChronoHighestCount ->
            HighestCountEditor(state, added, config, onConfigChange, handlers, run, nowMillis, action.label.takeIf { titled })
        // --- A new element of the kind (in a Search window of its own), and a copy of each added one (joining these) ---
        SearchDomain.AddedAction.TaskNew, SearchDomain.AddedAction.CategoryNew, SearchDomain.AddedAction.PeriodNew,
        SearchDomain.AddedAction.AlarmNew, SearchDomain.AddedAction.TimerNew, SearchDomain.AddedAction.ChronoNew,
        SearchDomain.AddedAction.ReminderNew, SearchDomain.AddedAction.QuotaNew, SearchDomain.AddedAction.ShortcutNew,
        SearchDomain.AddedAction.WorkplaceNew, SearchDomain.AddedAction.MdNew, SearchDomain.AddedAction.AudioNew,
        SearchDomain.AddedAction.PlaylistNew -> {
            val kind = action.section ?: return
            // Made from the element whose group this is, when the group is one element's.
            FrameButton("New " + kind.label) { handlers.onCreateFrom(kind, added.singleOrNull { it.kind == kind }) }
        }
        SearchDomain.AddedAction.TaskDuplicate, SearchDomain.AddedAction.CategoryDuplicate,
        SearchDomain.AddedAction.PeriodDuplicate, SearchDomain.AddedAction.AlarmDuplicate,
        SearchDomain.AddedAction.TimerDuplicate, SearchDomain.AddedAction.ChronoDuplicate,
        SearchDomain.AddedAction.ReminderDuplicate, SearchDomain.AddedAction.QuotaDuplicate,
        SearchDomain.AddedAction.WorkplaceDuplicate, SearchDomain.AddedAction.MdDuplicate, SearchDomain.AddedAction.AudioDuplicate,
        SearchDomain.AddedAction.PlaylistDuplicate -> {
            val kind = action.section ?: return
            val count = added.count { it.kind == kind }
            FrameButton(if (count == 1) "Duplicate" else "Duplicate $count", enabled = count > 0) {
                val made = handlers.onDuplicate(SearchDomain.duplicateIntents(state, added, kind, nowMillis()), kind)
                if (made.isNotEmpty()) onConfigChange(config.copy(added = SearchDomain.withAdded(config.added, made)))
            }
        }
        // --- The removed edit windows' contents, one block per added element ----------------------------
        // Every fact of each added history unit — the History window's own list of them ([historyEntryInfos]), each
        // with its copy button, and "Copy all" per unit. What opening the History window on the unit used to show.
        // The set of rules each added scheduler-engine row returned: its own block, so it is not looked for under
        // the rule state. A History Unit the user made returned none.
        // --- The keyboard shortcuts (user rule 2026-10-12): the chord of each, and a window shortcut's window ------
        SearchDomain.AddedAction.ShortcutChord -> ShortcutChordEditor(state, added, handlers, run)
        SearchDomain.AddedAction.ShortcutWindow -> ShortcutWindowEditor(added, handlers)
        SearchDomain.AddedAction.ShortcutDelete -> {
            // Only a chord for a window is the user's to delete: the app's own shortcuts stay.
            val rows = added.filter { windowShortcutIdOf(it) != null }
            FrameButton(if (rows.size == 1) "🗑 Delete" else "🗑 Delete ${rows.size}", enabled = rows.isNotEmpty()) {
                handlers.onDeleteWindowShortcuts(rows.mapNotNull(::windowShortcutIdOf))
                onConfigChange(config.copy(added = config.added - rows.map(SearchDomain::keyOf).toSet()))
            }
        }
        SearchDomain.AddedAction.HistoryRules -> {
            val runs = handlers.schedulerRuns()
            val rows = added.filterIsInstance<SearchDomain.ItemResult>()
                .filter { it.kind == SearchDomain.Kind.HistoryUnit && SearchDomain.isSchedulerRunId(it.id) }
            if (rows.isEmpty()) {
                NoteText("No history unit made in the scheduler engine is added: only those return a set of rules.")
            }
            for (row in rows) {
                val found = SearchDomain.schedulerRunOf(runs, row.id)
                ElementHeading(row.name, rows.size)
                if (found == null) {
                    // Runs are kept in memory for the session: one added before a restart is no longer held.
                    NoteText("This run is no longer in memory (the scheduler engine's runs are kept for the session only).")
                    continue
                }
                val text = found.rules.joinToString("\n").ifBlank { "(the scheduler placed nothing)" }
                // A text the unit stores: one line, its arrow and its copy button ([HistoryTextLine]).
                HistoryTextLine(value = text, copyLabel = "Copy the set of rules")
            }
        }
        // --- The Claude Code logs (user rule 2026-10-18): what each added entry says, and where they are read from ---
        SearchDomain.AddedAction.PromptText, SearchDomain.AddedAction.PromptSession, SearchDomain.AddedAction.AnswerText,
        SearchDomain.AddedAction.AnswerPrompt, SearchDomain.AddedAction.AnswerSession, SearchDomain.AddedAction.ReasoningText,
        SearchDomain.AddedAction.ReasoningPrompt, SearchDomain.AddedAction.ReasoningSession ->
            ClaudeEntryAction(action, added, handlers.claudeLogs())
        SearchDomain.AddedAction.WorkplaceOsChoice -> {
            val setups = SearchDomain.addedWorkplaceSetupsOrDefault(state, added)
            val common = setups.map { it.os }.distinct().singleOrNull()
            ChoiceDropDown("workplace operating system",
                options = org.example.project.scheduler.domain.WorkplaceOs.entries,
                selected = common,
                label = { it.label },
                onSelect = { os ->
                    SearchDomain.workplaceEdits(state, setups.mapTo(HashSet()) { it.id }) { it.copy(os = os) }
                        .forEach { run(SearchDomain.AddedCommand.Raw(it)) }
                },
            )
        }
        SearchDomain.AddedAction.WorkplaceWindows -> WorkplaceWindowsEditor(state, added, run)
        SearchDomain.AddedAction.WorkplaceApply ->
            WorkplaceApplyButton(SearchDomain.addedWorkplaceSetups(state, added), handlers.workplaceRuns) {
                org.example.project.scheduler.domain.ElementTree.workplaceFamily(state, it.id)
            }
        SearchDomain.AddedAction.ClaudeSoundsVolume ->
            ClaudeSoundsVolumeSlider(
                handlers.claudeSoundsVolume(), handlers.onSetClaudeSoundsVolume, action.label,
                enabled = SearchDomain.appSettingAdded(added, SearchDomain.AppSettingEntry.ClaudeSounds),
            )
        SearchDomain.AddedAction.ClaudeLogsDirectory ->
            ClaudeLogsDirectoryField(
                handlers.claudeLogs(), handlers.onSetClaudeLogsDirectory, handlers.onRefreshClaudeLogs,
                enabled = SearchDomain.appSettingAdded(added, SearchDomain.AppSettingEntry.ClaudeLogs),
            )
        SearchDomain.AddedAction.HistoryInformation -> {
            // A row is a History Unit, or a set of rules the scheduler engine found — whose facts are the rule state it
            // read and the rules it returned ([historyEntryInfos], the one statement of what each kind of row holds).
            val runs = handlers.schedulerRuns()
            val units: List<Pair<String, FilteredHistoryEntry>> =
                added.filterIsInstance<SearchDomain.ItemResult>()
                    .filter { it.kind == SearchDomain.Kind.HistoryUnit }
                    .mapNotNull { row ->
                        if (SearchDomain.isSchedulerRunId(row.id)) {
                            SearchDomain.schedulerRunOf(runs, row.id)?.let { row.name to FilteredHistoryEntry.SchedulerRun(it) }
                        } else {
                            historyUnitEntryOfSearchId(state, row.id)?.let { it.unit.delta.label to it }
                        }
                    }
            if (units.isEmpty()) {
                NoteText("No history unit is added.", color = MaterialTheme.colorScheme.onSurface)
            }
            for ((label, entry) in units) {
                val infos = historyEntryInfos(entry)
                ElementHeading(label, units.size)
                infos.forEach { HistoryInfoLine(it) }
                HistoryCopyButton(label = "Copy all", value = infos.joinToString("\n") { "${it.label}: ${it.value}" })
            }
        }
        SearchDomain.AddedAction.TaskFulfilment -> FulfilmentEditor(state, added, run, handlers.onEdit)
        SearchDomain.AddedAction.TaskFulfilledBy -> FulfilledByEditor(state, taskIds, run, handlers.onEdit)
        // --- The quotas (user rule 2026-10-03): where each stands, and its settings ([QuotaEditors]) -------------
        SearchDomain.AddedAction.QuotaProgress -> QuotaProgressEditor(state, addedQuotas(state, added), nowMillis)
        SearchDomain.AddedAction.QuotaLookTimes -> QuotaLookTimesEditor(state, addedQuotas(state, added), run.asIntentSink(), nowMillis)
        SearchDomain.AddedAction.QuotaAmount -> QuotaAmountEditor(state, addedQuotas(state, added), run.asIntentSink())
        SearchDomain.AddedAction.QuotaLoop -> QuotaLoopEditor(state, addedQuotas(state, added), run.asIntentSink())
        SearchDomain.AddedAction.QuotaRestarts -> QuotaRestartsEditor(state, addedQuotas(state, added), run.asIntentSink())
        SearchDomain.AddedAction.QuotaResilience -> QuotaResilienceEditor(state, addedQuotas(state, added), run.asIntentSink())
        SearchDomain.AddedAction.QuotaMovesOn -> QuotaLooksForEditor(state, addedQuotas(state, added), stops = false, run.asIntentSink(), nowMillis)
        SearchDomain.AddedAction.QuotaStillOn -> QuotaLooksForEditor(state, addedQuotas(state, added), stops = true, run.asIntentSink(), nowMillis)
        SearchDomain.AddedAction.QuotaLoops -> QuotaLoopsEditor(state, addedQuotas(state, added), run.asIntentSink(), nowMillis)
        SearchDomain.AddedAction.TaskCellCategories -> TaskCellCategoriesEditor(state, taskIds, run)
        SearchDomain.AddedAction.TaskChildren -> {
            val children = LocalTaskChildren.current
            for (taskId in taskIds) {
                ElementHeading(state.tasks[taskId]?.title.orEmpty(), taskIds.size)
                val listId = state.tasks[taskId]?.childListId?.takeIf { state.lists[it]?.cellIds?.isNotEmpty() == true }
                when {
                    listId == null -> NoteText("No child. \"Add under\" adds one.", color = MaterialTheme.colorScheme.onSurface)
                    children == null -> Unit
                    else -> children(taskId, listId)
                }
            }
        }
        SearchDomain.AddedAction.TaskPaths -> {
            for (taskId in taskIds) {
                val places = remember(taskId, state.cells, state.lists, state.tasks) { TaskPathsDomain.occurrences(state, taskId) }
                ElementHeading(state.tasks[taskId]?.title.orEmpty(), taskIds.size)
                if (places.isEmpty()) {
                    NoteText("In no place of the open task tree.", color = MaterialTheme.colorScheme.onSurface)
                }
                for (place in places) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(place.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        // Not for its last place: deleting a task is the tree's blank title.
                        if (places.size > 1) {
                            CrossButton { run(SearchDomain.AddedCommand.RemovePath(place.cellId)) }
                        }
                    }
                }
            }
        }
        // User rule 2026-10-03: the task cell category switch, over every added category — lit when every one of them
        // is carried by task cells, with "mixed" beside it when they differ.
        SearchDomain.AddedAction.CategoryKind -> {
            val categories = SearchDomain.addedIds(added, SearchDomain.Kind.Category).mapNotNull { state.categoryById(CategoryId(it)) }
            val kinds = categories.map { it.kind }.distinct()
            // A row of the section (docs/general/window_row.md: *"The UI of the app is composed of rows … and windows"*).
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.callerRow(0, SearchDomain.AddedAction.CategoryKind.name)) {
                androidx.compose.material3.Switch(
                    checked = kinds.singleOrNull() == org.example.project.scheduler.model.CategoryKind.TaskCell,
                    enabled = categories.isNotEmpty(),
                    onCheckedChange = { on ->
                        val kind =
                            if (on) org.example.project.scheduler.model.CategoryKind.TaskCell
                            else org.example.project.scheduler.model.CategoryKind.TaskId
                        categories.forEach { run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetCategoryKind(it.id, kind))) }
                    },
                )
                Text(
                    when {
                        kinds.size > 1 -> "mixed"
                        kinds.singleOrNull() == org.example.project.scheduler.model.CategoryKind.TaskCell -> "carried by task cells"
                        else -> "carried by task ids"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // --- The categories' settings: ONE control each, over every added category (user rule 2026-10-02) --------
        SearchDomain.AddedAction.CategoryName -> {
            val categories = SearchDomain.addedIds(added, SearchDomain.Kind.Category).mapNotNull { state.categoryById(CategoryId(it)) }
            // A name is unique, so several categories cannot be given one: the field is the ONE category's.
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SharedTextField(
                    items = categories.takeIf { it.size == 1 }.orEmpty(),
                    idOf = { it.id.value },
                    field = "Category/name",
                    read = { it.title },
                    parse = { text -> if (text.isBlank()) null else { c: Category -> c.copy(title = text) } },
                    restore = { category, before -> category.copy(title = before.title) },
                    write = { _, change ->
                        categories.forEach { run(SearchDomain.AddedCommand.Raw(SchedulerIntent.RenameCategory(it.id, change(it).title))) }
                    },
                    wide = true,
                )
                if (categories.size > 1) {
                    Text(
                        "A name is unique: keep one category in the list to rename it.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        SearchDomain.AddedAction.CategoryRules ->
            CategoriesRulesEditor(
                state,
                SearchDomain.addedIds(added, SearchDomain.Kind.Category).map(::CategoryId).filter { state.categoryById(it) != null },
                run.asIntentSink(),
            )
        SearchDomain.AddedAction.CategoryAddRule ->
            CategoriesAddRule(
                state,
                SearchDomain.addedIds(added, SearchDomain.Kind.Category).map(::CategoryId).filter { state.categoryById(it) != null },
                run.asIntentSink(),
            )
        // User 2026-12-09: a total of time over the added tasks or categories, by their names ([TimeTotals]).
        SearchDomain.AddedAction.CategoryTimeTotal ->
            TimeTotalForm(
                state,
                SearchDomain.addedIds(added, SearchDomain.Kind.Category).mapNotNull { state.categoryById(CategoryId(it))?.title }.distinct(),
                nowMillis,
                run,
            )
        SearchDomain.AddedAction.TaskTimeTotal -> TimeTotalForm(state, tasks.map { it.title }.filter { it.isNotBlank() }.distinct(), nowMillis, run)
        // User 2026-12-31: a goal of the form of the eye breaks' over the added tasks or categories ([WindowGoals]).
        SearchDomain.AddedAction.TaskWindowGoal -> WindowGoalForm(state, tasks.map { it.title }.filter { it.isNotBlank() }.distinct(), run)
        SearchDomain.AddedAction.CategoryWindowGoal ->
            WindowGoalForm(state, SearchDomain.addedIds(added, SearchDomain.Kind.Category).mapNotNull { state.categoryById(CategoryId(it))?.title }.distinct(), run)
        // User 2026-12-09: a goal of the user's rules over the added tasks or categories ([UserGoals]).
        SearchDomain.AddedAction.TaskGoal -> GoalForm(state, tasks.map { it.title }.filter { it.isNotBlank() }.distinct(), run)
        SearchDomain.AddedAction.CategoryGoal ->
            GoalForm(
                state,
                SearchDomain.addedIds(added, SearchDomain.Kind.Category).mapNotNull { state.categoryById(CategoryId(it))?.title }.distinct(),
                run,
            )
        // --- The alarms' settings: ONE field each, over every added alarm (user rule 2026-10-02) ----------------
        SearchDomain.AddedAction.AlarmTime ->
            // The default configuration's: WHEN a new alarm is set (user rule 2026-10-18), not a date and a time.
            if (SearchDomain.addedAlarms(state, added).isEmpty() && SearchDomain.defaultConfigurationAdded(added, SearchDomain.Kind.Alarm)) {
                NewElementTimesEditor(state.newAlarmTimes, withDate = true) { run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetNewAlarmTimes(it))) }
            } else
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val alarms = SearchDomain.addedAlarms(state, added)
                val tz = remember { kotlinx.datetime.TimeZone.currentSystemDefault() }
                // User rule 2026-10-18: the DATE — the one day the alarm rings on, or none (it rings on its days).
                val dates = alarms.map { it.onlyOnEpochDay }.distinct()
                DayField(
                    dates.singleOrNull()?.let { kotlinx.datetime.LocalDate.fromEpochDays(it.toInt()) },
                    blank = if (dates.size > 1) "mixed" else "on its days",
                    today = localOf(nowMillis(), tz).date,
                    enabled = alarms.isNotEmpty(),
                ) { date -> run(SearchDomain.AddedCommand.AlarmsEdit { it.copy(onlyOnEpochDay = date.toEpochDays().toLong()) }) }
                if (alarms.any { it.onlyOnEpochDay != null }) {
                    CrossButton { run(SearchDomain.AddedCommand.AlarmsEdit { it.copy(onlyOnEpochDay = null) }) }
                }
                NoteText("at", color = MaterialTheme.colorScheme.onSurface)
                SharedTextField(
                    items = alarms,
                    idOf = { it.id },
                    field = "Alarm/time",
                    read = { formatAlarmTime(it.timeOfDayMinutes) },
                    parse = { text -> parseAlarmTime(text)?.let { minutes -> { a: AlarmEntry -> a.copy(timeOfDayMinutes = minutes) } } },
                    restore = { alarm, before -> alarm.copy(timeOfDayMinutes = before.timeOfDayMinutes) },
                    write = { key, change -> run(SearchDomain.AddedCommand.AlarmsEdit(key, change)) },
                    timeNudge = { alarm, delta -> alarm.copy(timeOfDayMinutes = nudgedTimeOfDay(alarm.timeOfDayMinutes, delta)) },
                )
                // User rule 2026-10-18: where the calendar was right-clicked — its day and its time — for a window that came
                // from there.
                InstantButtons(enabled = alarms.isNotEmpty()) { at ->
                    val clicked = localOf(at, tz)
                    run(
                        SearchDomain.AddedCommand.AlarmsEdit {
                            it.copy(onlyOnEpochDay = clicked.date.toEpochDays().toLong(), timeOfDayMinutes = clicked.hour * 60 + clicked.minute)
                        },
                    )
                }
            }
        SearchDomain.AddedAction.AlarmRingsFor ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                SharedTextField(
                    items = SearchDomain.addedAlarmsOrDefault(state, added),
                    idOf = { it.id },
                    field = "Alarm/sound",
                    read = { it.soundSeconds.toString() },
                    parse = { text -> parseSoundSeconds(text)?.let { seconds -> { a: AlarmEntry -> a.copy(soundSeconds = seconds) } } },
                    restore = { alarm, before -> alarm.copy(soundSeconds = before.soundSeconds) },
                    write = { key, change -> run(SearchDomain.AddedCommand.AlarmsEdit(key, change)) },
                )
                NoteText("s", color = MaterialTheme.colorScheme.onSurface)
            }
        SearchDomain.AddedAction.AlarmDays -> {
            val alarms = SearchDomain.addedAlarmsOrDefault(state, added)
            // Lit: a day EVERY added alarm rings on. A press sets it for all of them, or takes it off all of them.
            val shown = alarms.map { it.days }.reduceOrNull { all, days -> all intersect days }.orEmpty()
            DayChips(
                days = shown,
                onChange = { edited -> run(SearchDomain.AddedCommand.AlarmsEdit { it.copy(days = SearchDomain.withDaysChange(it.days, shown, edited)) }) },
                emptyLabel = if (alarms.isEmpty()) "" else "no day in common",
            )
        }
        // User rule 2026-12-01: a task's bin wipes it out of the account — the one way it leaves; the tree's Delete takes a
        // row away. Said beside it, since nothing else of the app does as much.
        SearchDomain.AddedAction.TaskDelete -> {
            val keys = added.filterIsInstance<SearchDomain.TaskResult>().map(SearchDomain::keyOf)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Wipes it out of the account: every row of every tree holding it, its blocks and recorded time on the " +
                        "calendar, its links. What is under it stays, out of the tree. Ctrl+Z brings it all back.",
                    style = MaterialTheme.typography.bodySmall,
                )
                FrameButton(if (keys.size == 1) "🗑 Delete for good" else "🗑 Delete ${keys.size} for good", enabled = keys.isNotEmpty()) {
                    run(SearchDomain.AddedCommand.Delete(SearchDomain.Kind.Task))
                    onConfigChange(config.copy(added = config.added - keys.toSet()))
                }
            }
        }
        // The bin, over every added element of the kind; what it deleted leaves the added list too.
        SearchDomain.AddedAction.AlarmDelete, SearchDomain.AddedAction.TimerDelete, SearchDomain.AddedAction.ChronoDelete,
        SearchDomain.AddedAction.QuotaDelete, SearchDomain.AddedAction.WorkplaceDelete, SearchDomain.AddedAction.MdDelete,
        SearchDomain.AddedAction.AudioDelete, SearchDomain.AddedAction.PlaylistDelete,
        SearchDomain.AddedAction.PresenceEvolutionDelete, SearchDomain.AddedAction.MinimumEvolutionDelete,
        SearchDomain.AddedAction.ReminderDelete, SearchDomain.AddedAction.CategoryDelete -> {
            val kind = action.section ?: return
            val keys = added.filter { it.kind == kind }.map(SearchDomain::keyOf)
            FrameButton(if (keys.size == 1) "🗑 Delete" else "🗑 Delete ${keys.size}", enabled = keys.isNotEmpty()) {
                run(SearchDomain.AddedCommand.Delete(kind))
                onConfigChange(config.copy(added = config.added - keys.toSet()))
            }
        }
        // --- The timers' settings: ONE field each, over every added timer ----------------------------------------
        SearchDomain.AddedAction.TimerDuration ->
            SharedTextField(
                items = SearchDomain.addedTimersOrDefault(state, added),
                idOf = { it.id },
                field = "Timer/duration",
                read = { TimerDomain.formatDuration(it.durationSeconds) },
                parse = { text -> parseDurationSeconds(text)?.let { seconds -> { t: TimerEntry -> t.copy(durationSeconds = seconds) } } },
                restore = { timer, before -> timer.copy(durationSeconds = before.durationSeconds) },
                write = { key, change -> run(SearchDomain.AddedCommand.TimersEdit(key, change)) },
            )
        SearchDomain.AddedAction.TimerRingsFor ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                SharedTextField(
                    items = SearchDomain.addedTimersOrDefault(state, added),
                    idOf = { it.id },
                    field = "Timer/sound",
                    read = { it.soundSeconds.toString() },
                    parse = { text -> parseSoundSeconds(text)?.let { seconds -> { t: TimerEntry -> t.copy(soundSeconds = seconds) } } },
                    restore = { timer, before -> timer.copy(soundSeconds = before.soundSeconds) },
                    write = { key, change -> run(SearchDomain.AddedCommand.TimersEdit(key, change)) },
                )
                NoteText("s", color = MaterialTheme.colorScheme.onSurface)
            }
        SearchDomain.AddedAction.TimerBelowZero -> {
            val shared = SearchDomain.sharedValue(SearchDomain.addedTimersOrDefault(state, added)) { it.goesNegative }
            Choices(listOf(true, false), shared, { if (it == true) "on" else "off" }) { on ->
                run(SearchDomain.AddedCommand.TimersEdit { it.copy(goesNegative = on == true) })
            }
        }
        SearchDomain.AddedAction.TimerAlert -> {
            val shown = SearchDomain.sharedAlert(SearchDomain.addedTimersOrDefault(state, added).map { it.alert })
            if (shown != null) {
                AlertSettingsEditor(
                    alert = shown,
                    onChange = { edited ->
                        run(SearchDomain.AddedCommand.TimersEdit { it.copy(alert = SearchDomain.withAlertChange(it.alert, shown, edited)) })
                    },
                )
            }
        }
        // --- The reminders' settings: ONE field each, over every added reminder ----------------------------------
        SearchDomain.AddedAction.ReminderEvery -> {
            val reminders = SearchDomain.addedRemindersOrDefault(state, added)
            // `docs/scheduler_input_requirements.md`: a tag moved off the cadence is its exception, said under it.
            val exceptions =
                remember(state.panels, state.chores, reminders) {
                    val tz = kotlinx.datetime.TimeZone.currentSystemDefault()
                    reminders.flatMap { org.example.project.scheduler.domain.PatternExceptions.ofReminder(state, it.id, tz) }
                }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SharedTextField(
                    items = reminders,
                    idOf = { it.id.ifEmpty { it.title } },
                    field = "Reminder/every",
                    read = SearchDomain::reminderEveryText,
                    sanitize = ::sanitizeFormula,
                    parse = { text -> { c: ChoreEntry -> SearchDomain.withReminderEvery(c, text, c.recurrenceUnit) } },
                    restore = { chore, before -> chore.copy(daysFormula = before.daysFormula, spanDays = before.spanDays) },
                    write = { _, change -> run(SearchDomain.AddedCommand.RemindersEdit(change)) },
                )
                // The unit every added reminder has; with several, the first one's — picking one gives it to all.
                reminders.firstOrNull()?.let { first ->
                    RecurrenceUnitDropdown(
                        unit = SearchDomain.sharedValue(reminders) { it.recurrenceUnit } ?: first.recurrenceUnit,
                        onSelect = { unit ->
                            run(SearchDomain.AddedCommand.RemindersEdit { SearchDomain.withReminderEvery(it, SearchDomain.reminderEveryText(it), unit) })
                        },
                    )
                }
            }
            PatternExceptionsNote(exceptions)
            }
        }
        SearchDomain.AddedAction.ReminderTime ->
            if (SearchDomain.addedReminders(state, added).isEmpty() && SearchDomain.defaultConfigurationAdded(added, SearchDomain.Kind.Reminder)) {
                NewElementTimesEditor(state.newReminderTimes, withDate = false) { run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetNewReminderTimes(it))) }
            } else
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val reminders = SearchDomain.addedReminders(state, added)
                SharedTextField(
                    items = reminders,
                    idOf = { it.id.ifEmpty { it.title } },
                    field = "Reminder/time",
                    read = { formatTimeOfDay(it.timeOfDayMinutes) },
                    sanitize = ::sanitizeTimeOfDay,
                    parse = { text -> { c: ChoreEntry -> c.copy(timeOfDayMinutes = parseTimeOfDay(text)) } },
                    restore = { chore, before -> chore.copy(timeOfDayMinutes = before.timeOfDayMinutes) },
                    write = { _, change -> run(SearchDomain.AddedCommand.RemindersEdit(change)) },
                    // A time not defined (the tag goes at the current time) has nothing to step from.
                    timeNudge = { chore, delta ->
                        if (chore.timeOfDayMinutes < 0) chore else chore.copy(timeOfDayMinutes = nudgedTimeOfDay(chore.timeOfDayMinutes, delta))
                    },
                )
                // User rule 2026-10-18: where the calendar was right-clicked, for a window that came from there.
                InstantButtons(enabled = reminders.isNotEmpty()) { at ->
                    run(SearchDomain.AddedCommand.RemindersEdit { it.copy(timeOfDayMinutes = minuteOfDayOf(at)) })
                }
            }
        SearchDomain.AddedAction.ReminderConstraint -> {
            val reminders = SearchDomain.addedReminders(state, added)
            val shared = SearchDomain.sharedValue(reminders) { it.constrainedToReminderId }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // User rule 2026-11-25: a drop-down pop-up stuck to the button, not the picker window it opened.
                val ids = reminders.mapTo(HashSet()) { it.id }
                ReminderConstraintPicker(
                    label = "Choose…",
                    enabled = reminders.isNotEmpty(),
                    entries = org.example.project.scheduler.domain.SchedulerDomain.reminderMenuEntries(state, "")
                        .filter { !(ids.size == 1 && it.id in ids) },
                ) { picked ->
                    val tz = kotlinx.datetime.TimeZone.currentSystemDefault()
                    val now = nowMillis()
                    val todayStart = kotlin.time.Instant.fromEpochMilliseconds(now).toLocalDateTime(tz).date.atStartOfDayIn(tz).toEpochMilliseconds()
                    val next = state.chores.map { if (it.id in ids && it.id != picked) it.copy(constrainedToReminderId = picked) else it }
                    if (next != state.chores) run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetChores(next, todayStart, now)))
                }
                Text(
                    text = when {
                        reminders.isEmpty() -> ""
                        shared == null -> "(they differ)"
                        shared.isBlank() -> "(none)"
                        else -> SchedulerDomain.reminderTitleForId(state, shared) ?: "(none)"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (reminders.any { it.constrainedToReminderId.isNotBlank() }) {
                    CrossButton { run(SearchDomain.AddedCommand.RemindersEdit { it.copy(constrainedToReminderId = "") }) }
                }
            }
        }
        SearchDomain.AddedAction.ReminderAlert -> {
            val shown = SearchDomain.sharedAlert(SearchDomain.addedRemindersOrDefault(state, added).map { it.alert })
            if (shown != null) {
                AlertSettingsEditor(
                    alert = shown,
                    onChange = { edited ->
                        run(SearchDomain.AddedCommand.RemindersEdit { it.copy(alert = SearchDomain.withAlertChange(it.alert, shown, edited)) })
                    },
                )
            }
        }
        SearchDomain.AddedAction.AlarmRepeat -> {
            // Lit when every added alarm is in that state; neither chip when they differ.
            val shared = SearchDomain.sharedValue(SearchDomain.addedAlarmsOrDefault(state, added)) { it.repeats }
            Choices(listOf(true, false), shared, { if (it == true) "on" else "off" }) { on ->
                run(SearchDomain.AddedCommand.AlarmsEdit { it.copy(repeats = on == true) })
            }
        }
        SearchDomain.AddedAction.AlarmAlert -> {
            val shown = SearchDomain.sharedAlert(SearchDomain.addedAlarmsOrDefault(state, added).map { it.alert })
            if (shown != null) {
                // Only what is pressed is written: the channels and the tone nobody touched stay each alarm's own.
                AlertSettingsEditor(
                    alert = shown,
                    onChange = { edited ->
                        run(SearchDomain.AddedCommand.AlarmsEdit { it.copy(alert = SearchDomain.withAlertChange(it.alert, shown, edited)) })
                    },
                )
            }
        }
        // User rule 2026-10-13: a calendar window whose chips are the group's notifications.
        SearchDomain.AddedAction.NotificationCalendar -> {
            val ids = org.example.project.scheduler.domain.CalendarNotifications.idsOf(added)
            FrameButton(
                if (ids.size == 1) "Open a calendar with it" else "Open a calendar with these ${ids.size}",
                enabled = ids.isNotEmpty(),
            ) { handlers.onOpenNotificationsCalendar(ids) }
        }
        // User rule 2026-10-13: the Sleep schedule's fields, the Sleep window's own ([SleepScheduleFields]) — written
        // through the one intent every other place that shows them writes.
        SearchDomain.AddedAction.PeriodSleepSchedule -> {
            val tz = remember { kotlinx.datetime.TimeZone.currentSystemDefault() }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.width(320.dp)) {
                SleepScheduleFields(
                    state.sleep ?: org.example.project.scheduler.model.SleepSchedule(),
                    onSave = { edited ->
                        val today = kotlin.time.Instant.fromEpochMilliseconds(nowMillis()).toLocalDateTime(tz).date.toEpochDays().toLong()
                        run.asIntentSink()(SchedulerIntent.SetSleepSchedule(edited, today))
                    },
                    fieldModifier = Modifier.leaveFocusOnOutsidePress(),
                )
            }
        }
        SearchDomain.AddedAction.PeriodDrawing -> {
            val periods = SearchDomain.addedPeriodKinds(state, added)
            val shared = periods.map { state.periodKindConfig.drawing(it) }.distinct().singleOrNull()
            ChoiceDropDown("period drawing",
                options = PeriodDrawing.entries,
                selected = shared,
                label = { it.label },
                onSelect = { run(SearchDomain.AddedCommand.Drawing(it)) },
                placeholder = if (periods.isEmpty()) "no period" else "mixed",
                enabled = periods.isNotEmpty(),
                leading = { DrawingSwatch(it) },
                modifier = Modifier.width(220.dp),
            )
        }
        // User rule 2026-10-15: how long before each period of a kind the user is told it is coming — per period, a
        // length per notification, through the one intent.
        SearchDomain.AddedAction.PeriodNotices -> {
            val periods = SearchDomain.addedPeriodKinds(state, added)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (kind in periods) {
                    ElementHeading(PeriodKinds.periodTitle(kind), periods.size)
                    PeriodNoticesEditor(state.periodKindConfig.notices(kind)) { leads ->
                        run.asIntentSink()(SchedulerIntent.SetPeriodNotices(kind, leads))
                    }
                }
            }
        }
        // User rule 2026-10-16: whether the period's notifications list the timeline during it and right after — ONE
        // switch over every added period, "mixed" beside it when they differ.
        SearchDomain.AddedAction.PeriodTellsTimeline -> {
            val periods = SearchDomain.addedPeriodKinds(state, added)
            val values = periods.map { state.periodKindConfig.tellsTimeline(it) }.distinct()
            // A row of the section (docs/general/window_row.md: *"The UI of the app is composed of rows … and windows"*).
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.callerRow(0, SearchDomain.AddedAction.PeriodTellsTimeline.name)) {
                androidx.compose.material3.Switch(
                    checked = values.singleOrNull() == true,
                    enabled = periods.isNotEmpty(),
                    onCheckedChange = { on ->
                        periods.forEach { run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetPeriodTellsTimeline(it, on))) }
                    },
                )
                Text(
                    when {
                        values.size > 1 -> "mixed"
                        values.singleOrNull() == true -> "what the timeline holds during the period and right after"
                        else -> "the notifications say only the period"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // User 2026-12-30: whether an eye break starts with the guided squeeze-blinks — one switch over the added breaks.
        SearchDomain.AddedAction.PeriodGuidesBlinks -> {
            val breaks = added.filter(SearchDomain::isEyeBreak).mapNotNull { (it as? SearchDomain.ItemResult)?.id }.distinct()
            val values = breaks.map { state.periodKindConfig.guidesBlinks(it) }.distinct()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.callerRow(0, SearchDomain.AddedAction.PeriodGuidesBlinks.name)) {
                androidx.compose.material3.Switch(
                    checked = values.singleOrNull() == true,
                    enabled = breaks.isNotEmpty(),
                    onCheckedChange = { on ->
                        breaks.forEach { run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetPeriodGuidesBlinks(it, on))) }
                    },
                )
                Text(
                    when {
                        values.size > 1 -> "mixed"
                        values.singleOrNull() == true -> "15 gentle squeeze-blinks with a tone to open, close and close firmly, about ${state.blinkGoal.times} times a day"
                        else -> "no blinks asked for"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        SearchDomain.AddedAction.PeriodEyeGoals ->
            EyeGoalsEditor(state.eyeGoals ?: org.example.project.scheduler.domain.EyeGoals.DEFAULT, state.blinkGoal, run.asIntentSink())
        SearchDomain.AddedAction.PeriodCombinations -> {
            // ONE list: every rule naming an added period, once (it was a section per period, a rule naming two of
            // them drawn twice).
            val periods = SearchDomain.addedPeriodKinds(state, added)
            if (periods.isNotEmpty()) {
                PeriodCombinationsSection(periods, state.allPeriodKinds, state.periodCombinations) { rules ->
                    run.asIntentSink()(SchedulerIntent.SetPeriodCombinations(rules))
                }
            }
        }
        // The tasks' resilience to a period is the Search window of its tasks: one per period.
        SearchDomain.AddedAction.PeriodTaskSearch -> {
            val periods = SearchDomain.addedPeriodKinds(state, added)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (kind in periods) {
                    FrameButton(if (periods.size == 1) "Search the tasks" else kind) { handlers.onOpenResilienceSearch(kind) }
                }
            }
        }
        // A default period cannot be deleted: only the account's own are, and the button says how many.
        SearchDomain.AddedAction.PeriodDelete -> {
            val own = SearchDomain.addedPeriodKinds(state, added).filter(PeriodKinds::isUserDefined)
            FrameButton(if (own.size == 1) "Delete" else "Delete ${own.size}", enabled = own.isNotEmpty()) {
                run(SearchDomain.AddedCommand.DeletePeriods)
            }
        }
        // Greyed while every added default period is still as the app ships it.
        SearchDomain.AddedAction.PeriodReset -> {
            val modified = SearchDomain.modifiedDefaultPeriods(state, added)
            FrameButton("Reset", enabled = modified.isNotEmpty()) { run(SearchDomain.AddedCommand.ResetDefaultPeriods) }
        }
    }
}

/**
 * One period's notices (user rule 2026-10-15): a length per notification — "this long before the period" — each with
 * its ✕, and "+ Notification" for one more. Every edit writes the whole list ([onChange]).
 */
@Composable
private fun PeriodNoticesEditor(leads: List<Long>, onChange: (List<Long>) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (leads.isEmpty()) {
            Text(
                "No notification before this period.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        leads.forEachIndexed { index, lead ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                LengthField(
                    millis = lead,
                    mixed = false,
                    defaultUnit = org.example.project.scheduler.domain.QuotaDomain.LengthUnit.Minutes,
                    units = org.example.project.scheduler.domain.QuotaDomain.LengthUnit.entries,
                    onNudge = { delta -> (lead + delta).takeIf { it >= 1_000L }?.let { onChange(leads.replaced(index, it)) } },
                ) { onChange(leads.replaced(index, it)) }
                Text("before", style = MaterialTheme.typography.bodyMedium)
                CrossButton { onChange(leads.filterIndexed { i, _ -> i != index }) }
            }
        }
        FrameButton("+ Notification") {
            val next = NOTICE_LEAD_CHOICES.firstOrNull { it !in leads } ?: ((leads.maxOrNull() ?: 0L) + 60_000L)
            onChange(leads + next)
        }
    }
}

/** What "+ Notification" offers first: the first of these the period does not have yet. */
private val NOTICE_LEAD_CHOICES: List<Long> = listOf(5L, 10L, 15L, 30L, 60L).map { it * 60_000L }

private fun List<Long>.replaced(index: Int, value: Long): List<Long> = mapIndexed { i, v -> if (i == index) value else v }

/** The name of the element a block of a per-element action is about — said only when there are several. */
@Composable
internal fun ElementHeading(name: String, count: Int) {
    if (count > 1) {
        Text(searchHighlighted(name), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}

/**
 * User rule 2026-10-12, the "Lowest countdown" action of the group of several timers: **the run of the timer with the
 * lowest countdown** — the same block a timer's own "Run" draws ([TimerRunBlocks]) — under a check-box drop-down (the
 * app's one, with its "Select all") that lists every added timer from the lowest countdown to the highest
 * ([TimerDomain.byCountdown]), each as its countdown and its title. Checking timers there shows THEIR runs instead
 * ([SearchDomain.Config.pickedTimers]), in the same order. The clock is the Alarms window's own rule — re-read only
 * while one of them is running.
 *
 * **Start all / Pause all / Reset all stand on the title's line** ([title]; null where the caller wrote the title —
 * the buttons then lead the editor), act on the timers SHOWN, and each is greyed when it would do nothing (Start all
 * with every one of them running). **"Compact"** ([SearchDomain.Config.compactTimers]) draws each timer on one row.
 */
@Composable
private fun LowestCountdownEditor(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    config: SearchDomain.Config,
    onConfigChange: (SearchDomain.Config) -> Unit,
    handlers: AddedActionHandlers,
    run: (SearchDomain.AddedCommand) -> Unit,
    nowMillis: () -> Long,
    title: String?,
) {
    val timers = SearchDomain.addedTimers(state, added)
    var now by remember { mutableStateOf(nowMillis()) }
    val anyRunning = timers.any { it.running }
    // Keyed on the timers too: a pause or a nudge of a held one moves its countdown with no tick to show it.
    LaunchedEffect(anyRunning, timers) {
        now = nowMillis()
        while (anyRunning) {
            delay(COUNTDOWN_TICK_MILLIS)
            now = nowMillis()
        }
    }
    val sorted = TimerDomain.byCountdown(timers, now)
    val byId = sorted.associateBy { it.id }
    fun line(id: String): String =
        byId[id]?.let { TimerDomain.formatCountdown(it.remainingAtMillis(now)) + "  " + it.label.ifBlank { "Timer" } } ?: id
    val checked = config.pickedTimers.filterTo(LinkedHashSet()) { it in byId }
    // None checked: the one with the lowest countdown.
    val shown = if (timers.size < 2) emptyList() else if (checked.isEmpty()) sorted.take(1) else sorted.filter { it.id in checked }
    val shownIds = shown.mapTo(HashSet()) { it.id }
    val shownRows = added.filter { it.kind == SearchDomain.Kind.Timer && (it as? SearchDomain.ItemResult)?.id in shownIds }
    // What each button would do to the timers shown: nothing, and it is greyed.
    fun intents(step: SearchDomain.RunStep) = SearchDomain.addedIntents(state, shownRows, SearchDomain.AddedCommand.TimersRun(step), nowMillis())
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        title?.let {
            MicroGroupTitle(it)
            androidx.compose.foundation.layout.Spacer(Modifier.width(4.dp))
        }
        SearchDomain.RunStep.entries.forEach { step ->
            FrameButton(step.label + " all", enabled = intents(step).isNotEmpty()) {
                intents(step).forEach { run(SearchDomain.AddedCommand.Raw(it)) }
            }
        }
    }
    if (timers.size < 2) {
        NoteText("Several timers have to be added.", color = MaterialTheme.colorScheme.onSurface)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CheckBoxDropDown("picked timers",
                options = sorted.map { it.id },
                checked = checked,
                face = if (shown.size == 1) line(shown.single().id) else "${shown.size} timers",
                label = ::line,
                onChange = { onConfigChange(config.copy(pickedTimers = it)) },
                modifier = Modifier.width(260.dp),
            )
            FrameButton(if (config.compactTimers) "Expand" else "Compact") {
                onConfigChange(config.copy(compactTimers = !config.compactTimers))
            }
        }
        TimerRunBlocks(shown, handlers, compact = config.compactTimers)
    }
}

/**
 * The run of each of [timers] — its countdown, its controls, Elapsed and when it ends, the Alarms window's own row
 * ([AddedActionHandlers.timerRun]) — and, where [onStep] is given, the buttons that act on all of them. [compact]:
 * each on one row, which then names its timer itself.
 */
@Composable
private fun TimerRunBlocks(
    timers: List<TimerEntry>,
    handlers: AddedActionHandlers,
    compact: Boolean = false,
    onStep: ((SearchDomain.RunStep) -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (timer in timers) {
            key(timer.id) {
                if (!compact) ElementHeading(timer.label.ifBlank { "Timer" }, timers.size)
                handlers.timerRun(setOf(AlarmWindowSubject(timer.id, AlarmWindowSubject.Kind.Timer)), compact)
            }
        }
        if (onStep != null && timers.size != 1) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            SearchDomain.RunStep.entries.forEach { step ->
                FrameButton(step.label + if (timers.size > 1) " all" else "") { onStep(step) }
            }
        }
    }
}

/**
 * User rule 2026-10-14: the run of each of [chronos] — its count and its buttons, the Alarms window's own row
 * ([AddedActionHandlers.timerRun]) — and, where [onStep] is given and there are several, the buttons that act on all of
 * them. "Compact" ([SearchDomain.Config.compactChronos], through [onCompactChange]) draws each on one row, named.
 */
@Composable
private fun ChronoRunBlocks(
    chronos: List<org.example.project.scheduler.model.ChronoEntry>,
    handlers: AddedActionHandlers,
    compact: Boolean,
    onCompactChange: ((Boolean) -> Unit)?,
    onStep: ((SearchDomain.RunStep) -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (onCompactChange != null && chronos.size > 1) {
            FrameButton(if (compact) "Expand" else "Compact") { onCompactChange(!compact) }
        }
        for (chrono in chronos) {
            key(chrono.id) {
                if (!compact) ElementHeading(chrono.label.ifBlank { "Chrono" }, chronos.size)
                handlers.timerRun(setOf(AlarmWindowSubject(chrono.id, AlarmWindowSubject.Kind.Chrono)), compact)
            }
        }
        if (onStep != null && chronos.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            SearchDomain.RunStep.entries.forEach { step -> FrameButton(step.label + " all") { onStep(step) } }
        }
    }
}

/**
 * User rule 2026-10-14, the "Highest count" action of the group of several chronos — [LowestCountdownEditor] for the
 * chronos: **the run of the chrono with the highest count**, under a check-box drop-down listing every added chrono
 * from the highest count down ([ChronoDomain.byCount]), each as its count and its title. Checking chronos there shows
 * THEIR runs instead ([SearchDomain.Config.pickedChronos]). Start all / Pause all / Reset all stand on the title's line,
 * act on the chronos SHOWN, and are greyed where they would do nothing; "Compact" draws each on one row.
 */
@Composable
private fun HighestCountEditor(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    config: SearchDomain.Config,
    onConfigChange: (SearchDomain.Config) -> Unit,
    handlers: AddedActionHandlers,
    run: (SearchDomain.AddedCommand) -> Unit,
    nowMillis: () -> Long,
    title: String?,
) {
    val chronos = SearchDomain.addedChronos(state, added)
    var now by remember { mutableStateOf(nowMillis()) }
    val anyRunning = chronos.any { it.running }
    // The Alarms window's clock rule: re-read only while one of them is running (the order moves with the counts).
    LaunchedEffect(anyRunning, chronos) {
        now = nowMillis()
        while (anyRunning) {
            delay(COUNTDOWN_TICK_MILLIS)
            now = nowMillis()
        }
    }
    val sorted = org.example.project.scheduler.domain.ChronoDomain.byCount(chronos, now)
    val byId = sorted.associateBy { it.id }
    fun line(id: String): String =
        byId[id]?.let {
            org.example.project.scheduler.domain.ChronoDomain.format(it.elapsedAtMillis(now)) + "  " + it.label.ifBlank { "Chrono" }
        } ?: id
    val checked = config.pickedChronos.filterTo(LinkedHashSet()) { it in byId }
    // None checked: the one with the highest count.
    val shown = if (chronos.size < 2) emptyList() else if (checked.isEmpty()) sorted.take(1) else sorted.filter { it.id in checked }
    val shownIds = shown.mapTo(HashSet()) { it.id }
    val shownRows = added.filter { it.kind == SearchDomain.Kind.Chrono && (it as? SearchDomain.ItemResult)?.id in shownIds }
    fun intents(step: SearchDomain.RunStep) = SearchDomain.addedIntents(state, shownRows, SearchDomain.AddedCommand.ChronosRun(step), nowMillis())
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        title?.let {
            MicroGroupTitle(it)
            androidx.compose.foundation.layout.Spacer(Modifier.width(4.dp))
        }
        SearchDomain.RunStep.entries.forEach { step ->
            FrameButton(step.label + " all", enabled = intents(step).isNotEmpty()) {
                intents(step).forEach { run(SearchDomain.AddedCommand.Raw(it)) }
            }
        }
    }
    if (chronos.size < 2) {
        NoteText("Several chronos have to be added.", color = MaterialTheme.colorScheme.onSurface)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CheckBoxDropDown("picked chronos",
                options = sorted.map { it.id },
                checked = checked,
                face = if (shown.size == 1) line(shown.single().id) else "${shown.size} chronos",
                label = ::line,
                onChange = { onConfigChange(config.copy(pickedChronos = it)) },
                modifier = Modifier.width(260.dp),
            )
            FrameButton(if (config.compactChronos) "Expand" else "Compact") {
                onConfigChange(config.copy(compactChronos = !config.compactChronos))
            }
        }
        ChronoRunBlocks(shown, handlers, compact = config.compactChronos, onCompactChange = null)
    }
}

/** The mapping's id an added keyboard-shortcut row names, or null for one of the app's own shortcuts. */
private fun windowShortcutIdOf(row: SearchDomain.Result): String? =
    (row as? SearchDomain.ItemResult)?.takeIf { it.kind == SearchDomain.Kind.Shortcut }
        ?.id?.takeIf { it.startsWith(WindowShortcuts.SEARCH_PREFIX) }?.removePrefix(WindowShortcuts.SEARCH_PREFIX)

/**
 * User rule 2026-10-12, a keyboard shortcut's **Chord**: what each added shortcut is on, and the capture that moves
 * it ([ChordCapture]). One of the app's own goes through its intent ([SchedulerIntent.SetGlobalShortcutBinding] —
 * "Reset" is back to the chord it ships with); a window's goes to `App` ([AddedActionHandlers.onWindowShortcutChange]).
 * One chord is one thing across both: each asks the other list before taking it.
 */
@Composable
private fun ShortcutChordEditor(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    handlers: AddedActionHandlers,
    run: (SearchDomain.AddedCommand) -> Unit,
) {
    val rows = added.filterIsInstance<SearchDomain.ItemResult>().filter { it.kind == SearchDomain.Kind.Shortcut }
    val mappings = handlers.windowShortcuts()
    val titles = handlers.shortcutWindows().toMap()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (row in rows) {
            key(row.id) {
                ElementHeading(row.name, rows.size)
                val global = org.example.project.scheduler.platform.GlobalShortcut.entries.firstOrNull { it.name == row.id }
                val mapping = windowShortcutIdOf(row)?.let { id -> mappings.firstOrNull { it.id == id } }
                when {
                    global != null ->
                        ChordCapture(
                            chord = org.example.project.scheduler.platform.GlobalShortcutBindings.chordOf(state.shortcutBindings, global),
                            resetLabel = "Reset".takeIf { global in state.shortcutBindings },
                            onTake = { binding ->
                                val why =
                                    org.example.project.scheduler.platform.GlobalShortcutBindings.rejection(state.shortcutBindings, global, binding)
                                        ?: WindowShortcuts.heldByWindow(mappings, binding, { titles[it] ?: it })
                                if (why == null) run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetGlobalShortcutBinding(global, binding)))
                                why
                            },
                            onReset = { run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetGlobalShortcutBinding(global, null))) },
                        )
                    mapping != null ->
                        ChordCapture(
                            chord = mapping.chord?.chord,
                            resetLabel = "Remove".takeIf { mapping.chord != null },
                            onTake = { binding ->
                                val why = WindowShortcuts.rejection(state.shortcutBindings, mappings, mapping.id, binding) { titles[it] ?: it }
                                if (why == null) handlers.onWindowShortcutChange(mapping.copy(chord = binding))
                                why
                            },
                            onReset = { handlers.onWindowShortcutChange(mapping.copy(chord = null)) },
                        )
                    else -> NoteText("This shortcut no longer exists.", color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

/**
 * User rule 2026-10-12, a window shortcut's **Window**: the window its chord brings back, picked in a drop-down of
 * every window that can be named ([AddedActionHandlers.shortcutWindows]). The app's own shortcuts have none.
 */
@Composable
private fun ShortcutWindowEditor(added: List<SearchDomain.Result>, handlers: AddedActionHandlers) {
    val rows = added.filterIsInstance<SearchDomain.ItemResult>().filter { it.kind == SearchDomain.Kind.Shortcut }
    val mappings = handlers.windowShortcuts()
    val windows = handlers.shortcutWindows()
    val titles = windows.toMap()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (row in rows) {
            key(row.id) {
                ElementHeading(row.name, rows.size)
                val mapping = windowShortcutIdOf(row)?.let { id -> mappings.firstOrNull { it.id == id } }
                if (mapping == null) {
                    NoteText("One of the app's own shortcuts: it brings no window.", color = MaterialTheme.colorScheme.onSurface)
                } else {
                    var open by remember { mutableStateOf(false) }
                    val popupOpener = rememberPopupOpener()
                    Box(Modifier.width(260.dp)) { OpenedBy(popupOpener) {
                        Text(
                            text = (mapping.window?.let { titles[it] ?: "$it (closed)" } ?: "choose a window…") + "  ▾",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp))
                                .menuToggleClickable(open, popupOpener) { open = it }
                                .padding(horizontal = 10.dp, vertical = fieldFaceVerticalPadding()),
                        )
                        // User rule 2026-11-12: the list is a Search window ([OptionSearchMenu]); the window it brings, ticked.
                        OptionSearchMenu("ShortcutWindowEditor",
                            open = open,
                            onDismiss = { open = false },
                            options = SearchOptions(
                                options = windows,
                                checked = setOfNotNull(mapping.window),
                                onClick = { id ->
                                    open = false
                                    handlers.onWindowShortcutChange(mapping.copy(window = id))
                                },
                            ),
                        )
                    }}
                }
            }
        }
    }
}

/**
 * User rule 2026-10-02: **the one title field of a group** — empty unless every added element of [kind] has the same
 * title; typing gives them all what is typed, as it is typed; Escape gives each back the title it had when the
 * typing began. One typing session (from its first keystroke to Escape or the field losing the focus) is one History
 * Unit where the kind's list has them.
 */
@Composable
private fun SharedTitleField(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    kind: SearchDomain.Kind,
    run: (SearchDomain.AddedCommand) -> Unit,
) {
    val titles = SearchDomain.addedTitles(state, added, kind)
    // The titles as they stood when the typing began — what Escape puts back; null while nothing is being typed.
    var before by remember(kind) { mutableStateOf<Map<String, String>?>(null) }
    var draft by remember(kind) { mutableStateOf("") }
    var session by remember(kind) { mutableStateOf(0) }
    // Named after the elements it writes too (user rule 2026-10-10: each element has a group of its own, so the same
    // field stands once per element — two of them typed one after the other are two History Units).
    val editKey = "added/${kind.name}/title/${titles.keys.sorted().joinToString(",")}@$session"
    OutlinedTextField(
        value = if (before != null) draft else SearchDomain.sharedTitle(titles),
        onValueChange = { text ->
            if (before == null) before = titles
            draft = text
            run(SearchDomain.AddedCommand.Titles(kind, titles.keys.associateWith { text }, editKey))
        },
        enabled = titles.isNotEmpty(),
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .leaveFocusOnOutsidePress()
            .onFocusChanged { focus ->
                if (!focus.isFocused && before != null) {
                    before = null
                    session++
                }
            }
            .onPreviewKeyEvent { event ->
                val previous = before
                if (event.type != KeyEventType.KeyDown || event.key != Key.Escape || previous == null) {
                    return@onPreviewKeyEvent false
                }
                // Only the elements still in the list get their title back.
                run(SearchDomain.AddedCommand.Titles(kind, previous.filterKeys { it in titles }, editKey))
                before = null
                session++
                true
            },
    )
}

/**
 * User rule 2026-10-02: **one text field of a group, over every added element of its kind** — what they all hold,
 * else empty; typing writes every one of them at each keystroke that [parse]s ([write], with the session's edit
 * key); Escape gives each back what it held when the typing began ([restore]). The typing session (first keystroke
 * to Escape or the focus leaving) is one History Unit where the kind's list has them.
 */
@Composable
private fun <T> SharedTextField(
    items: List<T>,
    idOf: (T) -> String,
    /** Names the field for its typing sessions: `Alarm/time`, `Timer/duration`… */
    field: String,
    read: (T) -> String,
    parse: (String) -> ((T) -> T)?,
    restore: (T, T) -> T,
    write: (editKey: String, change: (T) -> T) -> Unit,
    /** What the field lets through as it is typed (a formula's characters, a time's). */
    sanitize: (String) -> String = { it },
    /** A name rather than a number: the field takes the row's width. */
    wide: Boolean = false,
    /**
     * For a field that holds a time as `HH:MM`: one element [deltaMinutes] later — the right-click menu's step
     * ([TimeNudgeMenu]), applied to every element from its OWN time, so it works where they differ too.
     */
    timeNudge: ((T, deltaMinutes: Int) -> T)? = null,
) {
    var before by remember(field) { mutableStateOf<Map<String, T>?>(null) }
    var draft by remember(field) { mutableStateOf("") }
    var session by remember(field) { mutableStateOf(0) }
    val editKey = "added/$field/${items.map(idOf).sorted().joinToString(",")}@$session"
    val textField: @Composable () -> Unit = {
    OutlinedTextField(
        value = if (before != null) draft else SearchDomain.sharedValue(items, read).orEmpty(),
        onValueChange = { raw ->
            val text = sanitize(raw)
            if (before == null) before = items.associateBy(idOf)
            draft = text
            parse(text)?.let { write(editKey, it) }
        },
        enabled = items.isNotEmpty(),
        isError = before != null && parse(draft) == null,
        singleLine = true,
        modifier = (if (wide) Modifier.fillMaxWidth() else Modifier.width(110.dp))
            .leaveFocusOnOutsidePress()
            .onFocusChanged { focus ->
                if (!focus.isFocused && before != null) {
                    before = null
                    session++
                }
            }
            .onPreviewKeyEvent { event ->
                val previous = before
                if (event.type != KeyEventType.KeyDown || event.key != Key.Escape || previous == null) {
                    return@onPreviewKeyEvent false
                }
                write(editKey) { item -> previous[idOf(item)]?.let { restore(item, it) } ?: item }
                before = null
                session++
                true
            },
    )
    }
    if (timeNudge == null) {
        textField()
    } else {
        TimeNudgeMenu(
            enabled = items.isNotEmpty(),
            onNudge = { delta ->
                // Inside a typing session the step joins it, and the field reads the stepped time.
                if (before != null) draft = SearchDomain.sharedValue(items.map { timeNudge(it, delta) }, read).orEmpty()
                write(editKey) { timeNudge(it, delta) }
            },
            field = textField,
        )
    }
}

/** A raw intent through the actions' one write path: [SearchDomain.AddedCommand.Raw]. */
private fun ((SearchDomain.AddedCommand) -> Unit).asIntentSink(): (SchedulerIntent) -> Unit =
    { intent -> this(SearchDomain.AddedCommand.Raw(intent)) }

/** A button for an entry that is about ONE task: live when [eligible] holds exactly one, and it says so otherwise. */
@Composable
private fun OneTaskButton(text: String, eligible: List<TaskId>, onClick: (TaskId) -> Unit) {
    val single = eligible.singleOrNull()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        FrameButton(text, enabled = single != null) { single?.let(onClick) }
        if (eligible.size > 1) {
            NoteText("one task at a time")
        }
    }
}

/**
 * The task edit window's resilience over every added schedulable leaf: the period field — set by
 * [SearchDomain.Config.resiliencePeriod], which the period edit window's button fills in — and the value, applied as
 * ONE history unit.
 */
@Composable
private fun ResilienceEditor(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    config: SearchDomain.Config,
    onConfigChange: (SearchDomain.Config) -> Unit,
    run: (SearchDomain.AddedCommand) -> Unit,
) {
    val kind = SearchDomain.resiliencePeriodOf(state, config)
    val leaves = SearchDomain.addedLeafIds(state, added)
    val values = leaves.mapNotNull { state.tasks[it] }.map { task -> kind?.let { task.resilienceFor(it) } }
    // The value the leaves share for that period, when they share one, is what the field starts from.
    val shared = values.distinct().singleOrNull()
    var draft by remember(shared, kind) { mutableStateOf(shared?.let(::percentText).orEmpty()) }
    val value = draft.trim().removeSuffix("%").trim().replace(',', '.').toDoubleOrNull()?.let { PeriodKinds.clamp(it / 100.0) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ChoiceDropDown("ResilienceEditor",
                options = SearchDomain.resilienceKinds(state),
                selected = kind,
                label = { it },
                onSelect = { onConfigChange(config.copy(resiliencePeriod = it)) },
                placeholder = "period",
                modifier = Modifier.width(150.dp),
            )
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                suffix = { Text("%") },
                placeholder = { Text(if (shared == null && leaves.isNotEmpty()) "mixed" else "") },
                modifier = Modifier.width(96.dp),
            )
            FrameButton("Apply", enabled = kind != null && value != null && values.any { it != value }) {
                if (kind != null && value != null) run(SearchDomain.AddedCommand.Resilience(kind, value))
            }
        }
        if (leaves.size < added.count { it.kind == SearchDomain.Kind.Task }) {
            NoteText("Only the schedulable tasks (${leaves.size}): a parent task is never placed.")
        }
    }
}

/**
 * User rule 2026-10-03: **the task cell categories of each added task, one occurrence at a time** — every place the task
 * sits ([TaskPathsDomain.occurrences], by its path), the task cell categories that occurrence carries (✕ takes one
 * off), and a [NamingCell] giving it another: the account's task cell categories as identity rows, a "Create" row for
 * a name nobody holds. A task id category is not offered here — it is carried by the task, from the tree's field.
 */
@Composable
private fun TaskCellCategoriesEditor(state: SchedulerState, taskIds: List<TaskId>, run: (SearchDomain.AddedCommand) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (taskId in taskIds) {
            val task = state.tasks[taskId] ?: continue
            ElementHeading(task.title.ifBlank { SchedulerDomain.UNTITLED_LABEL }, taskIds.size)
            val places = remember(taskId, state.cells, state.lists, state.tasks) { TaskPathsDomain.occurrences(state, taskId) }
            if (places.isEmpty()) {
                NoteText("In no place of the open task tree.")
            }
            for (place in places) {
                val carried = state.cells[place.cellId]?.categoryIds.orEmpty().mapNotNull { state.categoryById(it) }
                Text(place.label, style = MaterialTheme.typography.bodyMedium)
                for (category in carried) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(category.title, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 12.dp).weight(1f))
                        CrossButton {
                            run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetCellCategory(place.cellId, category.id, carried = false)))
                        }
                    }
                }
                NamingCell(
                    cellId = CellId("search/cell-categories/" + place.cellId.value),
                    shown = "",
                    identityLabel = "Task cell categories",
                    identity = { draft ->
                        val typed = draft.trim()
                        CategoryRules.menuEntries(state, draft, carried.map { it.id }, org.example.project.scheduler.model.CategoryKind.TaskCell)
                            .map { NamingRow(it.id.value, it.title) } +
                            listOfNotNull(
                                namingCreateRow(typed).takeIf {
                                    typed.isNotEmpty() && state.categories.none { it.title.equals(typed, ignoreCase = true) }
                                },
                            )
                    },
                    suggestions = { draft -> CategoryRules.titleSuggestions(state, draft, org.example.project.scheduler.model.CategoryKind.TaskCell) },
                    onPick = { key ->
                        val created = namingCreatedName(key)
                        run(
                            SearchDomain.AddedCommand.Raw(
                                if (created != null) SchedulerIntent.AddCellCategory(place.cellId, created)
                                else SchedulerIntent.SetCellCategory(place.cellId, CategoryId(key), carried = true),
                            ),
                        )
                    },
                )
            }
        }
    }
}

/**
 * PRD §9 (user rule 2026-10-03): **the set of tasks of each added schedulable task** — what it fulfils while it is on the
 * calendar. One line per task of the set: its title (a press opens the Search window holding it), its percentage with
 * the Resilience action's draft-and-Apply (one history unit per Apply, never one per keystroke) and its ✕. Under them, a
 * task cell to add one ([NamingCell]: the cell's id menu and title suggestions), which comes in at 100%.
 */
@Composable
private fun FulfilmentEditor(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    run: (SearchDomain.AddedCommand) -> Unit,
    onOpenTask: (TaskId) -> Unit,
) {
    val leaves = SearchDomain.addedLeafIds(state, added)
    val taskColors = TaskPalette.sheetColors(rememberTaskHues(state))
    if (leaves.isEmpty()) {
        NoteText("Only a schedulable task has a set of tasks.", color = MaterialTheme.colorScheme.onSurface)
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (leaf in leaves) {
            val task = state.tasks[leaf] ?: continue
            ElementHeading(task.title.ifBlank { SchedulerDomain.UNTITLED_LABEL }, leaves.size)
            val entries = task.fulfilment.entries.sortedBy { state.tasks[it.key]?.title.orEmpty().lowercase() }
            if (entries.isEmpty()) {
                NoteText("It fulfils no other task.")
            }
            for ((target, fraction) in entries) {
                FulfilmentLine(
                    title = SchedulerDomain.taskTitleLabel(state, target),
                    fraction = fraction,
                    onOpen = { onOpenTask(target) },
                    onApply = { run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetTaskFulfilment(leaf, target, it))) },
                    onRemove = { run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetTaskFulfilment(leaf, target, null))) },
                )
            }
            NamingCell(
                cellId = CellId("search/fulfilment-add/" + leaf.value),
                shown = "",
                identityLabel = "Tasks",
                identity = { draft ->
                    SchedulerDomain.taskIdentityMenuEntries(state, draft)
                        .mapNotNull { entry -> entry.taskId?.takeIf { it != leaf && it !in task.fulfilment }?.let { it to entry.label } }
                        .map { (id, label) -> NamingRow(SearchDomain.taskKey(id), label, taskColors[id], taskId = id) }
                },
                suggestions = { draft -> SchedulerDomain.titleSuggestions(state, draft) },
                onPick = { key ->
                    val target = TaskId(key.removePrefix(SearchDomain.Kind.Task.name + "/"))
                    run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetTaskFulfilment(leaf, target, 1.0)))
                },
                trailing = { NamingKey("add a task (100%)") },
            )
        }
    }
}

/**
 * PRD §9 (user rule 2026-10-03): **the tasks whose set holds each added task** — the reverse of [FulfilmentEditor], so a
 * task that fulfils this one is found from it even with no path ("listen to Spanish" shows "watch videos explaining
 * chemistry in Spanish"). Each line: the holder (a press opens the Search window holding it), its percentage for this
 * task (Apply), and ✕ to take this task out of its set.
 */
@Composable
private fun FulfilledByEditor(
    state: SchedulerState,
    taskIds: List<TaskId>,
    run: (SearchDomain.AddedCommand) -> Unit,
    onOpenTask: (TaskId) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (id in taskIds) {
            ElementHeading(SchedulerDomain.taskTitleLabel(state, id), taskIds.size)
            val holders = state.tasks.values.filter { id in it.fulfilment }.sortedBy { it.title.lowercase() }
            if (holders.isEmpty()) {
                NoteText("No task's set holds it.")
            }
            for (holder in holders) {
                FulfilmentLine(
                    title = SchedulerDomain.taskTitleLabel(holder.title),
                    fraction = holder.fulfilment.getValue(id),
                    onOpen = { onOpenTask(holder.id) },
                    onApply = { run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetTaskFulfilment(holder.id, id, it))) },
                    onRemove = { run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetTaskFulfilment(holder.id, id, null))) },
                )
            }
        }
    }
}

/** One task of a set of tasks: its title (pressed: its Search window), its percentage (draft, then Apply) and ✕. */
@Composable
private fun FulfilmentLine(
    title: String,
    fraction: Double,
    onOpen: () -> Unit,
    onApply: (Double) -> Unit,
    onRemove: () -> Unit,
) {
    var draft by remember(fraction) { mutableStateOf(percentText(fraction)) }
    val value = draft.trim().removeSuffix("%").trim().replace(',', '.').toDoubleOrNull()
        ?.takeIf { it > 0.0 }?.let { (it / 100.0).coerceAtMost(1.0) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f).clickable(onClick = onOpen),
        )
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            singleLine = true,
            isError = value == null,
            suffix = { Text("%") },
            modifier = Modifier.width(96.dp),
        )
        FrameButton("Apply", enabled = value != null && value != fraction) { value?.let(onApply) }
        CrossButton(onClick = onRemove)
    }
}

/** A multiplier as a percentage with no trailing zeros — `0`, `50`, `12.5`. */
private fun percentText(value: Double): String {
    val rounded = kotlin.math.round(value * 1000.0) / 10.0
    return if (rounded == kotlin.math.floor(rounded)) rounded.toInt().toString() else rounded.toString()
}

/**
 * The task edit window's schedule unit over every added schedulable leaf ([ScheduleUnitEditor], its one drawing). A
 * task whose minimum time the steps exceed keeps its own (the reducer's guard), and the line under the steps says how
 * many that is.
 */
@Composable
private fun ScheduleUnitActionEditor(state: SchedulerState, added: List<SearchDomain.Result>, run: (SearchDomain.AddedCommand) -> Unit) {
    val leaves = SearchDomain.addedLeafIds(state, added).mapNotNull { state.tasks[it] }
    val shared = leaves.map { it.scheduleUnit }.distinct().singleOrNull()
    var draft by remember(shared) { mutableStateOf(shared.orEmpty()) }
    val fits = leaves.count { SchedulerDomain.canSaveScheduleUnit(draft, it.minimumMinutes) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ScheduleUnitEditor(draft) { draft = it }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Total: ${SchedulerDomain.scheduleUnitSumMinutes(draft)} min · fits $fits of ${leaves.size} tasks",
                style = MaterialTheme.typography.labelSmall,
                color = if (fits == leaves.size) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f),
            )
            FrameButton("Apply", enabled = leaves.any { it.scheduleUnit != draft && SchedulerDomain.canSaveScheduleUnit(draft, it.minimumMinutes) }) {
                run(SearchDomain.AddedCommand.ScheduleUnit(draft))
            }
        }
    }
}

/**
 * The task edit window's "Add under…" over every added task ([AddUnderField], its one drawing): the places at least one
 * of them may go ([TaskPathsDomain.candidatesForAll]), picking one puts every one that may go there at once.
 */
@Composable
private fun AddUnderEditor(state: SchedulerState, taskIds: List<TaskId>, run: (SearchDomain.AddedCommand) -> Unit) {
    if (taskIds.isEmpty()) return
    AddUnderField(
        cellId = org.example.project.scheduler.model.CellId("search/add-under/" + taskIds.joinToString(",") { it.value }),
        candidates = { query -> TaskPathsDomain.candidatesForAll(state, taskIds, query) },
        titleSuggestions = { draft -> SchedulerDomain.titleSuggestions(state, draft) },
        onAdd = { run(SearchDomain.AddedCommand.AddUnder(it)) },
    )
}

/**
 * A [NamingCell] over [options] (user rule 2026-10-03: every field naming an element is one) that acts on the category
 * picked — it holds no value of its own, so it is empty again after a pick. The identity rows are the options whose
 * title holds the draft, the title suggestions their titles.
 */
@Composable
private fun CategoryChooser(
    cellId: String,
    options: List<Pair<CategoryId, String>>,
    enabled: Boolean,
    /**
     * User 2026-12-09 (walked: *"Create a category A, give it to task T"*): a name no option has makes one — a first row
     * "create “A”" while the field holds it, as [ElementChooser]'s. Null: only the options.
     */
    onCreate: ((String) -> Unit)? = null,
    onPick: (CategoryId) -> Unit,
) {
    if (!enabled || (options.isEmpty() && onCreate == null)) {
        Text(if (options.isEmpty()) "No category." else "—", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    fun matching(draft: String) = options.filter { (_, title) -> draft.isBlank() || title.contains(draft.trim(), ignoreCase = true) }
    fun creating(draft: String): List<NamingRow> {
        val title = draft.trim()
        if (onCreate == null || title.isEmpty() || options.any { it.second.equals(title, ignoreCase = true) }) return emptyList()
        return listOf(NamingRow(CHOOSER_CREATE_PREFIX + title, "create “$title”"))
    }
    NamingCell(
        cellId = org.example.project.scheduler.model.CellId(cellId),
        shown = "",
        identityLabel = "Categories",
        identity = { draft -> creating(draft) + matching(draft).map { (id, title) -> NamingRow(id.value, title) } },
        suggestions = { draft -> matching(draft).map { it.second }.filter { !it.equals(draft.trim(), ignoreCase = true) } },
        onPick = { key ->
            when {
                key.startsWith(CHOOSER_CREATE_PREFIX) -> onCreate?.invoke(key.removePrefix(CHOOSER_CREATE_PREFIX))
                else -> options.firstOrNull { it.first.value == key }?.let { onPick(it.first) }
            }
        },
    )
}

/** Picks one of [options] (key to name), as [CategoryChooser] does a category. */
@Composable
private fun ElementChooser(
    cellId: String,
    options: List<Pair<String, String>>,
    /**
     * User 2026-12-01 (walked: *"Create a category 'pizza'"*): a name no option has makes one — a first row
     * "create “pizza”" while the field holds it. Null: only the options.
     */
    onCreate: ((String) -> Unit)? = null,
    onPick: (String) -> Unit,
) {
    if (options.isEmpty() && onCreate == null) {
        NoteText("None.")
        return
    }
    fun matching(draft: String) = options.filter { (_, title) -> draft.isBlank() || title.contains(draft.trim(), ignoreCase = true) }.take(MAX_CHOOSER_ROWS)
    fun creating(draft: String): List<NamingRow> {
        val title = draft.trim()
        if (onCreate == null || title.isEmpty() || options.any { it.second.equals(title, ignoreCase = true) }) return emptyList()
        return listOf(NamingRow(CHOOSER_CREATE_PREFIX + title, "create “$title”"))
    }
    NamingCell(
        cellId = org.example.project.scheduler.model.CellId(cellId),
        shown = "",
        identityLabel = "Elements",
        identity = { draft -> creating(draft) + matching(draft).map { (key, title) -> NamingRow(key, title) } },
        suggestions = { draft -> matching(draft).map { it.second }.filter { !it.equals(draft.trim(), ignoreCase = true) } },
        onPick = { key ->
            when {
                key.startsWith(CHOOSER_CREATE_PREFIX) -> onCreate?.invoke(key.removePrefix(CHOOSER_CREATE_PREFIX))
                options.any { it.first == key } -> onPick(key)
            }
        },
    )
}

/** What the key of [ElementChooser]'s creation row starts with, before the name typed. */
private const val CHOOSER_CREATE_PREFIX = "create:"

/**
 * User 2026-12-01: **a configurations tree over a configuration the action holds** — a category's settings in its
 * contexts, or the added contexts' own — the ▾ every Search window has, its changes written by [onChange]. Its own ▾
 * state is kept by the composition ([LocalArrowOwner] none), not the window's.
 */
@Composable
internal fun ConfigurationTreeOf(state: SchedulerState, config: SearchDomain.Config, onChange: (SearchDomain.Config) -> Unit, nowMillis: () -> Long) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        val on = SearchDomain.activeSettings(config)
        NoteText(if (on.isEmpty()) "nothing set" else on.joinToString(", ") { it.label })
        androidx.compose.runtime.CompositionLocalProvider(LocalArrowOwner provides null) {
            ConfigurationTreeArrow(state, config, null, onChange, nowMillis, emptyList(), org.example.project.claudelogs.ClaudeLogCatalog.EMPTY)
        }
    }
}

/**
 * User rule 2026-11-13: **an added search configuration shows its state for each window id** — every Search window open
 * and every one saved ([SearchDomain.SearchWindowState]): under the window's id and title, the configuration's own
 * control ([SettingEditor], the one drawing of it) holding that window's state. It writes that window's configuration
 * where the window can be written from here; a saved one (a menu button's) is shown, greyed, and takes no press.
 */
@Composable
private fun ConfigurationStatesAction(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    windows: List<SearchDomain.SearchWindowState>,
    claudeLogs: org.example.project.claudelogs.ClaudeLogCatalog,
) {
    val settings = added.mapNotNull(SearchDomain::settingOf)
    // The app's clock, as the time fields read it: what the change is stamped with ([SearchDomain.withChanged]).
    val now = LocalAppNowMillis.current
    for (setting in settings) {
        ElementHeading(setting.label, settings.size)
        if (windows.isEmpty()) NoteText("No Search window is open or saved.")
        for (window in windows) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    window.id + "  ·  " + window.title + if (window.open) "" else "  ·  saved",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box(if (window.set == null) Modifier.graphicsLayer { alpha = 0.6f } else Modifier) {
                    // Stamped as the ▾ stamps it: a change made here is the user's, in "Recent" and kept on reopening
                    // (user 2026-12-18: a "Children of" cleared here is not healed back, [SearchDomain.healedTreeParent]).
                    SettingEditor(state, setting, window.config, null, { next ->
                        window.set?.invoke(SearchDomain.withChanged(window.config, next, listOf(setting), now()))
                    }, claudeLogs = claudeLogs)
                    if (window.set == null) {
                        // Shown, not changed from here: every press stops on it.
                        Box(
                            Modifier.matchParentSize().pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).changes.forEach { it.consume() }
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

/**
 * User rule 2026-11-25: **an added search configuration's state in each context** ([org.example.project.scheduler.domain.ContextDomain.groups])
 * — rows (user rule 2026-11-26, [SubRowSpec]): per group of contexts a row naming them, "on" or "off" beside, with its
 * "context" row (a link opening a Search window whose added elements are the group's contexts) and its "state" row: the
 * configuration's own control ([SettingEditor]) over the group's first context, a change made in every context of the
 * group ([org.example.project.scheduler.domain.ContextDomain.withChange]), one History Unit.
 */
@Composable
private fun configurationContextStateRows(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    onIntent: (SchedulerIntent) -> Unit,
    onOpenSearch: (SearchDomain.Config) -> Unit,
    claudeLogs: org.example.project.claudelogs.ClaudeLogCatalog,
): List<SubRowSpec> {
    val contexts = org.example.project.scheduler.domain.ContextDomain
    val settings = added.mapNotNull(SearchDomain::settingOf)
    val now = LocalAppNowMillis.current
    return settings.flatMap { setting ->
        val groups = remember(state.contextDefaults, state.elementLinks, setting) { contexts.groups(org.example.project.scheduler.domain.ContextDomain.effectiveDefaults(state), setting) }
        headed(setting.label, settings.size, groups.mapIndexed { index, group ->
            val ids = group.contexts.map { it.id }
            pairRowSpec(
                "group$index",
                contextsNamed(group.contexts),
                // User rule 2026-11-27: the value it holds there beside "on" ([ContextDomain.StateGroup.value]).
                if (group.on) listOfNotNull("on", group.value).joinToString(": ") else "off",
                context = { ContextsLink(ids, onOpenSearch) },
                values = listOf(
                    SubRowSpec("state", "state", copyDetail = if (group.on) listOfNotNull("on", group.value).joinToString(": ") else "off", content = {
                        val shown = contexts.configOf(org.example.project.scheduler.domain.ContextDomain.effectiveDefaults(state), group.contexts.first().id)
                        SettingEditor(state, setting, shown, null, { edited ->
                            // Stamped: the user's change, kept as such (user 2026-12-18, [SearchDomain.healedTreeParent]).
                            val next = SearchDomain.withChanged(shown, edited, listOf(setting), now())
                            var defaults = state.contextDefaults
                            for (context in group.contexts) {
                                val own = contexts.configOf(defaults, context.id)
                                defaults = contexts.written(defaults, context.id, contexts.withChange(own, shown, next))
                            }
                            if (defaults != state.contextDefaults) onIntent(SchedulerIntent.SetContextDefaults(defaults))
                        }, claudeLogs = claudeLogs)
                    }),
                ),
            )
        })
    }
}

/**
 * `docs/general/window_row.md` § *Elements*: *"The action section of the element can be customized directly from it"* — **what the right-click
 * menu of an action row adds to lay the rows out** ([org.example.project.scheduler.domain.ElementActionRows]): hide the row (a category's: all of its
 * rows), move it among those beside it, and bring back the hidden ones, each or all, from any row of the element. [searching]:
 * the bar orders the rows, none is moved.
 */
private fun actionRowLayoutMenu(
    row: SearchDomain.ActionListRow,
    defaults: List<org.example.project.scheduler.domain.ContextDefault>,
    searching: Boolean,
    write: (List<org.example.project.scheduler.domain.ContextDefault>) -> Unit,
): List<MenuAction> {
    val rows = org.example.project.scheduler.domain.ElementActionRows
    val contexts = org.example.project.scheduler.domain.ContextDomain
    val keys = row.group.members.map(SearchDomain::keyOf)
    if (keys.isEmpty()) return emptyList()
    val action = row.action
    fun allOf(group: SearchDomain.ActionGroup): List<SearchDomain.AddedAction> = group.actions + group.inner.flatMap(::allOf)
    val hides = action?.let(::listOf) ?: if (row.group.heading != null) allOf(row.group) else emptyList()
    val beside = row.group.actions
    val at = beside.indexOf(action)
    fun move(step: Int) = action?.let { write(rows.withMoved(defaults, keys, beside, it, step)) }
    val hidden = rows.hidden(defaults, keys)
    return listOfNotNull(
        MenuAction(contexts.HIDE_ROW_ENTRY) { write(rows.withHidden(defaults, keys, hides, on = true)) }.takeIf { hides.isNotEmpty() },
        MenuAction(contexts.MOVE_UP_ENTRY, enabled = !searching && at > 0) { move(-1) }.takeIf { action != null },
        MenuAction(contexts.MOVE_DOWN_ENTRY, enabled = !searching && at < beside.lastIndex) { move(1) }.takeIf { action != null },
        if (hidden.isEmpty()) null else MenuAction(contexts.SHOW_ROWS_ENTRY, hoverPopup = {
            OptionSearchList(
                name = HIDDEN_ROWS_LIST,
                contextId = contexts.menuContextId(HIDDEN_ROWS_LIST, false),
                options = choiceOptions(listOf(null) + hidden, { it?.label ?: "every hidden row" }) { picked ->
                    write(rows.withHidden(defaults, keys, picked?.let(::listOf) ?: hidden, on = false))
                },
                onDismiss = {},
                modifier = Modifier.popupSize(OPTION_MENU_WIDTH, OPTION_MENU_MAX_HEIGHT),
            )
        }) {},
    )
}

/** The list of an element's hidden action rows ([actionRowLayoutMenu]). */
internal const val HIDDEN_ROWS_LIST: String = "hidden action rows"

/**
 * `docs/general/window_row.md` § *Caller*: *"The caller defines the search configuration of the window it summons and other attributes. The
 * user can change it in the action section of the row that has the caller."* — **a row per pop-up window the added elements' rows
 * open** ([org.example.project.scheduler.domain.CallerWindows]): its search configuration, the parts it shows, and, once changed, back to the app's.
 */
@Composable
private fun elementCallerRows(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    onIntent: (SchedulerIntent) -> Unit,
    nowMillis: () -> Long,
): List<SubRowSpec> {
    val windows = org.example.project.scheduler.domain.CallerWindows
    val keys = added.map(SearchDomain::keyOf)
    val callers = keys.map { windows.of(state.pressBindings, it) }.reduceOrNull { a, b -> a.filter { it in b } }.orEmpty()
    val bindings by rememberUpdatedState(state.pressBindings)
    fun write(next: List<org.example.project.scheduler.domain.PressBinding>) { if (next != bindings) onIntent(SchedulerIntent.SetPressBindings(next)) }
    val first = keys.firstOrNull() ?: return emptyList()
    return callers.map { press ->
        val opened = remember(press, keys, state.elementCategories, state.elementLinks, state.mdElements) { keys.associateWith { openedCallerConfig(state, it, press) } }
        val shown = windows.configOf(state.pressBindings, first, press, opened.getValue(first))
        val openedParts = openedCallerParts(press)
        val parts = openedParts.withFlags(windows.bindingOf(state.pressBindings, first, press)?.parts ?: openedParts.flagsText)
        val changed = keys.any { key -> windows.bindingOf(state.pressBindings, key, press)?.let { it.config != null || it.parts != null } == true }
        val on = SearchDomain.activeSettings(shown).joinToString(", ") { it.label }.ifEmpty { "nothing set" }
        SubRowSpec(
            "caller/" + press.name, press.label.replaceFirstChar { it.uppercase() }, callerWindowName(press),
            children = listOfNotNull(
                SubRowSpec("configuration", "search configuration", copyDetail = on, content = {
                    ConfigurationTreeOf(state, shown, { next ->
                        write(keys.fold(bindings) { acc, key ->
                            val open = opened.getValue(key)
                            val own = windows.configOf(acc, key, press, open)
                            windows.with(acc, key, press, open, org.example.project.scheduler.domain.ContextDomain.withChange(own, shown, next))
                        })
                    }, nowMillis)
                }),
                SubRowSpec("parts", "shown", copyDetail = callerParts(parts).filter { it.second }.joinToString(", ") { it.first }, content = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        for ((name, isShown, toggled) in callerParts(parts)) {
                            FrameButton(if (isShown) "✓ " + name else name) {
                                val text = toggled.flagsText.takeIf { it != openedParts.flagsText }
                                write(keys.fold(bindings) { acc, key -> windows.withParts(acc, key, press, text) })
                            }
                        }
                    }
                }),
                if (!changed) null else SubRowSpec("reset", "as the app opens it", content = {
                    FrameButton("back to it") { write(keys.fold(bindings) { acc, key -> windows.reset(acc, key, press) }) }
                }),
            ),
        )
    }
}

private fun callerWindowName(press: org.example.project.scheduler.domain.PressDomain.Press): String = when (press) {
    org.example.project.scheduler.domain.PressDomain.Press.ArrowClick -> "what is under it, where rows open in a pop-up window"
    org.example.project.scheduler.domain.PressDomain.Press.PercentClick -> "its priority weights"
    org.example.project.scheduler.domain.PressDomain.Press.BlankRowClick -> "what can be put under it"
    else -> "its button's window"
}

/** What the pop-up of [press] on [key]'s row opens with, before the user's changes: the very configuration the row gives it. */
private fun openedCallerConfig(state: SchedulerState, key: String, press: org.example.project.scheduler.domain.PressDomain.Press): SearchDomain.Config = when (press) {
    org.example.project.scheduler.domain.PressDomain.Press.ArrowClick ->
        SearchDomain.expandedPopupConfig(state, SearchDomain.Config(expandInPopup = true), key, key, inTree = false)
    org.example.project.scheduler.domain.PressDomain.Press.PercentClick -> weightsPopupConfig(key)
    org.example.project.scheduler.domain.PressDomain.Press.BlankRowClick -> org.example.project.scheduler.domain.ElementTree.childSearchConfig(key, "")
    else -> org.example.project.scheduler.domain.PressDomain.EMPTY_POPUP
}

/** The parts of a caller's window the user shows or hides: each one's name, whether it is shown, and the parts once it is switched. */
private fun callerParts(parts: SearchSplits): List<Triple<String, Boolean, SearchSplits>> {
    val heads = SearchSplits.sectionHeadsRemovedFor(parts, popup = true)
    return listOf(
        Triple("header", !parts.headerRemoved, parts.copy(headerRemoved = !parts.headerRemoved)),
        Triple("search", !parts.searchRemoved, parts.copy(searchRemoved = !parts.searchRemoved)),
        Triple("actions", !parts.actionsRemoved, parts.copy(actionsRemoved = !parts.actionsRemoved)),
        Triple("added elements", !parts.addedRemoved, parts.copy(addedRemoved = !parts.addedRemoved)),
        Triple("section headers", !heads, parts.copy(sectionHeadsRemoved = !heads)),
    )
}

/**
 * User rule 2026-11-26: **what each press does on a row of the added elements' kinds, in each context**
 * ([org.example.project.scheduler.domain.PressDomain.groups]) — rows ([SubRowSpec]): per kind, per group of contexts the
 * presses do the same in, a row naming them with its "context" row (a link opening a Search window of them) and a row per
 * press, what it does beside. Read-only: what changes it is the contexts' own configuration ("Arrange by dragging").
 */
@Composable
private fun elementPressRows(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    onOpenSearch: (SearchDomain.Config) -> Unit,
    onIntent: (SchedulerIntent) -> Unit,
): List<SubRowSpec> {
    val presses = org.example.project.scheduler.domain.PressDomain
    val kinds = added.map { it.kind }.distinct()
    // User rule 2026-11-29 (*"Any button/field that open a window do it because they have this behavior defined in their
    // action section … something the user can change"*): what these elements' own presses do, set here, in every context —
    // first, a click on a button of their row: none, opening the element, or a pop-up window of its own.
    val keys = added.filter { it.kind != SearchDomain.Kind.Creation }.map(SearchDomain::keyOf)
    val own = if (keys.isEmpty()) emptyList() else {
        val now = keys.map { presses.buttonOf(state.pressBindings, it) }.distinct()
        listOf(
            SubRowSpec(
                "own", "these elements' own", "in every context",
                children = listOf(
                    SubRowSpec(
                        "press/" + org.example.project.scheduler.domain.PressDomain.Press.ButtonClick.name, org.example.project.scheduler.domain.PressDomain.Press.ButtonClick.label,
                        copyDetail = now.singleOrNull()?.label ?: "mixed",
                        content = {
                            ChoiceDropDown("button of the row",
                                options = org.example.project.scheduler.domain.PressDomain.ButtonDoes.entries,
                                selected = now.singleOrNull(),
                                label = { it?.label ?: "mixed" },
                                onSelect = { does ->
                                    if (does != null) {
                                        val next = presses.withButton(state.pressBindings, keys, does)
                                        if (next != state.pressBindings) onIntent(SchedulerIntent.SetPressBindings(next))
                                    }
                                },
                            )
                        },
                    ),
                ),
            ),
        )
    }
    return own + kinds.flatMap { kind ->
        val groups = remember(state.contextDefaults, state.elementLinks, kind) { presses.groups(org.example.project.scheduler.domain.ContextDomain.effectiveDefaults(state), kind) }
        headed(kind.label, kinds.size, groups.mapIndexed { index, group ->
            val ids = group.contexts.map { it.id }
            pairRowSpec(
                "group$index",
                contextsNamed(group.contexts),
                "",
                context = { ContextsLink(ids, onOpenSearch) },
                values = group.behaviours.map { behaviour -> SubRowSpec("press/" + behaviour.press.name, behaviour.press.label, behaviour.does) },
            )
        })
    }
}

/**
 * User rule 2026-11-25: **an added menu entry's default presences** ([org.example.project.scheduler.domain.ContextDomain.presences])
 * — rows ([SubRowSpec]): the contexts whose "Entries, in order" names it, those whose entries leave it out, and those that
 * set none (they list whatever their menu gives), each a row naming them, what it is beside, with its "context" row (a
 * link opening a Search window of them) and its "state" row: a switch for the first two — put in at the end of each
 * context's entries, or taken out — one History Unit.
 */
@Composable
private fun optionPresenceRows(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    onIntent: (SchedulerIntent) -> Unit,
    onOpenSearch: (SearchDomain.Config) -> Unit,
): List<SubRowSpec> {
    val contexts = org.example.project.scheduler.domain.ContextDomain
    val entries = added.filter { it.kind == SearchDomain.Kind.Option }.mapNotNull { (it as? SearchDomain.ItemResult)?.id }
    return entries.flatMap { entry ->
        val presences = remember(state.contextDefaults, state.elementLinks, entry) { contexts.presences(org.example.project.scheduler.domain.ContextDomain.effectiveDefaults(state), entry) }
        val groups = listOf(
            Triple(presences.listed, "listed", true),
            Triple(presences.unlisted, "not listed", false),
            Triple(presences.unset, "lists whatever its menu has", null),
        ).filter { it.first.isNotEmpty() }
        headed(entry, entries.size, groups.mapIndexed { index, (group, said, on) ->
            val ids = group.map { it.id }
            pairRowSpec(
                "group$index",
                contextsNamed(group),
                said,
                context = { ContextsLink(ids, onOpenSearch) },
                values = listOfNotNull(
                    on?.let {
                        SubRowSpec("state", "state", copyDetail = if (on) "on" else "off", content = {
                            CompactSwitch(checked = on, onCheckedChange = { next ->
                                val defaults = contexts.withEntry(state.contextDefaults, ids, entry, next)
                                if (defaults != state.contextDefaults) onIntent(SchedulerIntent.SetContextDefaults(defaults))
                            })
                        })
                    },
                ),
            )
        })
    }
}

/** How many elements a selector lists: what is typed narrows the rest. */
private const val MAX_CHOOSER_ROWS: Int = 50

/**
 * User rule 2026-11-12: **"Parents", the parent action of any element** — its children are two fields, each directly
 * under it and named by its grey text ([SearchDomain.ParentsChild]), each opening a headless Search window under it
 * ([PopupSearchField]): the **List of parents** — the parents of the added
 * elements, each with the button that drops it ([SearchDomain.parentsListConfig]); and **Add a parent** — the tasks
 * ([SearchDomain.ADD_PARENT_SEARCH]), a click making one a parent.
 */
@Composable
private fun ElementParentsEditor(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    config: SearchDomain.Config,
    onConfigChange: (SearchDomain.Config) -> Unit,
    run: (SearchDomain.AddedCommand) -> Unit,
    rowId: String,
) {
    val tree = org.example.project.scheduler.domain.ElementTree
    val children = added.map(SearchDomain::keyOf)
    // Each window's own configuration (its bar, its settings — the parent distance): kept with the Search window the
    // row stands in (user rule 2026-11-13, [rememberInsideConfig]), under the field's id ([PopupSearchField]).
    var listConfig by rememberInsideConfig(
        embeddedSearchId("field:" + rowId + "/" + SearchDomain.ParentsChild.List.placeholder), SearchDomain.parentsListConfig(children),
    )
    var addConfig by rememberInsideConfig(
        embeddedSearchId("field:" + rowId + "/" + SearchDomain.ParentsChild.Add.placeholder), SearchDomain.ADD_PARENT_SEARCH,
    )
    // The tasks one of the added elements can be put under: the tree's own rule ([ElementTree.canLink]).
    val below = remember(children, state.elementLinks, state.lists, state.tasks) { children.associateWith { tree.descendantsOf(state, it) } }
    val eligible = remember(below, state.cells) {
        state.tasks.keys.filterTo(HashSet()) { id -> children.any { tree.canLink(state, SearchDomain.taskKey(id), it, below.getValue(it)) } }
    }
    // User rule 2026-11-12: each field is a child of "Parents" directly, named by its grey text.
    for (child in SearchDomain.ParentsChild.entries) {
        Box(Modifier.fillMaxWidth().padding(start = NESTED_ACTION_INDENT)) {
            when (child) {
                SearchDomain.ParentsChild.List ->
                    PopupSearchField(
                        placeholder = child.placeholder,
                        state = state,
                        // Only what is a parent of these elements still: the list's own added elements included.
                        config = remember(state.elementLinks, state.lists, state.cells, state.tasks, children, listConfig) {
                            SearchDomain.parentsListShown(state, children, listConfig)
                        },
                        onConfigChange = { listConfig = it },
                        openedConfig = SearchDomain.parentsListConfig(children),
                        fieldId = rowId + "/" + child.placeholder,
                        modifier = Modifier.fillMaxWidth(),
                        // Dropped: no longer a parent of any added element.
                        onDrop = { parent -> run(SearchDomain.AddedCommand.ElementParent(SearchDomain.keyOf(parent), on = false)) },
                        // A task's last place in the tree is not taken from it.
                        canDrop = { parent -> children.any { tree.canUnlink(state, SearchDomain.keyOf(parent), it) } },
                    )
                SearchDomain.ParentsChild.Add ->
                    Row(Modifier.fitsShownWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PopupSearchField(
                        placeholder = child.placeholder,
                        state = state,
                        config = addConfig,
                        onConfigChange = { addConfig = it },
                        openedConfig = SearchDomain.ADD_PARENT_SEARCH,
                        fieldId = rowId + "/" + child.placeholder,
                        modifier = Modifier.weight(1f),
                        picker = { close ->
                            SearchPicker(
                                eligible = eligible,
                                canPick = true,
                                onPick = { taskId ->
                                    val parent = SearchDomain.taskKey(taskId)
                                    // Anomaly 2026-11-13 (a pick that added no parent): what each pick asked and made.
                                    val intents = tree.parentIntents(state, children, parent, on = true)
                                    org.example.project.scheduler.platform.Diagnostics.log(
                                        "[parents] pick $parent for $children: ${intents.map { it::class.simpleName }}",
                                    )
                                    run(SearchDomain.AddedCommand.ElementParent(parent, on = true))
                                    addConfig = addConfig.copy(query = "")
                                    close()
                                },
                                // Anomaly 2026-11-19: the task kind's creation row first — a new task, made the parent.
                                onNewTask = {
                                    run(SearchDomain.AddedCommand.NewParentTask(addConfig.query))
                                    addConfig = addConfig.copy(query = "")
                                    close()
                                },
                                onCancel = close,
                            )
                        },
                    )
                    // User rule 2026-11-02: beside it, the button adding the element this window comes from.
                    ElementSourceButton(state, added, config, run)
                    }
            }
        }
    }
}

/**
 * User rule 2026-11-02, "Add a parent": the selector, of what can be a parent of an added element ([ElementTree.canLink]), and
 * beside it the button adding the element this Search window comes from ([SearchDomain.Config.elementSource]).
 */
@Composable
private fun ElementParentEditor(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    config: SearchDomain.Config,
    run: (SearchDomain.AddedCommand) -> Unit,
) {
    val tree = org.example.project.scheduler.domain.ElementTree
    val children = added.map(SearchDomain::keyOf)
    val below = remember(children, state.elementLinks, state.lists, state.tasks) { children.associateWith { tree.descendantsOf(state, it) } }
    fun allowed(parent: String) = children.any { tree.canLink(state, parent, it, below.getValue(it)) }
    val options = remember(below, state.categories, state.periodKinds, state.alarms, state.timers, state.chronos, state.quotas, state.chores, state.workplaceSetups) { tree.pickable(state).filter { allowed(it.first) } }
    Row(Modifier.fitsShownWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.weight(1f)) {
            ElementChooser("search/element-add-parent", options) { run(SearchDomain.AddedCommand.ElementParent(it, on = true)) }
        }
        ElementSourceButton(state, added, config, run)
    }
}

/**
 * User rule 2026-11-02: the button making the element this Search window comes from ([SearchDomain.Config.elementSource]) a
 * parent of the added elements, greyed where it cannot be one of any ([ElementTree.canLink]). Nothing without a source.
 */
@Composable
private fun ElementSourceButton(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    config: SearchDomain.Config,
    run: (SearchDomain.AddedCommand) -> Unit,
) {
    val tree = org.example.project.scheduler.domain.ElementTree
    val source = config.elementSource ?: return
    val sourceName = remember(source, state.tasks, state.timers, state.alarms, state.chronos, state.workplaceSetups) {
        SearchDomain.resolve(state, listOf(source), { emptyMap() }).singleOrNull()?.name
    } ?: return
    val allowed = remember(source, added, state.elementLinks, state.lists, state.tasks) {
        added.any { tree.canLink(state, source, SearchDomain.keyOf(it)) }
    }
    FrameButton("Add " + sourceName, enabled = allowed) {
        run(SearchDomain.AddedCommand.ElementParent(source, on = true))
    }
}

/**
 * A framed text button — the look of the Search window's "⚙ All configurations" — greyed and inert while
 * [enabled] is false.
 */
@Composable
internal fun FrameButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    Text(
        text = searchHighlighted(text),
        style = MaterialTheme.typography.labelLarge,
        color = color,
        maxLines = 1,
        // Squeezed, it is cut — never wrapped under itself.
        softWrap = false,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .border(1.dp, if (enabled) MaterialTheme.colorScheme.outlineVariant else color, RoundedCornerShape(6.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 10.dp, vertical = buttonVerticalPadding(6.dp)),
    )
}

/**
 * User rule 2026-10-18: **when a new alarm or reminder is set** — the default configuration's "Date and time" (an
 * alarm's) or "Time" ([org.example.project.scheduler.domain.NewElementTimes]): where its date comes from, and where its
 * time of day comes from — the day / the time it is made, the one of the element whose "New" made it, or a time of its own.
 */
@Composable
private fun NewElementTimesEditor(
    times: org.example.project.scheduler.domain.NewElementTimes,
    withDate: Boolean,
    onChange: (org.example.project.scheduler.domain.NewElementTimes) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(COMPACT_ROW_GAP)) {
        if (withDate) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NoteText("date", color = MaterialTheme.colorScheme.onSurface)
                ChoiceDropDown("NewElementTimesEditor",
                    options = org.example.project.scheduler.domain.NewDate.entries,
                    selected = times.date,
                    label = { it.label },
                    onSelect = { onChange(times.copy(date = it)) },
                    modifier = Modifier.width(260.dp),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NoteText("time", color = MaterialTheme.colorScheme.onSurface)
            ChoiceDropDown("NewElementTimesEditor#2",
                options = org.example.project.scheduler.domain.NewTime.entries,
                selected = times.time,
                label = { it.label },
                onSelect = { onChange(times.copy(time = it)) },
                modifier = Modifier.width(260.dp),
            )
            if (times.time == org.example.project.scheduler.domain.NewTime.Fixed) {
                TimeOfDayField(times.fixedMinutes, enabled = true) { minutes -> onChange(times.copy(fixedMinutes = minutes)) }
                InstantButtons { at -> onChange(times.copy(fixedMinutes = minuteOfDayOf(at))) }
            }
        }
    }
}

/**
 * User rule 2026-11-01: **the windows of each added workplace setup**: a file explorer, with a field per tab, or an app on
 * one folder (VS Code, Claude Code in cmd). Written as it is typed, one History Unit per field typed into.
 */
@Composable
private fun WorkplaceWindowsEditor(state: SchedulerState, added: List<SearchDomain.Result>, run: (SearchDomain.AddedCommand) -> Unit) {
    val setups = SearchDomain.addedWorkplaceSetupsOrDefault(state, added)
    fun write(id: String, windows: List<org.example.project.scheduler.domain.WorkplaceWindow>, editKey: String? = null) =
        SearchDomain.workplaceEdits(state, setOf(id), editKey) { it.copy(windows = windows) }.forEach { run(SearchDomain.AddedCommand.Raw(it)) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (setup in setups) {
            ElementHeading(
                if (setup.id == SearchDomain.DEFAULT_CONFIGURATION_ID) "Default configuration" else setup.title.ifBlank { "Workplace setup" },
                setups.size,
            )
            setup.windows.forEachIndexed { windowAt, window ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(window.app.label + " " + (windowAt + 1), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                        FrameButton("Remove window") { write(setup.id, setup.windows.filterIndexed { i, _ -> i != windowAt }) }
                    }
                    // User rule 2026-11-04: a file explorer window the setup opens is maximized, unless turned off here.
                    if (window.app.tabbed) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            androidx.compose.material3.Switch(
                                checked = window.maximized,
                                onCheckedChange = { on ->
                                    write(setup.id, setup.windows.mapIndexed { i, w -> if (i == windowAt) w.copy(maximized = on) else w })
                                },
                            )
                            NoteText("Maximized when opened (not when its tabs are added to a window already open)", color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    window.tabs.forEachIndexed { tabAt, path ->
                        fun replaced(tabs: List<String>) =
                            setup.windows.mapIndexed { i, w -> if (i == windowAt) w.copy(tabs = tabs) else w }
                        Row(Modifier.fitsShownWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            androidx.compose.runtime.key(setup.id, windowAt, tabAt) {
                                OutlinedTextField(
                                    value = path,
                                    onValueChange = { text ->
                                        write(
                                            setup.id, replaced(window.tabs.mapIndexed { i, t -> if (i == tabAt) text else t }),
                                            "workplace/" + setup.id + "/" + windowAt + "/" + tabAt,
                                        )
                                    },
                                    singleLine = true,
                                    label = {
                                        Text(if (window.app.tabbed) "Tab " + (tabAt + 1) + " path" else "Folder")
                                    },
                                    modifier = Modifier.weight(1f).leaveFocusOnOutsidePress(),
                                )
                            }
                            if (window.app.tabbed) CrossButton(enabled = window.tabs.size > 1) { write(setup.id, replaced(window.tabs.filterIndexed { i, _ -> i != tabAt })) }
                        }
                    }
                    if (window.app.tabbed) {
                        FrameButton("+ Tab") {
                            write(setup.id, setup.windows.mapIndexed { i, w -> if (i == windowAt) w.copy(tabs = w.tabs + "") else w })
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                org.example.project.scheduler.domain.WorkplaceApp.entries.forEach { app ->
                    FrameButton("+ " + app.label + " window") {
                        write(setup.id, setup.windows + org.example.project.scheduler.domain.WorkplaceWindow(app = app))
                    }
                }
            }
        }
    }
}

/**
 * User rule 2026-11-01: **the button that applies the added workplace setups**, on the device of their OS. It opens windows
 * and types into them, a tab at a time, while the keyboard is left alone: what went wrong is said under it.
 */
@Composable
private fun WorkplaceApplyButton(setups: List<org.example.project.scheduler.domain.WorkplaceSetup>, runs: WorkplaceRuns, family: (org.example.project.scheduler.domain.WorkplaceSetup) -> List<org.example.project.scheduler.domain.WorkplaceSetup>) {
    // Applying one applies what stands under it (user rule 2026-11-02): it can be applied for them alone.
    val can = setups.flatMap(family).distinctBy { it.id }.filter { runs.canApply(it) }
    val running = setups.any { runs.isRunning(it.id) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FrameButton(if (running) "Opening…" else "Apply", enabled = can.isNotEmpty() && !running) {
            runs.applyAll(can)
        }
        val error = setups.firstNotNullOfOrNull { runs.errorOf(it.id) }
        val other = setups.firstOrNull { it.os != runs.here }
        when {
            error != null -> NoteText(error, color = MaterialTheme.colorScheme.error)
            other != null -> NoteText("For " + other.os.label + ": this device applies none of those.")
            setups.isNotEmpty() && can.isEmpty() -> NoteText("Give it a path first.")
        }
    }
}

/**
 * User rule 2026-11-12: how the "Children" action ([SearchDomain.AddedAction.TaskChildren]) draws a task's children — the
 * Search window's own sub-tree drawing, as an expanded row's ([SearchSubtree]), which only the window can build. Null
 * where no window gives it: the action then shows the task's heading alone.
 */
internal val LocalTaskChildren =
    androidx.compose.runtime.compositionLocalOf<(@Composable (TaskId, org.example.project.scheduler.model.CellListId) -> Unit)?> { null }

/**
 * User 2026-12-01: **a text field written once, when the typing ends** - Enter or the focus leaving - so one rename is one
 * History Unit; Escape gives back [value]. It follows [value] while it is not being typed in.
 */
@Composable
internal fun CommitTextField(value: String, placeholder: String, enabled: Boolean, onCommit: (String) -> Unit) {
    var draft by remember(value) { mutableStateOf(value) }
    var typing by remember { mutableStateOf(false) }
    fun commit() {
        if (typing && draft != value) onCommit(draft)
        typing = false
    }
    OutlinedTextField(
        value = if (typing) draft else value,
        onValueChange = { typing = true; draft = it },
        enabled = enabled,
        singleLine = true,
        placeholder = if (placeholder.isEmpty()) null else { { Text(placeholder) } },
        modifier = Modifier
            .fillMaxWidth()
            .leaveFocusOnOutsidePress()
            .onFocusChanged { if (!it.isFocused) commit() }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.Enter, Key.NumPadEnter -> { commit(); true }
                    Key.Escape -> if (typing) { draft = value; typing = false; true } else false
                    else -> false
                }
            },
    )
}

/** User 2026-12-01: the categories [chosen], each with its \u2715 ([onRemove]), and the field adding one of [options]. */
@Composable
private fun CategoryList(
    cellId: String,
    chosen: List<Pair<CategoryId, String>>,
    options: List<Pair<CategoryId, String>>,
    onAdd: (CategoryId) -> Unit,
    onRemove: (CategoryId) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (chosen.isEmpty()) Text("None.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for ((id, title) in chosen) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f, fill = false))
                FrameButton("\u2715") { onRemove(id) }
            }
        }
        CategoryChooser(cellId = cellId, options = options, enabled = true, onPick = onAdd)
    }
}

/**
 * User 2026-12-09 (*"a set of tasks must appear at least 15h in a specific time interval"*): **a total of time the added
 * elements must have between two instants** — a line of the user's rules ([TimeTotals]), written by this form so a new
 * user never writes the syntax: *at least* [15h] *from* [now] *until* [day and time] **Add**. The totals already naming
 * them are listed above it, each with its ✕. A set the app refuses is not applied: the notice says why.
 */
@Composable
private fun TimeTotalForm(state: SchedulerState, elements: List<String>, nowMillis: () -> Long, run: (SearchDomain.AddedCommand) -> Unit) {
    if (elements.isEmpty()) {
        NoteText("—")
        return
    }
    val tz = remember { kotlinx.datetime.TimeZone.currentSystemDefault() }
    val totals = remember(state.userRules) {
        state.userRules.lines().filter(TimeTotals::isTotalLine).mapNotNull { line -> TimeTotals.parse(line, tz).getOrNull()?.let { line to it } }
    }
    // What is written is worked out on the account, never on a refused text shown as made.
    val account = (LocalHeldAccount.current ?: state).userRules
    fun write(text: String) = run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetUserRules(text)))
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((line, total) in totals.filter { (_, t) -> t.elements.any { it in elements } }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "at least ${TimeTotals.formatDuration(total.amountMillis)} of ${total.elements.joinToString(" or ")} " +
                        "from ${TimeTotals.formatInstant(total.fromMillis, tz)} until ${TimeTotals.formatInstant(total.toMillis, tz)}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                CrossButton { write(account.lines().filterNot { it == line }.joinToString("\n")) }
            }
        }
        val now = nowMillis()
        var amount by remember { mutableStateOf("") }
        var from by remember { mutableStateOf(TimeTotals.formatInstant(now, tz)) }
        var until by remember { mutableStateOf("") }
        val amountMillis = TimeTotals.parseDuration(amount)
        val fromMillis = TimeTotals.parseInstant(from, tz)
        val untilMillis = TimeTotals.parseInstant(until, tz)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("at least", style = MaterialTheme.typography.bodyMedium)
            InfoHint("A duration: 15h, 90min, 1h30min.") {
                OutlinedTextField(
                    value = amount, onValueChange = { amount = it }, singleLine = true,
                    isError = amount.isNotBlank() && amountMillis == null,
                    placeholder = { Text("15h") }, modifier = Modifier.width(90.dp),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("from", style = MaterialTheme.typography.bodyMedium)
            InfoHint("A day and a time, YYYY-MM-DD HH:MM, on this device's clock.") {
                OutlinedTextField(
                    value = from, onValueChange = { from = it }, singleLine = true,
                    isError = fromMillis == null, modifier = Modifier.width(170.dp),
                )
            }
            FrameButton("Now") { from = TimeTotals.formatInstant(nowMillis(), tz) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("until", style = MaterialTheme.typography.bodyMedium)
            InfoHint("A day and a time, YYYY-MM-DD HH:MM, on this device's clock.") {
                OutlinedTextField(
                    value = until, onValueChange = { until = it }, singleLine = true,
                    isError = until.isNotBlank() && untilMillis == null,
                    placeholder = { Text("YYYY-MM-DD HH:MM") }, modifier = Modifier.width(170.dp),
                )
            }
        }
        val ready = amountMillis != null && fromMillis != null && untilMillis != null && untilMillis > fromMillis
        FrameButton("Add", enabled = ready) {
            val line = TimeTotals.lineOf(amountMillis!!, elements, fromMillis!!, untilMillis!!, tz)
            write(if (account.isBlank()) line else account.trimEnd() + "\n" + line)
            amount = ""
            until = ""
        }
        NoteText(
            if (elements.size > 1) "Together: the time of any of them counts. The scheduler lays what is missing ahead."
            else "The scheduler lays what is missing ahead, spread over the free time until the end.",
        )
    }
}

/**
 * User 2026-12-31 (*"Extend them"*): **how often the added elements must come back** — a line of the user's rules ([WindowGoals]), written by this
 * form so a new user never writes the syntax: *in any* [3h] *from* [any other task], [1] *times* [10min] **Add**. Those already naming them are
 * listed above it, each with its ✕.
 */
@Composable
internal fun WindowGoalForm(state: SchedulerState, elements: List<String>, run: (SearchDomain.AddedCommand) -> Unit) {
    if (elements.isEmpty()) {
        NoteText("—")
        return
    }
    val goals = remember(state.userRules) {
        state.userRules.lines().filter(WindowGoals::isGoalLine).mapNotNull { line -> runCatching { line to WindowGoals.parse(line) }.getOrNull() }
    }
    val account = (LocalHeldAccount.current ?: state).userRules
    fun write(text: String) = run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetUserRules(text)))
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((line, goal) in goals.filter { (_, g) -> g.elements.any { it in elements } }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    WindowGoals.lineOf(goal.withinMillis, goal.from, goal.times, goal.lengthMillis, goal.elements).removePrefix("- "),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                CrossButton { write(account.lines().filterNot { it == line }.joinToString("\n")) }
            }
        }
        var within by remember { mutableStateOf("") }
        var from by remember { mutableStateOf("") }
        var times by remember { mutableStateOf("1") }
        var length by remember { mutableStateOf("") }
        val withinMillis = TimeTotals.parseDuration(within)
        val lengthMillis = TimeTotals.parseDuration(length)
        val count = times.trim().toIntOrNull()?.takeIf { it in 1..WindowGoals.MOST_TIMES }
        val fromKnown = from.isBlank() || UserRules.tasksOfElement(state, from.trim()).isNotEmpty()
        @Composable
        fun Field(value: String, placeholder: String, width: Int, wrong: Boolean, onChange: (String) -> Unit) = OutlinedTextField(
            value = value, onValueChange = onChange, singleLine = true, isError = value.isNotBlank() && wrong,
            placeholder = { Text(placeholder) }, modifier = Modifier.width(width.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("in any", style = MaterialTheme.typography.bodyMedium)
            InfoHint("A duration: 3h, 90min, 1h30min. A night, or an hour with nothing planned, is no part of it.") {
                Field(within, "3h", 90, withinMillis == null) { within = it }
            }
            Text("from", style = MaterialTheme.typography.bodyMedium)
            InfoHint("The task or category those hours are counted from. Empty: any other task.") {
                Field(from, "any other task", 170, !fromKnown) { from = it }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("have", style = MaterialTheme.typography.bodyMedium)
            InfoHint("How many separate times, 1 to ${WindowGoals.MOST_TIMES}.") { Field(times, "1", 64, count == null) { times = it } }
            Text(if (count == 1) "time" else "times", style = MaterialTheme.typography.bodyMedium)
            InfoHint("How long each lasts at least: 10min, 1h.") { Field(length, "10min", 90, lengthMillis == null) { length = it } }
        }
        val problem = if (withinMillis != null && lengthMillis != null && count != null) WindowGoals.problemOf(withinMillis, count, lengthMillis) else null
        if (problem != null) NoteText("This cannot be had: $problem.", color = MaterialTheme.colorScheme.error)
        if (!fromKnown) NoteText("\"${from.trim()}\" is no task nor category.", color = MaterialTheme.colorScheme.error)
        FrameButton("Add", enabled = withinMillis != null && lengthMillis != null && count != null && problem == null && fromKnown) {
            val line = WindowGoals.lineOf(withinMillis!!, listOfNotNull(from.trim().takeIf { it.isNotEmpty() }), count!!, lengthMillis!!, elements)
            write(if (account.isBlank()) line else account.trimEnd() + "\n" + line)
            within = ""
            length = ""
        }
        NoteText(if (elements.size > 1) "Any of them counts, one after the other too." else "The scheduler keeps it before the percentages, wherever the task may be.")
    }
}

/**
 * User 2026-12-09 (*"The user can customize as much as they want the optimization goals"*): **a goal of the scheduler on
 * the added elements** — the `goals:` line of the user's rules ([UserGoals]), written by this form so a new user never
 * writes the syntax: *I want* ○ less of it ○ more of it, *and it counts* ○ more than the percentages ○ as much as them
 * ○ only to break a tie, **Add**. The goals already naming them are listed above, each with its ✕. A goal replaces
 * nothing of the percentages: it is weighed with them, in the order chosen.
 */
@Composable
private fun GoalForm(state: SchedulerState, elements: List<String>, run: (SearchDomain.AddedCommand) -> Unit) {
    if (elements.isEmpty()) {
        NoteText("—")
        return
    }
    // Drawn: what [state] shows; written: worked out on the account ([LocalHeldAccount]).
    val shownGoals = remember(state.userRules) { UserGoals.of(state) }
    val account = LocalHeldAccount.current ?: state
    val current = remember(account.userRules) { UserGoals.of(account) }
    fun write(goalsLine: String?) {
        val others = account.userRules.lines().filterNot(UserGoals::isGoalsLine).joinToString("\n").trimEnd()
        val text = listOfNotNull(others.takeIf { it.isNotBlank() }, goalsLine).joinToString("\n")
        run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetUserRules(text)))
    }
    @Composable
    fun Choice(label: String, chosen: Boolean, onClick: () -> Unit) {
        Text(
            (if (chosen) "◉ " else "○ ") + label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.clickable(onClick = onClick).padding(vertical = 2.dp),
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (goal in shownGoals.goals.filter { g -> g.elements.any { it in elements } }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    (if (goal.maximize) "more of " else "less of ") + goal.elements.joinToString(" or ") +
                        when {
                            goal.tier > 0 -> ", more than the percentages"
                            goal.tier < 0 -> ", only to break a tie"
                            else -> ", as much as the percentages"
                        },
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                CrossButton { write(UserGoals.lineWithout(current, goal)) }
            }
        }
        var maximize by remember { mutableStateOf(false) }
        var tier by remember { mutableStateOf(UserGoals.Tier.With) }
        Text("I want", style = MaterialTheme.typography.bodyMedium)
        Choice("less of it", !maximize) { maximize = false }
        Choice("more of it", maximize) { maximize = true }
        Text("and it counts", style = MaterialTheme.typography.bodyMedium)
        for (t in UserGoals.Tier.entries) Choice(t.label, tier == t) { tier = t }
        FrameButton("Add") { write(UserGoals.lineWith(current, elements, maximize, tier)) }
        NoteText(
            "The percentages are the share each task is given. A goal moves the plan from them: " +
                "less of it leaves it out where another task can run, more of it gives it the free time it may have.",
        )
    }
}

/** User 2026-12-09: one line of each of [timers]' run ([RunPart]), each named where there are several. */
@Composable
private fun TimerPartRows(timers: List<TimerEntry>, handlers: AddedActionHandlers, part: RunPart) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (timer in timers) key(timer.id) {
            // A row of the section (docs/general/window_row.md: *"The UI of the app is composed of rows … and windows"*).
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.callerRow(0, "timer ${timer.id} $part")) {
                if (timers.size > 1) Text(timer.label.ifBlank { "Timer" }, style = MaterialTheme.typography.labelLarge)
                handlers.timerRunPart(setOf(AlarmWindowSubject(timer.id, AlarmWindowSubject.Kind.Timer)), part)
            }
        }
    }
}

/**
 * User 2026-12-10 (*"Clicking B of the resume button shows a pop-up window with the element-value pairs, and clicking B of
 * the reset button shows a pop-up window with the element selector row for this action"*; *"If instead it opens a pop-up
 * window, the value changer row appears also in the pop-up window"*): **B of one of a run's two buttons** ([RunButton]),
 * its rows in a pop-up. The start button's: the pairs of [value] — the start button's two states, running or stopped
 * ([SearchDomain.pairValueText]) — every element of [kind] gathered by its state, [ownKeys]' pair first, each with its
 * "context" field, its two values and its bin, the + after them; the same pairs and writes as everywhere
 * ([rememberContextPairs]). The reset button's: its "elements" row and the "Reset" row acting on them, red where one is no
 * [kind] ([SearchDomain.selectorProblem]).
 */
@Composable
private fun RunButtonB(
    button: RunButton,
    host: ActionSectionHost,
    row: SearchDomain.ActionListRow,
    value: SearchDomain.AddedAction,
    kind: SearchDomain.Kind,
    ownKeys: List<String>,
    onIntent: (SchedulerIntent) -> Unit,
    nowMillis: () -> Long,
    control: @Composable () -> Unit,
) {
    val state = host.state
    when (button) {
        RunButton.Start -> BPopup(EVERY_VALUE_LABEL, "Run: every element's value", control = control, rows = {
            val model = rememberContextPairs(host, row.copy(action = value), value, first = ownKeys.toSet()) { writes ->
                writes.forEach { w -> SearchDomain.addedIntents(state, w.to, w.command, nowMillis()).forEach(onIntent) }
            }
            val pairs = model.pairs.mapIndexedNotNull { index, pair ->
                if (pair.removed) return@mapIndexedNotNull null
                val running = model.valuesOf(pair).firstOrNull()
                    ?.let { SearchDomain.pairValueText(state, value, it) }
                    ?.let { it == SearchDomain.RUN_RUNNING }
                BRow("pair$index", SearchDomain.contextPairTitle(pairNames(pair, model).orEmpty()), trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(B_FIELD_WIDTH)) { ContextPairContext(model, index) }
                        RunValueChips(running) { r -> SearchDomain.runValueIntents(state, model.keysOf(pair), r, nowMillis()).forEach(onIntent) }
                        PairBinButton { model.setPairs(SearchDomain.withoutPair(model.pairs, index)) }
                    }
                })
            }
            val warning = model.problem()?.let { BRow("warning", "its pairs", problem = it) }
            listOfNotNull(warning) + pairs + BRow("new", "a new pair", trailing = { NewPairButton { model.setPairs(SearchDomain.withNewPair(model.pairs)) } })
        })
        RunButton.Reset -> BPopup(SearchDomain.ON_OTHERS_LABEL, "Reset: on other elements", control = control, rows = {
            var keys by remember { mutableStateOf(ownKeys) }
            val chosen = remember(keys, state) { SearchDomain.resolve(state, keys, { emptyMap() }) }
            val problem = SearchDomain.selectorProblem(kind, RESET_LABEL, chosen)
                ?.let { p -> p.withFix(RowProblem.TAKE_THEM_OUT) { keys = keys.filter { it !in p.keys } } }
            listOf(
                BRow("elements", SearchDomain.SELECTOR_ROW_TITLE, trailing = {
                    ElementSelectorField(state, kind, keys, { keys = it }, row.id + "/reset/" + ownKeys.joinToString(","), Modifier.width(B_FIELD_WIDTH))
                }),
                BRow("reset", RESET_LABEL, problem = problem, trailing = {
                    FrameButton(RESET_LABEL, enabled = problem == null) { SearchDomain.runResetIntents(state, keys).forEach(onIntent) }
                }),
            )
        })
    }
}

/** A run's reset button's name, its B's "value changer" row ([RunButtonB]). */
internal const val RESET_LABEL: String = "Reset"
