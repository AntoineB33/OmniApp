package org.example.project.scheduler.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import org.example.project.scheduler.domain.PeriodDrawing
import org.example.project.scheduler.domain.PeriodFormula
import org.example.project.scheduler.domain.PeriodFormulaToken
import org.example.project.scheduler.domain.PeriodKindStyle
import org.example.project.ui.periodDrawing
import org.example.project.ui.AppDropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.staticCompositionLocalOf
import org.example.project.scheduler.domain.CalendarLockDomain
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.VerticalDivider
import org.example.project.ui.outsidePressPart
import org.example.project.ui.tracksHover
import org.example.project.ui.checkRangeShift
import androidx.compose.material3.MaterialTheme
import org.example.project.ui.OutlinedTextField
import org.example.project.ui.leavesEditOnEnter
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import org.example.project.ui.onTaskCell
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Alignment
import org.example.project.ui.SECTION_SEPARATOR_THICKNESS
import org.example.project.ui.SectionArrow
import org.example.project.ui.SectionSeparator
import org.example.project.ui.sectionWidth
import org.example.project.ui.keepsWidthAbove
import org.example.project.ui.togglesSection
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isCtrlPressed as pointerCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed as pointerShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import org.example.project.ui.consumeUntilUp
import org.example.project.ui.awaitTouchLongPress
import org.example.project.ui.TouchPressOutcome
import org.example.project.scheduler.domain.RelativePriorityDomain
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.perf.Perf
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SchedulerDomain.VisibleOccurrence
import org.example.project.scheduler.domain.TaskPathsDomain
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.CellListId
import org.example.project.scheduler.model.PriorityWeightPin
import org.example.project.scheduler.model.RelativePriorityPinKey
import org.example.project.scheduler.model.ScheduleUnitEntry
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.WellKnownIds
import kotlin.math.roundToInt
import org.example.project.scheduler.persistence.SchedulerStore
import org.example.project.scheduler.platform.isDeadKey
import org.example.project.scheduler.platform.readSystemClipboardText
import org.example.project.scheduler.platform.writeSystemClipboardText
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.CellEditMode
import org.example.project.scheduler.state.EditExitNavigation
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.state.SelectionNavigate
import org.example.project.scheduler.state.defaultSubtreeIsEmpty
import org.example.project.ui.ControlChords
import org.example.project.ui.INDENT_STEP_DP
import org.example.project.ui.PERCENT_COLUMN_WIDTH
import org.example.project.ui.PRIORITY_COLUMN_MAX
import org.example.project.ui.PRIORITY_COLUMN_MIN
import org.example.project.ui.SheetColors
import org.example.project.ui.ShortcutHint
import org.example.project.ui.borderColor
import org.example.project.ui.borderWidth
import org.example.project.ui.fill
import org.example.project.ui.isModifierKey
import org.example.project.ui.taskCellOutline
import org.example.project.ui.TransientPopupLayer
import org.example.project.ui.TaskPalette
import org.example.project.ui.TaskTitleLabel
import org.example.project.ui.TaskHueMemo
import org.example.project.ui.rememberTaskHues
import org.example.project.ui.transientMenuDismissal
import org.example.project.ui.AppWindowFrame
import org.example.project.ui.rememberWindowFrameState
import org.example.project.ui.TaskSheetExpandArrow
import org.example.project.ui.taskSwatch
import org.example.project.ui.TaskSheetTitleBounds
import org.example.project.ui.taskSheetTitleBounds
import org.example.project.ui.taskSheetGuideLines
import org.example.project.ui.printableChar
import org.example.project.ui.EditMenuItem
import org.example.project.ui.addedOutline
import org.example.project.ui.EditModeMenuBlock
import org.example.project.ui.TaskCategoryCell
import org.example.project.ui.EditModeOption
import kotlinx.coroutines.withTimeoutOrNull
import org.example.project.ui.verticalScrollWithBar

/** Width of one weight-table column (text field + stacked +/- buttons + pin button). */
private val WEIGHT_COLUMN_WIDTH = 130.dp

/** PRD §10: width of the per-task minimum-time field (minutes input + stacked +/- buttons + unit). */
private val MIN_TIME_COLUMN_WIDTH = 72.dp

/**
 * PRD §2: the height of the **root strip** — the one row drawn with no title and no columns, so the expand
 * arrow's own 20 dp box IS the row. Short enough to read as a header for the tree rather than as a row of
 * it, and big enough to right-click, which is what the row is for.
 */
private val COMPACT_ROW_MIN_HEIGHT = 20.dp

/**
 * The **normal** height of a task row — a one-line title. A longer title wraps and grows its row; this is the
 * height it grows from, and the band the tree's pinned parent row takes at the top of its viewport
 * ([TaskTreeView]).
 */
internal val TASK_ROW_MIN_HEIGHT = 28.dp

/**
 * Renders a priority fraction (0..1) as a percentage with at most one decimal: 50%, 33.3%, 0.4%.
 *
 * `internal`, not private: every readout of an absolute priority prints it through this one rounding — a
 * second copy is how two readouts of one number start disagreeing at the first decimal.
 */
internal fun formatPriorityPercent(fraction: Double): String {
    val tenths = (fraction * 1000).roundToInt()
    val whole = tenths / 10
    val decimal = tenths % 10
    return if (decimal == 0) "$whole%" else "$whole.$decimal%"
}

/** Renders a weight value with a decimal comma, dropping a redundant ",0" (PRD §5 "numbers and comma"). */
private fun formatWeight(value: Double): String {
    val text = if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
    return text.replace('.', ',')
}

/**
 * Pending drop location during a double-click & drag move. Keyed by [renderVia] as well as
 * [cellId] so the blue drop line is shown only on the dragged occurrence and not on mirrored
 * copies of the same cell expanded elsewhere (PRD §3: "the blue line and blur aren't mirrored").
 */
internal data class MoveDropTarget(
    val cellId: CellId,
    val insertBefore: Boolean,
    val renderVia: CellId?,
)

/**
 * [title] with every hit of a search shaded (the Search window's sub-trees). Falls back to the plain string when nothing matches, so a row outside the search
 * allocates no annotations at all.
 *
 * The empty title still renders as a single space, as it did before: a zero-width row would collapse the
 * cell and misalign the sub-list's percentage column.
 */
private fun highlightedTitle(
    title: String,
    ranges: List<IntRange>,
): AnnotatedString {
    val text = title.ifEmpty { " " }
    if (ranges.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        for (range in ranges) {
            if (range.first < 0 || range.last >= text.length) continue
            addStyle(
                SpanStyle(background = SheetColors.searchMatchFill),
                range.first,
                range.last + 1,
            )
        }
    }
}

@Composable
fun TaskSchedulerScreen(
    modifier: Modifier = Modifier,
    /** False while the tree's window is reduced to the bar: no keystroke may reach a tree nobody sees. */
    keyboardEnabled: Boolean = true,
    store: SchedulerStore? = null,
    vm: TaskSchedulerViewModel = viewModel { TaskSchedulerViewModel(store = store) },
    // PRD §5: opening/closing the priority-weight window is hoisted to the app so the window can be drawn
    // on the top floating-window layer (above the calendar) and dismissed by clicks anywhere. Pass the
    // sub-list id to open it, or null to close. Defaults make the screen usable standalone (previews/tests).
    onSetWeightWindow: (CellListId?) -> Unit = {},
    // PRD §5: same hoisting for the relative-priority window (the percentage's right-click menu). Pass the
    // clicked cell's id to open it, or null to close.
    onSetRelativeWindow: (CellId?) -> Unit = {},
    // PRD §13: the same hoisting for the two per-object windows the tree opens — the "edit task" window and the
    // "deep copy" depth window. Drawn by the app so they land on the top layer, above every floating window.
    onSetEditTask: (TaskId?) -> Unit = {},
    /** PRD §5: opens a category's own edit window — hoisted to the app like [onSetEditTask]. */
    onSetEditCategory: (org.example.project.scheduler.model.CategoryId?) -> Unit = {},
    onSetDeepCopyCell: (CellId?) -> Unit = {},
    /** PRD §4: whether the default sub-tree's window is open, and its toggle — the button atop the configuration. */
    defaultSubtreeWindowOpen: Boolean = false,
    onToggleDefaultSubtree: () -> Unit = {},
    /**
     * User rule 2026-10-20 (*"do the same as in the Search window or the calendar window for the sections: retractable,
     * resizable"*): the configuration section's width, in dp, where the window keeps one (null: [TASK_TREE_CONFIGURATION_WIDTH]),
     * and each drag of the line told back.
     */
    configurationWidthDp: Float? = null,
    onConfigurationWidthChange: (Float) -> Unit = {},
    /** Which of the two sections — the tree, the configuration — are retracted to their arrow; each change told back. */
    sectionsHidden: List<Boolean>? = null,
    onSectionsHiddenChange: (List<Boolean>) -> Unit = {},
) {
    Perf.count("recompose.TaskSchedulerScreen")
    val state by vm.state.collectAsState()
    // PRD §5: absolute priority percentage per task, displayed at the right of each populated cell.
    val priorities = SchedulerDomain.absoluteTaskPriorities(state)
    val focusRequester = remember { FocusRequester() }

    // The window is two sections side by side: the task tree fills the whole left one, the configuration
    // (the default sub-tree's switch and button, then the task-tree name field) the whole right one — so the
    // configuration costs the tree none of its height, as the calendar's costs the week none of its own.
    // User rule 2026-10-20: as the Search and calendar windows' sections — each retracted to its arrow and expanded
    // again by it (or by its title), the line between them dragged, up to the edges. A way of looking at the window,
    // kept by `App` with the window's other sections. The tree stays COMPOSED while retracted or squeezed (laid out at
    // [TASK_TREE_MIN_WIDTH] at least and cut): its scroll, its selection and its edit session are its own.
    var treeCollapsed by remember { mutableStateOf(sectionsHidden?.getOrNull(0) ?: false) }
    var configurationCollapsed by remember { mutableStateOf(sectionsHidden?.getOrNull(1) ?: false) }
    LaunchedEffect(sectionsHidden) {
        sectionsHidden?.let {
            treeCollapsed = it.getOrNull(0) ?: false
            configurationCollapsed = it.getOrNull(1) ?: false
        }
    }
    LaunchedEffect(treeCollapsed, configurationCollapsed) { onSectionsHiddenChange(listOf(treeCollapsed, configurationCollapsed)) }
    var configurationWidth by remember { mutableStateOf(configurationWidthDp?.dp ?: TASK_TREE_CONFIGURATION_WIDTH) }
    // Given from outside (a menu button putting its window back): taken; a drag tells it back.
    LaunchedEffect(configurationWidthDp) { configurationWidthDp?.let { configurationWidth = it.dp } }
    var sectionsWidthPx by remember { mutableStateOf(0) }
    // The configuration's width as laid out — the whole room while the tree is retracted — which a drag starts from.
    var configurationShownPx by remember { mutableStateOf(0) }
    val sectionsDensity = LocalDensity.current
    Row(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .onSizeChanged { sectionsWidthPx = it.width },
    ) {
        if (treeCollapsed) {
            Column(Modifier.fillMaxHeight().padding(horizontal = 6.dp, vertical = 10.dp)) {
                SectionArrow(collapsed = true, onToggle = { treeCollapsed = false })
            }
        }
        Column(
            Modifier
                .then(if (treeCollapsed) Modifier.width(0.dp) else Modifier.weight(1f))
                .fillMaxHeight()
                .keepsWidthAbove(TASK_TREE_MIN_WIDTH)
                .padding(12.dp),
        ) {
            TreeWindowSectionHead("Task tree", onCollapse = { treeCollapsed = true })
            Box(Modifier.weight(1f).fillMaxWidth()) {
            run {
            Perf.measure("compose.TaskTreeView") {
            TaskTreeView(
                state = state,
                priorities = priorities,
                onIntent = { intent -> vm.dispatch(intent) },
                // PRD §7/§8: the tree only owns the keyboard while it is the focused surface AND the selector's
                // name field above it does not hold it — that field's menus close the moment it loses focus, so
                // the tree's refocus effect must not pull focus back out of it.
                keyboardActive = keyboardEnabled && state.focusedWindow == HistoryWindow.Tree,
                refocusWindow = HistoryWindow.Tree,
                modifier = Modifier.fillMaxSize(),
                onSetWeightWindow = onSetWeightWindow,
                onSetRelativeWindow = onSetRelativeWindow,
                onSetEditTask = onSetEditTask,
                onSetEditCategory = onSetEditCategory,
                onSetDeepCopyCell = onSetDeepCopyCell,
                focusRequester = focusRequester,
            )
            }
            }
            }
        }
        // Anomaly 2026-10-20 (*"the separation line is still not draggable"* — the tree was retracted, and the line beside
        // a retracted section was a plain divider): the line is dragged whatever is retracted, and a drag out of a
        // retracted section brings it back at the width the drag gives it. One call site in every case, so the gesture
        // that expands a section goes on resizing it without a second press.
        if (!(treeCollapsed && configurationCollapsed)) {
            SectionSeparator(
                vertical = true,
                onDrag = { delta ->
                    val room = (with(sectionsDensity) { sectionsWidthPx.toDp() } - SECTION_SEPARATOR_THICKNESS).coerceAtLeast(0.dp)
                    // Where the line stands now: at the far left with the tree retracted, the far right with the configuration.
                    val from =
                        if (configurationCollapsed) 0.dp
                        else if (treeCollapsed) with(sectionsDensity) { configurationShownPx.toDp() }
                        else configurationWidth
                    configurationWidth = (from - with(sectionsDensity) { delta.toDp() }).coerceIn(0.dp, room)
                    treeCollapsed = false
                    configurationCollapsed = false
                },
                onDragEnd = { onConfigurationWidthChange(configurationWidth.value) },
            )
        } else {
            VerticalDivider()
        }
        if (configurationCollapsed) {
            Column(Modifier.fillMaxHeight().padding(horizontal = 6.dp, vertical = 10.dp)) {
                SectionArrow(collapsed = true, onToggle = { configurationCollapsed = false })
            }
        } else
        Column(
            modifier = Modifier
                // The whole window while the tree is retracted; else the width the line was dragged to. Narrowed, it
                // is cut — laid out at its own width at least, never squeezed into wrapping.
                .then(if (treeCollapsed) Modifier.weight(1f) else Modifier.sectionWidth { configurationWidth })
                .fillMaxHeight()
                .onSizeChanged { configurationShownPx = it.width }
                // User 2026-11-26: the scrollbar on the shown width, the content cut under it — laid out wider than the
                // section, its bar was in the part cut off.
                .verticalScrollWithBar(rememberScrollState())
                .keepsWidthAbove(TASK_TREE_CONFIGURATION_WIDTH)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TreeWindowSectionHead("Configuration", onCollapse = { configurationCollapsed = true })
            // PRD §4: the top of the configuration section — the default sub-tree grafted under every new task,
            // its switch and its window (the lateral menu's button until 2026-09-25).
            org.example.project.ui.DefaultSubtreeControl(
                enabled = state.defaultSubtreeEnabled,
                onEnabledChange = { vm.dispatch(SchedulerIntent.SetDefaultSubtreeEnabled(it)) },
                windowOpen = defaultSubtreeWindowOpen,
                onToggleWindow = onToggleDefaultSubtree,
                modifier = Modifier.fillMaxWidth(),
            )

            // User rule 2026-10-03: a category rule holding a cell whose weight a priority weights table PINS — the
            // two say different things about one share, and the rule, re-established after every edit, wins. Keyed on
            // what it reads, never on the whole state the tick replaces (ADR 0009): it walks the rules' carriers.
            val pinnedRuleCells =
                remember(state.cells, state.lists, state.tasks, state.categories, state.priorityWeightPins) {
                    org.example.project.scheduler.domain.CategoryRules.pinnedRuleCells(state)
                }
            // User rule 2026-11-19: an incoherent formula of the instant stops both schedulers — said here too.
            org.example.project.ui.FormulaProblems(state)
            if (pinnedRuleCells.isNotEmpty()) {
                Text(
                    "⚠ Category rules move pinned weights",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                for (warning in pinnedRuleCells) {
                    Text(
                        "“${warning.categoryTitle}” holds “${warning.cellLabel}” (of “${warning.ancestorLabel}”), " +
                            "whose weight is pinned in its priority weights table.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

/** How wide the task tree window's configuration section is — the task-tree name field and its menus. */
private val TASK_TREE_CONFIGURATION_WIDTH = 320.dp

/** The narrowest the tree is laid out at: squeezed further by the line, it is cut, never wrapped. */
private val TASK_TREE_MIN_WIDTH = 240.dp

/**
 * A section's head in the task tree window, as the calendar's configuration has one: its arrow ([SectionArrow]) and its
 * title, a press on either retracting the section (user rule 2026-10-13: the title is the arrow, [togglesSection]).
 */
@Composable
private fun TreeWindowSectionHead(title: String, onCollapse: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SectionArrow(collapsed = false, onToggle = onCollapse)
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.togglesSection(onCollapse),
        )
    }
}


@Composable
internal fun CellListSection(
    state: SchedulerState,
    listId: CellListId,
    renderVia: CellId?,
    depth: Int,
    visibleOrder: List<CellId>,
    priorities: Map<TaskId, Double>,
    /**
     * Each task's own colour — its place in the one colour space the tree partitions
     * ([org.example.project.scheduler.domain.TaskColorSpace]). Keyed by task, not by cell, so every
     * occurrence of a mirrored task is painted the same.
     */
    taskColors: Map<TaskId, Color>,
    onTogglePriorityWeights: (CellListId) -> Unit,
    onOpenRelativePriority: (CellId) -> Unit,
    minTimeEditCellId: CellId?,
    onToggleMinTimeEdit: (CellId) -> Unit,
    onOpenTaskEdit: (TaskId) -> Unit,
    /** PRD §5: the ✎ on a row of the categories drop-down — opens that category's own window. */
    onOpenCategoryEdit: (org.example.project.scheduler.model.CategoryId) -> Unit,
    /** PRD §13 "copy task id (ctrl c)" — the cell menu's entry, which is §4's Ctrl+C by another gesture. */
    onCopyTaskIdCell: (CellId) -> Unit,
    onDeepCopyCell: (CellId) -> Unit,
    moveDragActive: Boolean,
    moveDropTarget: MoveDropTarget?,
    resolveRowAt: (Float) -> Pair<VisibleOccurrence, Boolean>?,
    /**
     * Each drawn row's band in window coordinates, keyed by the row's PATH (see
     * [SchedulerDomain.VisibleRow.path]) — never by its occurrence, which a mirrored sub-list repeats.
     */
    onRowBounds: (List<CellId>, Float, Float) -> Unit,
    onMoveDragStart: () -> Unit,
    onMoveDropHover: (CellId, Boolean, CellId?) -> Unit,
    onMoveDragEnd: () -> Unit,
    onIntent: (SchedulerIntent) -> Unit,
    /** PRD §4: one extra cell at the end of every row — the default sub-tree's switch. Null in the tree. */
    rowTrailing: (@Composable (CellId) -> Unit)? = null,
    /** PRD §7: a section inside every row before its arrow — the Search window's check box. Null in the tree. */
    rowLeading: (@Composable RowScope.(CellId) -> Unit)? = null,
    /** PRD §7/§8: "go to task tree" on the row's §13 menu, or null where the entry has no meaning. */
    onGoToTaskTree: ((TaskId) -> Unit)? = null,
    /** The state a row's id menu NAMES its rows from, when this drawing is a projection — see [org.example.project.ui.CellEditPopupRequest]. */
    namingSource: SchedulerState = state,
    /**
     * PRD §7 Search (user rule 2026-10-07): the cell menu's "add" and "add and remove the others" — the tasks of the
     * right-clicked cell, or of the whole block when it lands inside a multi-selection (as "copy task id" reads it),
     * into the Search window's added elements; `replacing` empties them first. Null in the tree: no such entries.
     */
    onAddTasks: ((taskIds: List<TaskId>, replacing: Boolean) -> Unit)? = null,
    /**
     * Draw only THIS cell of the list, as the tree's **pinned parent row** ([TaskTreeView]): a second drawing
     * of a row that is also drawn, scrolled off, in its place. Drawn by this same code so the two cannot look
     * different, but inert where two copies would fight: never in Edit Mode or in the min-time input (one field
     * per session), no contextual menus (the press that opens one scrolls the copy away), no children, and
     * its caller passes a no-op `onRowBounds` so the real row keeps its band.
     */
    pinnedCellId: CellId? = null,
    /** The path of the row this list is drawn under (empty for the drawing's first list). */
    rowPath: List<CellId> = emptyList(),
    /** The task whose row this drawing's first list hangs under, in another list (a Search row's sub-tree). */
    rowsOfTask: TaskId? = null,
) {
    if (listId !in state.lists) return
    val pinned = pinnedCellId != null
    // docs/general/directed graph.md: what stands under this row in the graph, at this place ([org.example.project.scheduler.domain.ElementGraph]).
    val cellIds = org.example.project.scheduler.domain.ElementGraph.drawnCells(state, listId, rowPath)

    // PRD §2 Priority Display: align this sublist's percentages at one horizontal position — the
    // widest cell text in the list, clamped to [MIN, MAX].
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val bodyStyle = MaterialTheme.typography.bodyMedium
    // MEASURED on the titles, not on every pass. Laying out a string is one of the most expensive things
    // this row does, and this section recomposes for every state change the app sees — a keystroke in
    // another list, an appended diagnostic row, a moved selection — so measuring here unconditionally
    // re-laid out every title of every open sub-list, at every one of them (2026-09-21: ~44 rows re-measured
    // per state change on the release account). The width is a function of the titles and the text style,
    // so it is cached on exactly those.
    val cellTitles: List<String> =
        cellIds.map { id -> state.cells[id]?.taskId?.let { state.tasks[it]?.title }.orEmpty() }
    val cellTextPx: Map<CellId, Int> =
        remember(cellIds, cellTitles, bodyStyle, textMeasurer) {
            cellIds.mapIndexed { index, id ->
                val title = cellTitles.getOrElse(index) { "" }
                id to if (title.isEmpty()) 0 else textMeasurer.measure(title, bodyStyle).size.width
            }.toMap()
        }
    val priorityColumnWidth: Dp =
        with(density) { (cellTextPx.values.maxOrNull() ?: 0).toDp() }
            .coerceIn(PRIORITY_COLUMN_MIN, PRIORITY_COLUMN_MAX)
    val priorityColumnPx = with(density) { priorityColumnWidth.toPx() }

    // THE ROW'S CALLBACKS READ THE STATE THROUGH THESE, never by capturing it (docs/invariants/display-hot-path.md).
    //
    // Compose can only skip a row whose arguments it can tell are unchanged, and a lambda that captures the
    // whole [SchedulerState] (or the visible order, or a [Cell]) is a NEW argument on every state change
    // there is — so every visible row re-composed for every keystroke, every engine tick and every appended
    // log row alike (2026-09-21: ~44 rows, ~20 ms a frame, on the release account). Held in a state holder
    // the composition keeps, the lambdas capture one stable reference and are remembered once, while still
    // reading the freshest value at the instant the user presses something.
    val currentState by rememberUpdatedState(state)
    val currentVisibleOrder by rememberUpdatedState(visibleOrder)
    // User rule 2026-11-25: the cells whose task a Search window's search section has added are outlined there.
    val addedKeys = org.example.project.ui.LocalAddedOutlined.current
    // Where the selected cells of OTHER sub-lists are drawn selected ([SchedulerDomain.selectionHighlightVias]):
    // empty — one pass over the selection — unless a Ctrl or Shift click reached across sub-lists.
    val otherListVias =
        remember(state.selection, state.expanded, state.cells, state.lists, state.tasks) {
            SchedulerDomain.selectionHighlightVias(state)
        }

    cellIds.forEach { cellId ->
        if (pinned && cellId != pinnedCellId) return@forEach
        val cell = state.cells[cellId] ?: return@forEach
        // Captured by the row's callbacks in place of [cell]: a `Cell` carries its weight column, so a
        // lambda holding one is a new argument whenever any of them moves; the id is what they all mean.
        val cellTaskId = cell.taskId
        val path = rowPath + cellId
        // Held so the row gets the same callback on every pass (see `currentState` above).
        val reportRowBounds: (VisibleOccurrence, Float, Float) -> Unit =
            remember(path, onRowBounds) { { _, top, bottom -> onRowBounds(path, top, bottom) } }
        val title = cellTaskId?.let { state.tasks[it]?.title }.orEmpty()
        val selectable = SchedulerDomain.isSelectableCell(state, cellId)
        // PRD §2: the one inert row the tree is drawn under. It is drawn COMPACT — no title, no percentage,
        // no minimum time, no categories — because it names nothing the user wrote: it stands for the tree
        // itself. What is left is a small strip carrying the expand arrow (collapsing it collapses the
        // tree) and the right-click target its menu hangs off.
        val isRootRow = SchedulerDomain.isRootTask(cell.taskId)
        val showHighlight =
            SchedulerDomain.shouldShowSelectionHighlight(state.selection, cellId, renderVia, otherListVias)
        // The root row holds the selection when it was clicked (user rule 2026-10-19) — the main one, never in a range.
        val isMainSelection = (selectable || isRootRow) && showHighlight && state.selection.main == cellId
        val isInSelectionRange = selectable && showHighlight
        val isEditing =
            !pinned && state.editSession?.let { it.cellId == cellId && it.renderVia == renderVia } ?: false
        val editDraft = if (isEditing) state.editSession!!.draftText else title
        val hasChildren = SchedulerDomain.hasExpandableSubTree(state, cellId)
        val expanded = cellId in state.expanded

        val priorityLabel =
            cell.taskId?.let { priorities[it] }?.let(::formatPriorityPercent)

        val isInActiveSelection = SchedulerDomain.isInActiveSelection(state.selection, cellId)
        val canMoveFromCell =
            isInActiveSelection &&
                SchedulerDomain.canDragMoveSelection(state, state.selection)
        // Blur the cells being dragged. Scope it to this occurrence via the render-via–aware
        // highlight so mirrored copies of the same cell stay sharp (PRD §3: blur isn't mirrored).
        val isBeingMoved =
            moveDragActive && isInSelectionRange &&
                SchedulerDomain.canDragMoveSelection(state, state.selection)

        // PRD §13: the row's contextual menu, HELD rather than rebuilt. A fresh holder of callbacks is a
        // new argument to the row on every pass, and one of those is enough to stop Compose skipping a row
        // that has not changed — which is why every visible row used to re-compose for every state change.
        // Rebuilt only when what the menu OFFERS changes; its callbacks read the live state through
        // [currentState], so a held one is never stale.
        val menuTaskId = cellTaskId?.takeIf { selectable || isRootRow }
        val menuStartable = menuTaskId != null && SchedulerDomain.isLeafTask(state, menuTaskId)
        // The ancestors as drawn: this drawing's rows above, and above its first list (a Search sub-tree's) the live
        // tree's. Read on the click, off the live state.
        val copyPath: () -> Unit = remember(path) {
            {
                // A first row of a Search sub-tree is drawn under none of its own: its ancestors are the live tree's.
                // User rule 2026-11-25: the path includes the row clicked.
                val drawn = path.dropLast(1)
                val ancestors = drawn.ifEmpty { SchedulerDomain.ancestorsOfCell(currentState, cellId).orEmpty() }
                org.example.project.scheduler.platform.writeSystemClipboardText(
                    org.example.project.scheduler.domain.SearchDomain.cellPathLabel(currentState, ancestors + cellId),
                )
            }
        }
        val cellMenu: TaskCellMenuActions? =
            if (pinned) {
                null
            } else if (menuTaskId == null) {
                // User rule 2026-11-25: an empty row's menu is every row's, what it cannot do greyed.
                remember(copyPath) {
                    TaskCellMenuActions(
                        onStartNow = null, onEdit = null, onCopyId = null, onCopyPath = copyPath, onDeepCopy = null,
                        onCollapse = null,
                        // User 2026-11-27: its deep copy is itself — an empty line, standing for no element.
                        self = { org.example.project.ui.SubRowSpec(cellId.value, "") },
                    )
                }
            } else {
                remember(
                    menuTaskId, cellId, path, isRootRow, hasChildren, menuStartable,
                    onCopyTaskIdCell, onDeepCopyCell, onOpenTaskEdit, onIntent, onAddTasks,
                ) {
                    val taskId = menuTaskId
                    val addTargets = {
                        SchedulerDomain.contextMenuCopyTargets(currentState, currentState.selection, cellId)
                            .mapNotNull { currentState.cells[it]?.taskId }
                    }
                    TaskCellMenuActions(
                        onAdd = onAddTasks?.takeUnless { isRootRow }?.let { add -> { add(addTargets(), false) } },
                        onAddReplacing = onAddTasks?.takeUnless { isRootRow }?.let { add -> { add(addTargets(), true) } },
                        // PRD §13 "start this task now": the plan puts this task at the now-line. It names
                        // ONE task however many cells are selected — unlike "copy id", "start *this*
                        // task" has no meaning for a block — and only a schedulable leaf can be asked for.
                        onStartNow =
                            if (menuStartable) {
                                { onIntent(SchedulerIntent.ForceTaskStart(taskId)) }
                            } else {
                                null
                            },
                        onEdit = if (isRootRow) null else ({ onOpenTaskEdit(taskId) }),
                        onCopyId = { onCopyTaskIdCell(cellId) },
                        // The ancestors as drawn: this drawing's rows above, and above its first list (a Search
                        // sub-tree's) the live tree's.
                        onCopyPath = if (isRootRow) null else ({ copyPath() }),
                        onDeepCopy = { onDeepCopyCell(cellId) },
                        onCollapse =
                            if (hasChildren) {
                                { level -> onIntent(SchedulerIntent.CollapseSubtrees(cellId, level)) }
                            } else {
                                null
                            },
                        // User 2026-11-28: the tree's own edits, named. Not the root row's: it is no task to rename or delete.
                        onRename = if (isRootRow) null else ({ onIntent(SchedulerIntent.BeginEdit(cellId, mode = CellEditMode.Rename)) }),
                        onAddSubTask = { onIntent(SchedulerIntent.AddSubTask(cellId)) },
                        oneAtATime = if (isRootRow) null else ({
                            val targets = SchedulerDomain.contextMenuCopyTargets(currentState, currentState.selection, cellId)
                            org.example.project.scheduler.domain.ElementCategories.oneAtATime(currentState, targets)?.let { put -> { onIntent(put) } }
                        }),
                        dagRound = if (!isRootRow) null else ({
                            if (org.example.project.scheduler.domain.TaskDag.canGoOn(currentState)) ({ onIntent(SchedulerIntent.AnotherDagRound) }) else null
                        }),
                        // Delete's own intent where the row is one of the selected ones, else this row alone: its right-click selected nothing.
                        onDelete = if (isRootRow) null else ({
                            val inSelection = SchedulerDomain.isInActiveSelection(currentState.selection, cellId)
                            onIntent(if (inSelection) SchedulerIntent.EmptySelectedCells else SchedulerIntent.EmptyCells(setOf(cellId), renderVia))
                        }),
                    )
                }
            }

        // docs/general/window_row.md § user edit errors: this row red while it is P of a refused change ([org.example.project.ui.EditRefusals]).
        val refusalProblem = if (pinned) null else org.example.project.ui.LocalRefusalSurface.current?.let { org.example.project.ui.LocalEditRefusals.current?.problemOf(cellId.value, it) }
        val clickCell = { clicked: CellId, ctrl: Boolean, shift: Boolean, forceClearMulti: Boolean ->
            if (selectable || isRootRow) onIntent(
                SchedulerIntent.ClickCell(
                    cellId = clicked, ctrl = ctrl, shift = shift, visibleOrder = currentVisibleOrder, renderVia = renderVia, forceClearMulti = forceClearMulti,
                ),
            )
        }
        org.example.project.ui.TaskTreeRow(
            depth, cellTaskId?.let(org.example.project.scheduler.domain.SearchDomain::taskKey) ?: cellId.value,
            selected = isMainSelection || isInSelectionRange || isEditing,
            alone = { if (SchedulerDomain.activeSelectionCells(currentState.selection).size > 1) clickCell(cellId, false, false, true) },
        ) {
        org.example.project.ui.ProblemFrame(refusalProblem) {
        TaskRow(
            depth = depth,
            cellId = cellId,
            renderVia = renderVia,
            displayTitle = if (isEditing) editDraft else title,
            isMainSelection = isMainSelection,
            isInSelectionRange = isInSelectionRange,
            selectable = selectable,
            selectsOnClick = isRootRow,
            compact = isRootRow,
            isEditing = isEditing,
            hasChildren = hasChildren,
            expanded = expanded,
            moveDropBefore =
                moveDropTarget?.cellId == cellId &&
                    moveDropTarget.renderVia == renderVia &&
                    moveDropTarget.insertBefore,
            moveDropAfter =
                moveDropTarget?.cellId == cellId &&
                    moveDropTarget.renderVia == renderVia &&
                    !moveDropTarget.insertBefore,
            canMoveFromCell = canMoveFromCell,
            isBeingMoved = isBeingMoved,
            priorityLabel = priorityLabel,
            priorityColumnWidth = priorityColumnWidth,
            taskColor = cell.taskId?.let { taskColors[it] },
            searchRanges = emptyList(),
            textOverflow = (cellTextPx[cellId] ?: 0) > priorityColumnPx,
            minMinutes = cell.taskId?.let { state.tasks[it]?.minimumMinutes } ?: 0,
            minTimeEditing = !pinned && minTimeEditCellId == cellId,
            // PRD §13: the contextual menu appears for any populated cell (leaf or parent) and on the
            // PRD §2 root row; null only for an empty placeholder, which holds no task to act on.
            //
            // The root row is the one cell that is NOT selectable and still has a menu. That is the whole
            // reason it is drawn: it is a small right-click target for the actions that are about the tree
            // as a whole ("collapse sub-trees" first among them). What it does not get is "edit task" —
            // see [TaskCellMenuActions.onEdit].
            cellMenu = cellMenu,
            addedOutlined = cellTaskId != null && addedKeys.isNotEmpty() &&
                org.example.project.scheduler.domain.SearchDomain.taskKey(cellTaskId) in addedKeys,
            onTogglePriorityWeights = { onTogglePriorityWeights(listId) },
            onOpenRelativePriority = { onOpenRelativePriority(cellId) },
            onSetMinTime = { minutes ->
                cellTaskId?.let { onIntent(SchedulerIntent.SetTaskMinimumTime(it, minutes)) }
            },
            onActivateMinTime = {
                // Select this cell so the input persists (PRD §10: it reverts when another cell is
                // selected) and typing is routed to the field instead of entering Edit Mode.
                clickCell(cellId, false, false, true)
                onToggleMinTimeEdit(cellId)
            },
            onClick = clickCell,
            onDragSelect = { anchor, hover ->
                onIntent(
                    SchedulerIntent.DragSelectCells(
                        anchorCellId = anchor,
                        hoverCellId = hover,
                        visibleOrder = currentVisibleOrder,
                        renderVia = renderVia,
                    ),
                )
            },
            moveDragActive = moveDragActive,
            resolveRowAt = resolveRowAt,
            onRowBounds = reportRowBounds,
            onMoveDragStart = onMoveDragStart,
            onMoveDropHover = { target, insertBefore, via ->
                onMoveDropHover(target, insertBefore, via)
            },
            onMoveDragEnd = onMoveDragEnd,
            onDoubleClick = {
                if (selectable && !isEditing) {
                    onIntent(SchedulerIntent.BeginEdit(cellId))
                }
            },
            onTextChange = { newText ->
                onIntent(SchedulerIntent.UpdateEditText(newText))
            },
            onExitEdit = { navigation ->
                onIntent(SchedulerIntent.ExitEdit(navigation))
            },
            onToggleExpand = {
                if (hasChildren) onIntent(SchedulerIntent.ToggleExpand(cellId))
            },
            // User rule 2026-11-02: the cell's menus are a rectangle over the windows, not a block under the row.
            editMenus = null,
            editPopup =
                if (isEditing) {
                    { refocusField, anchor, region ->
                        org.example.project.ui.PublishCellEditPopup(
                            org.example.project.ui.CellEditPopupRequest(
                                state = currentState,
                                namingSource = namingSource,
                                cellId = cellId,
                                onIntent = onIntent,
                                refocusField = refocusField,
                                anchor = anchor,
                                region = region,
                            ),
                        )
                    }
                } else {
                    null
                },
            // PRD §5: the categories column. Built here, where the state and the dispatcher are, and
            // handed to the row as a slot — the row itself stays a drawing of a cell and holds no opinion
            // about what a category is.
            categoryCell =
                cellTaskId?.let { taskId ->
                    {
                        TaskCategoryCell(
                            state = currentState,
                            taskId = taskId,
                            onIntent = onIntent,
                            onOpenCategoryEdit = onOpenCategoryEdit,
                        )
                    }
                },
            rowTrailing = rowTrailing,
            // The root strip is the arrow alone.
            rowLeading = rowLeading?.takeIf { !isRootRow }?.let { leading -> { leading(cellId) } },
        )
        }
        }

        // A cycle (allowed since 2026-12-20): a row met again on its own path is not drawn under a second time —
        // [SchedulerDomain.visibleRows]' rule, so the drawing and the walk agree.
        if (expanded && hasChildren && !pinned && cellId !in rowPath) {
            val childListId = state.tasks[cell.taskId]!!.childListId!!
            CellListSection(
                state = state,
                listId = childListId,
                // The PRD §2 root cell is not a render-via ([SchedulerDomain.renderViaOf]): its children are
                // the tree's top-level rows and keep the null via that means "the root viewport", so the
                // same selection highlights here, in a Search sub-tree and in the template window.
                renderVia = SchedulerDomain.renderViaOf(state, cellId),
                depth = depth + 1,
                visibleOrder = visibleOrder,
                priorities = priorities,
                taskColors = taskColors,
                onTogglePriorityWeights = onTogglePriorityWeights,
                onOpenRelativePriority = onOpenRelativePriority,
                minTimeEditCellId = minTimeEditCellId,
                onToggleMinTimeEdit = onToggleMinTimeEdit,
                onOpenTaskEdit = onOpenTaskEdit,
                onOpenCategoryEdit = onOpenCategoryEdit,
                onCopyTaskIdCell = onCopyTaskIdCell,
                onDeepCopyCell = onDeepCopyCell,
                moveDragActive = moveDragActive,
                moveDropTarget = moveDropTarget,
                resolveRowAt = resolveRowAt,
                onRowBounds = onRowBounds,
                onMoveDragStart = onMoveDragStart,
                onMoveDropHover = onMoveDropHover,
                onMoveDragEnd = onMoveDragEnd,
                onIntent = onIntent,
                rowTrailing = rowTrailing,
                rowLeading = rowLeading,
                onGoToTaskTree = onGoToTaskTree,
                namingSource = namingSource,
                onAddTasks = onAddTasks,
                rowPath = path,
            )
        }
    }
    // What stands under this row's task and is no task (an md element, a timer…), after its tasks.
    val holder = rowPath.lastOrNull()?.let { state.cells[it]?.taskId } ?: rowsOfTask
    if (!pinned && holder != null) org.example.project.ui.GraphElementRows(namingSource, holder, depth)
}

/**
 * PRD §4: the **Mode** selector's two options for [cellId]'s edit session, or none where the selector is not
 * offered — a cell being *created* (it had no task before this edit began, so there is no title to Rename).
 *
 * **Every pick ends in [onModePicked]**, the one that already holds the mode included: after a pick the user
 * can type straight away, so the caret has to go back into the field the drop-down took it from. It is a
 * separate call and not a consequence of the intent because re-picking the current mode changes nothing in
 * the state — there would be nothing for the field to react to.
 */
internal fun cellEditModeOptions(
    state: SchedulerState,
    cellId: CellId,
    onIntent: (SchedulerIntent) -> Unit,
    onModePicked: () -> Unit,
): List<EditModeOption> {
    val session = state.editSession ?: return emptyList()
    val isBeingCreated = session.treeBefore.cells[cellId]?.taskId == null
    if (isBeingCreated) return emptyList()
    fun option(label: String, mode: CellEditMode) =
        EditModeOption(
            label = label,
            selected = session.mode == mode,
            onSelect = {
                onIntent(SchedulerIntent.SetEditMode(mode))
                onModePicked()
            },
        )
    return listOf(option("Change Task", CellEditMode.ChangeTask), option("Rename", CellEditMode.Rename))
}

/**
 * PRD §5: the identity menus of an **optional row** of a priority-weight table — the same
 * [EditModeMenuBlock] every naming field in the app renders through, so a row of this table reads and
 * behaves like a cell of the tree in Edit Mode.
 *
 * Two configured differences, and both follow from what a weight-table row IS:
 *
 * - **no Mode selector**, because neither of its questions exists here — a row names an existing task and
 *   nothing else, so naming it *is* pointing at it (the same reason the category field has none); and
 * - the identity rows are [SchedulerDomain.eligibleWeightTableTaskIds], not the tree cell's
 *   [SchedulerDomain.eligibleAssignTaskIds]: the row must name a task with an occurrence **under this
 *   list's parent task**, which is exactly what the intent behind the pick enforces. Asked the cell's
 *   question instead, the menu offered tasks the intent then silently refused.
 *
 * There is deliberately **no "New task" row**: a weight-table row states the share of an existing task, so
 * a name the account has not got names nothing to measure.
 */
@Composable
private fun OptionalTaskEditMenus(
    state: SchedulerState,
    /** [SchedulerDomain.eligibleWeightTableTaskIds] for the row and its draft — measured once by the row. */
    eligibleTaskIds: List<TaskId>,
    draftText: String,
    onDraftChange: (String) -> Unit,
    onPickTask: (TaskId) -> Unit,
) {
    val taskRows = eligibleTaskIds.map { taskId ->
        EditMenuItem(
            label = state.tasks[taskId]?.title.orEmpty(),
            taskId = taskId,
            onClick = { onPickTask(taskId) },
        )
    }
    val suggestionRows = SchedulerDomain.titleSuggestions(state, draftText).map { suggestion ->
        EditMenuItem(suggestion) { onDraftChange(suggestion) }
    }
    if (taskRows.isEmpty() && suggestionRows.isEmpty()) return
    Column(
        modifier = Modifier.fillMaxWidth().padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        EditModeMenuBlock(
            modeOptions = emptyList(),
            identityLabel = "Tasks",
            identityRows = taskRows,
            suggestions = suggestionRows,
        )
    }
}

/** Steps [value] by [delta], clamps to [0, maxValue], and rounds off binary-float noise. */
private fun stepWeight(value: Double, delta: Double, maxValue: Double): Double {
    val next = (value + delta).coerceIn(0.0, maxValue)
    return (next * 10000).roundToInt() / 10000.0
}

/**
 * PRD §5 priority weight: one weight-table cell — a number input (digits and a decimal comma) with
 * the increment/decrement buttons stacked vertically to its right. Each step adds/removes [step]
 * (1 for cells, 0.1 for the header row); the value is clamped to `[0, maxValue]`.
 */
@Composable
private fun WeightInputCell(
    value: Double,
    onSet: (Double) -> Unit,
    pinned: Boolean = false,
    /**
     * The pin switch beside the field, or **null** where there is nothing to pin. A pin holds an input's
     * value while an optional-row edit scales the path to that task; the **default row** takes part in no
     * such solve — it states what a future row starts at, and is in no priority sum — so it gets the field
     * and no pin. The pin's space is kept, so every column still reads as one column down the table.
     */
    onTogglePinned: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    maxValue: Double = Double.POSITIVE_INFINITY,
    step: Double = 1.0,
) {
    var text by remember(value) { mutableStateOf(formatWeight(value)) }
    Row(
        modifier = modifier.width(WEIGHT_COLUMN_WIDTH).padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = text,
            onValueChange = { raw ->
                val cleaned = raw.filter { it.isDigit() || it == ',' || it == '.' }
                text = cleaned
                cleaned.replace(',', '.').toDoubleOrNull()?.let { onSet(it.coerceIn(0.0, maxValue)) }
            },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall.copy(
                color = onTaskCell(MaterialTheme.colorScheme.onSurface),
                textAlign = TextAlign.End,
            ),
            cursorBrush = SolidColor(onTaskCell(SheetColors.activeBorder)),
            modifier = Modifier
                .weight(1f)
                .border(1.dp, SheetColors.grid)
                .padding(horizontal = 4.dp, vertical = 3.dp)
                .leavesEditOnEnter(),
        )
        Column {
            WeightStepButton(label = "▲", onClick = { onSet(stepWeight(value, step, maxValue)) })
            WeightStepButton(label = "▼", onClick = { onSet(stepWeight(value, -step, maxValue)) })
        }
        if (onTogglePinned != null) {
            WeightPinButton(pinned = pinned, onClick = onTogglePinned)
        } else {
            Spacer(Modifier.size(width = 30.dp, height = 22.dp))
        }
    }
}

@Composable
private fun WeightPinButton(pinned: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(width = 30.dp, height = 22.dp)
            .border(1.dp, if (pinned) SheetColors.activeBorder else SheetColors.grid)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (pinned) "pinned" else "pin",
            style = MaterialTheme.typography.labelSmall,
            color = onTaskCell(if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant),
        )
    }
}

@Composable
private fun WeightStepButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(width = 16.dp, height = 11.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = onTaskCell(MaterialTheme.colorScheme.primary),
        )
    }
}

/**
 * PRD §10 Minimum time: a task's minimum time (in minutes) shown to the right of the priority-weight
 * display — and to the right of the weight table when it is open, so it shifts as columns change. An
 * integer input field with the increment/decrement buttons stacked to its right, mirroring the weight
 * fields; the value is clamped to ≥ 0.
 */
@Composable
private fun MinTimeInputCell(
    minutes: Int,
    onSet: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    // Initialised once when the field opens, with the caret at the right of the written time (PRD §10).
    // Not keyed on `minutes`, so live edits and the ▲/▼ buttons don't reset the caret every keystroke;
    // external changes (the buttons) are synced back in via the SideEffect below.
    var value by remember {
        mutableStateOf(TextFieldValue(minutes.toString(), TextRange(minutes.toString().length)))
    }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    SideEffect {
        val current = minutes.toString()
        if (value.text != current) {
            value = TextFieldValue(current, TextRange(current.length))
        }
    }
    Row(
        modifier = modifier.width(MIN_TIME_COLUMN_WIDTH).padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = value,
            onValueChange = { raw ->
                val cleaned = raw.text.filter { it.isDigit() }
                // Keep the caret the user placed when nothing was stripped; only when a non-digit is
                // filtered out do we fall back to a safe caret at the end of the cleaned text.
                value = if (cleaned == raw.text) raw else TextFieldValue(cleaned, TextRange(cleaned.length))
                onSet(cleaned.toIntOrNull()?.coerceAtLeast(0) ?: 0)
            },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall.copy(
                color = onTaskCell(MaterialTheme.colorScheme.onSurface),
                textAlign = TextAlign.End,
            ),
            cursorBrush = SolidColor(onTaskCell(SheetColors.activeBorder)),
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester)
                .border(1.dp, SheetColors.grid)
                .padding(horizontal = 4.dp, vertical = 3.dp)
                .leavesEditOnEnter(),
        )
        Text(
            text = "m",
            style = MaterialTheme.typography.labelSmall,
            color = onTaskCell(MaterialTheme.colorScheme.onSurfaceVariant),
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        Column {
            WeightStepButton(label = "▲", onClick = { onSet(minutes + 1) })
            WeightStepButton(label = "▼", onClick = { onSet((minutes - 1).coerceAtLeast(0)) })
        }
    }
}

/**
 * PRD §10 Minimum time (resting state): a plain "{n}m" label occupying the same column as
 * [MinTimeInputCell]. Clicking it expands the field into the editable input (mirroring how clicking
 * the absolute-priority percentage reveals the weight table).
 */
@Composable
private fun MinTimeDisplayCell(
    minutes: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .width(if (org.example.project.ui.LocalTightRowColumns.current) org.example.project.ui.TIGHT_MIN_TIME_WIDTH else MIN_TIME_COLUMN_WIDTH)
            .padding(horizontal = 2.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 4.dp, vertical = 3.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Text(
            text = "${minutes}m",
            style = MaterialTheme.typography.bodySmall,
            color = onTaskCell(MaterialTheme.colorScheme.onSurfaceVariant),
        )
    }
}

/**
 * Vertical blue line marking where a dragged column will be dropped (PRD §5). It fills the height
 * of whichever row it sits in (with a minimum) so the per-row segments stack into one continuous
 * line running all the way down the column.
 */
@Composable
private fun ColumnDropLine() {
    Box(
        modifier = Modifier
            .padding(horizontal = 1.dp)
            .fillMaxHeight()
            .heightIn(min = 22.dp)
            .width(2.dp)
            .background(SheetColors.activeBorder),
    )
}

/**
 * PRD §5: grab handle sitting above a weight-table column. It is a thick, raised bar with a grip
 * pattern so the user can tell it can be grabbed (drag to reorder) and right-clicked (column menu).
 */
@Composable
private fun ColumnDragHandle(active: Boolean) {
    val accent = if (active) SheetColors.activeBorder else SheetColors.guideLine
    Box(
        modifier = Modifier
            .width(WEIGHT_COLUMN_WIDTH)
            .padding(horizontal = 2.dp)
            .height(20.dp)
            .background(
                if (active) SheetColors.moveDragFill else SheetColors.nonSelectableFill,
                RoundedCornerShape(4.dp),
            )
            .border(1.dp, accent, RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center,
    ) {
        // Grip pattern (three short bars) — the conventional "draggable" affordance.
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            repeat(3) {
                Box(
                    modifier = Modifier
                        .width(22.dp)
                        .height(2.dp)
                        .background(accent, RoundedCornerShape(1.dp)),
                )
            }
        }
    }
}

/**
 * PRD §5 priority weight table header: a row of grab handles sits right above the header row of
 * editable column weights (each weight clamped 0..1, step 0.1). Grabbing a handle and dragging
 * reorders that column — it gets a grey background and a vertical blue line shows the drop
 * position, with the move committed on release. Right-clicking a handle reveals "Add column to the
 * right", "Reset to default" and (unless it is the only column) "Delete column".
 */
@Composable
private fun WeightTableHeader(
    depth: Int,
    leadingWidth: Dp,
    weightColumns: List<Double>,
    draggedColumn: Int?,
    dropIndex: Int?,
    onDraggedColumnChange: (Int?) -> Unit,
    onDropIndexChange: (Int?) -> Unit,
    onSetColumnWeight: (Int, Double) -> Unit,
    pinnedColumns: Set<Int>,
    onTogglePinnedColumn: (Int) -> Unit,
    onAddColumn: (Int) -> Unit,
    onResetColumn: (Int) -> Unit,
    onDeleteColumn: (Int) -> Unit,
    onMoveColumn: (Int, Int) -> Unit,
) {
    val columnBounds = remember { mutableStateMapOf<Int, ClosedFloatingPointRange<Float>>() }

    fun resolveDrop(windowX: Float): Int {
        for (c in weightColumns.indices) {
            val bounds = columnBounds[c] ?: continue
            val mid = (bounds.start + bounds.endInclusive) / 2f
            if (windowX < mid) return c
        }
        return weightColumns.size
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (depth * INDENT_STEP_DP).dp + 4.dp, top = 2.dp, bottom = 2.dp),
    ) {
        // PRD §5: handle row — grab a handle to drag-reorder its column, right-click for the menu.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(leadingWidth))
            weightColumns.forEachIndexed { column, _ ->
                if (draggedColumn != null && dropIndex == column) ColumnDropLine()
                var menuOpen by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .background(
                            if (draggedColumn == column) SheetColors.moveDragFill else Color.Transparent,
                        )
                        .pointerInput(column, weightColumns.size) {
                            val slop = viewConfiguration.touchSlop
                            awaitPointerEventScope {
                                while (true) {
                                    // Wait for a button press. Inspecting the Press event's
                                    // `buttons` directly is the commonMain-safe way to tell a
                                    // right-click from a left-click (awaitFirstDown can't).
                                    var press = awaitPointerEvent()
                                    while (press.type != PointerEventType.Press) {
                                        press = awaitPointerEvent()
                                    }
                                    if (press.buttons.isSecondaryPressed) {
                                        // PRD §5: right-click opens the column menu. Consume so the
                                        // freshly opened popup isn't dismissed by the same click.
                                        press.changes.forEach { it.consume() }
                                        menuOpen = true
                                        continue
                                    }
                                    // Left press → drag-reorder this column. Track the live drop
                                    // target locally (the hoisted state, captured at launch, would
                                    // be stale inside this long-running gesture) and mirror it out
                                    // through the callbacks so the whole column re-renders.
                                    val down = press.changes.first()
                                    down.consume()
                                    // A finger: a long-press is the right-click (`docs/PLATFORMS.md`), a tap
                                    // does nothing, and only a drag goes on to reorder.
                                    when (awaitTouchLongPress(down)) {
                                        TouchPressOutcome.Held -> {
                                            menuOpen = true
                                            consumeUntilUp()
                                            continue
                                        }
                                        TouchPressOutcome.Released -> continue
                                        TouchPressOutcome.Moved, TouchPressOutcome.NotTouch -> Unit
                                    }
                                    var started = false
                                    var traveled = 0f
                                    var localDrop: Int? = null
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        if (!event.changes.any { it.pressed }) {
                                            if (started) localDrop?.let { onMoveColumn(column, it) }
                                            onDraggedColumnChange(null)
                                            onDropIndexChange(null)
                                            break
                                        }
                                        val change =
                                            event.changes.firstOrNull { it.id == down.id }
                                                ?: event.changes.first()
                                        traveled += change.positionChange().getDistance()
                                        if (!started && traveled > slop) {
                                            started = true
                                            onDraggedColumnChange(column)
                                        }
                                        if (started) {
                                            change.consume()
                                            val windowX =
                                                (columnBounds[column]?.start ?: 0f) + change.position.x
                                            localDrop = resolveDrop(windowX)
                                            onDropIndexChange(localDrop)
                                        }
                                    }
                                }
                            }
                        },
                ) {
                    ColumnDragHandle(active = draggedColumn == column)
                    // User rule 2026-11-12: the menu is a Search window of its entries.
                    org.example.project.ui.ActionMenu("priority weight column menu",
                        open = menuOpen,
                        onDismiss = { menuOpen = false },
                        actions = listOfNotNull(
                            org.example.project.ui.MenuAction("Add column to the right") { onAddColumn(column + 1) },
                            org.example.project.ui.MenuAction("Reset to default") { onResetColumn(column) },
                            org.example.project.ui.MenuAction("Delete column") { onDeleteColumn(column) }.takeIf { weightColumns.size > 1 },
                        ),
                    )
                }
            }
            if (draggedColumn != null && dropIndex == weightColumns.size) ColumnDropLine()
        }
        // PRD §5: header row of editable column weights, aligned above the cell rows.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(leadingWidth))
            weightColumns.forEachIndexed { column, weight ->
                if (draggedColumn != null && dropIndex == column) ColumnDropLine()
                Box(
                    modifier = Modifier
                        .onGloballyPositioned { coords ->
                            val x = coords.positionInWindow().x
                            columnBounds[column] = x..(x + coords.size.width)
                        }
                        .background(
                            if (draggedColumn == column) SheetColors.moveDragFill else Color.Transparent,
                        ),
                ) {
                    // PRD §5: a column header weight can only span 0..1 and steps by 0.1.
                    WeightInputCell(
                        value = weight,
                        onSet = { onSetColumnWeight(column, it) },
                        pinned = column in pinnedColumns,
                        onTogglePinned = { onTogglePinnedColumn(column) },
                        maxValue = 1.0,
                        step = 0.1,
                    )
                }
            }
            if (draggedColumn != null && dropIndex == weightColumns.size) ColumnDropLine()
        }
    }
}

/** Width of the task-title column inside the priority-weight window. */
private val WEIGHT_WINDOW_TITLE_WIDTH = 160.dp

/**
 * The offset every weight column of the priority-weight window starts at: exactly what a [TaskRow] draws
 * before its first weight field — the expansion arrow's column, the title column, and the percentage
 * column. The header row above the table and the **default row** below it are not task cells, so they
 * cannot get that offset by drawing one; reading it from here is what keeps all three lined up. (The rows'
 * own 4.dp start padding is not in it — the header and the default row each carry their own.)
 */
private val WEIGHT_WINDOW_LEADING_WIDTH = 20.dp + WEIGHT_WINDOW_TITLE_WIDTH + PERCENT_COLUMN_WIDTH

/**
 * PRD §5 the weight table's **default row**: the row below the add row, stating what a task ARRIVING in
 * this table is given — whether it arrives by being named in the tree or by being added here as an
 * optional row.
 *
 * It is the one row of the table that names no task, so it is deliberately **not** a [TaskRow]: there is no
 * title to draw, no task colour to wear, no Edit Mode to open and no identity menu to offer, and a row
 * drawn as a task cell with all of that taken out would be the inert row ADR 0013 already caught once. It
 * is the header row's counterpart at the other end of the table — a label and one weight field per column,
 * on the same [WEIGHT_WINDOW_LEADING_WIDTH] the rows above it use, so a column reads straight down. It
 * follows a column drag the same way too, so the row the user is moving is grey here as well.
 *
 * No pin beside the fields: a pin holds a share while a solve moves the others, and this row is in no sum
 * and no solve.
 */
@Composable
private fun WeightTableDefaultRow(
    weights: List<Double>,
    draggedColumn: Int?,
    dropIndex: Int?,
    onSet: (Int, Double) -> Unit,
) {
    Row(
        modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.width(WEIGHT_WINDOW_LEADING_WIDTH),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = "default",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        weights.forEachIndexed { column, weight ->
            if (draggedColumn != null && dropIndex == column) ColumnDropLine()
            Box(
                modifier = Modifier.background(
                    if (draggedColumn == column) SheetColors.moveDragFill else Color.Transparent,
                ),
            ) {
                WeightInputCell(value = weight, onSet = { onSet(column, it) })
            }
        }
        if (draggedColumn != null && dropIndex == weights.size) ColumnDropLine()
    }
}

/**
 * PRD §5: a row in the priority-weight window. Existing cells are real members of the sub-list; optional
 * rows are tasks that live in the parent task's subtree but are not currently in this sub-list yet.
 */
internal data class PriorityWeightTableRow(
    val cellId: CellId? = null,
    val taskId: TaskId? = null,
    val title: String = "",
    val isOptional: Boolean = false,
    /**
     * The table's trailing **add** row. It is this table's own placeholder, not a cell of the tree — see
     * [priorityWeightTableRows] — so it is the one row with neither a cell nor a task.
     */
    val isAddRow: Boolean = false,
)

/**
 * The identity every row of the table is drawn under. A member row is a real cell of the sub-list and uses
 * its own id, so an edit there is an edit to the tree with no translation; an **optional** row and the
 * **add** row are readings of the table and get a synthetic id of their own.
 *
 * They must not borrow a cell of the tree, which is what the add row used to do: the id keys [TaskRow]'s
 * per-row state and is compared against the tree's live edit session, so a borrowed one made the table's
 * placeholder answer for a cell the user might be renaming somewhere else.
 */
internal fun priorityWeightRowId(listId: CellListId, row: PriorityWeightTableRow): CellId =
    row.cellId ?: CellId("priority-weight/${listId.value}/${row.taskId?.value ?: "add"}")

internal fun priorityWeightTableRows(
    state: SchedulerState,
    listId: CellListId,
    optionalTaskIds: Set<TaskId> = emptySet(),
): List<PriorityWeightTableRow> {
    val list = state.lists[listId] ?: return emptyList()
    val currentMembers = list.cellIds.mapNotNull { cellId ->
        val cell = state.cells[cellId] ?: return@mapNotNull null
        val taskId = cell.taskId ?: return@mapNotNull null
        if (taskId in optionalTaskIds) return@mapNotNull null
        val title = state.tasks[taskId]?.title.orEmpty()
        if (title.isBlank()) return@mapNotNull null
        PriorityWeightTableRow(cellId = cellId, taskId = taskId, title = title, isOptional = false)
    }

    val parentTaskId = SchedulerDomain.parentTaskIdOfList(state, listId)
    val optional = optionalTaskIds
        .mapNotNull { taskId ->
            val title = state.tasks[taskId]?.title.orEmpty()
            if (title.isBlank()) return@mapNotNull null
            PriorityWeightTableRow(taskId = taskId, title = title, isOptional = true)
        }
        .sortedWith(compareBy<PriorityWeightTableRow> { it.title.lowercase() }.thenBy { it.taskId?.value ?: "" })

    val rows = currentMembers + optional
    // PRD §5: the trailing **add** row, offered whenever this list has a parent task to measure a share of.
    //
    // It used to be a real EMPTY CELL of the sub-list, borrowed from the tree — and so it was missing
    // wherever the list had none. It usually has one (PRD §4's auto-expansion keeps a placeholder at the
    // bottom), but a placeholder is a cell whose task has a BLANK TITLE as readily as one with no task at
    // all — that is what §4's deletion leaves behind — and the borrow only recognised the second. On the
    // release account's root list every one of the 14 cells carried a task, the last one a deleted
    // (blank-titled) task, so the root table offered no way to add a row at all. The table's own
    // placeholder is not the tree's: it names no cell, and nothing about the tree can take it away.
    return if (parentTaskId != null) rows + PriorityWeightTableRow(isOptional = true, isAddRow = true) else rows
}

internal fun priorityWeightTableValue(
    state: SchedulerState,
    listId: CellListId,
    row: PriorityWeightTableRow,
    column: Int,
    optionalTaskIds: Set<TaskId> = emptySet(),
): Double {
    val list = state.lists[listId] ?: return 0.0
    val cellId = row.cellId
    val cell = cellId?.let { state.cells[it] }
    val taskId = row.taskId ?: cell?.taskId
    if (row.isOptional && taskId != null) {
        return list.optionalTaskValues[taskId]?.getOrElse(column) { 0.0 } ?: 0.0
    }
    return cell?.priorityWeights?.getOrElse(column) { 1.0 } ?: 1.0
}

/**
 * PRD §5: everything the priority-weight window can edit about one sub-list — the column headers and each
 * listed cell's weight row. Captured when the window opens so **Cancel** can put it all back.
 */
private data class WeightTableSnapshot(
    val weightColumns: List<Double>,
    val cellWeights: Map<CellId, List<Double>>,
    val defaultWeights: List<Double>,
)

private fun weightTableSnapshot(state: SchedulerState, listId: CellListId): WeightTableSnapshot {
    val list = state.lists[listId]
    return WeightTableSnapshot(
        weightColumns = list?.weightColumns.orEmpty(),
        defaultWeights = list?.defaultWeights.orEmpty(),
        cellWeights = list?.cellIds.orEmpty()
            .mapNotNull { id -> state.cells[id]?.let { id to it.priorityWeights } }
            .toMap(),
    )
}

/**
 * PRD §5 priority-weight window: a floating window opened by clicking a sub-list's absolute priority
 * percentage. Its left side is the editable weight table (a draggable/reorderable column header plus a
 * weight input per cell per column); its right side is a circular (pie) chart of each task's percentage
 * **within this sub-list** — the share the table itself hands out, not the task's absolute priority, so
 * the chart reads as the table's own output. Drawn by the app on the top floating-window layer; the app
 * dismisses it when a press lands outside [onBoundsChange]'s reported bounds.
 *
 * **Cancel** puts the whole table back to what it was when the window opened, as one content delta —
 * so Ctrl+Z undoes the cancel like any other weight edit.
 */
@Composable
internal fun PriorityWeightWindow(
    state: SchedulerState,
    listId: CellListId,
    priorities: Map<TaskId, Double>,
    onIntent: (SchedulerIntent) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // User rule 2026-12-01: an account's table is the "Priority weights" action's rows ([priorityWeightSubRows]); this
    // window is the default sub-tree's alone.
    val list = state.lists[listId] ?: return
    val taskHues = rememberTaskHues(state, TaskHueMemo.account)
    val taskColors = remember(taskHues) { TaskPalette.sheetColors(taskHues) }
    val optionalTaskIds = list.optionalTaskIds
    // PRD §5: which row of this table is in Edit Mode, the task that row names, and what is typed in it.
    // Compose-only state, like the calendar's zoom (and unlike the pins below, which ARE the account's):
    // an optional row is a reading of the tree, so editing one is not a fact about the account until the
    // pick is made. The tree's own
    // `state.editSession` is deliberately NOT read here — it belongs to the tree behind this pop-up.
    //
    // The task is held here rather than looked back up when the editor closes, because a row's gesture
    // handler lives in a `pointerInput` keyed on the row and so captures the table it was composed with:
    // anything the close reads must be state, or it answers about a table one edit old.
    var editingRowId by remember(listId) { mutableStateOf<CellId?>(null) }
    var editingRowTask by remember(listId) { mutableStateOf<TaskId?>(null) }
    var editingRowDraft by remember(listId) { mutableStateOf("") }
    // PRD §3: a press selects the row, exactly as it does in the tree. One row at a time — this table has
    // no move, no copy and no keyboard walk for a range to be of any use to — and Compose-only, unlike the
    // pins beside it: which row the user last pressed is a way of looking at the table, never a fact about
    // the account.
    var selectedRowId by remember(listId) { mutableStateOf<CellId?>(null) }
    // PRD §4: the tree's "type a letter on the selected cell and it starts renaming" applies to these rows
    // too, so this window has to OWN the keyboard while it is focused — a window is not modal, but it
    // is what the user is working in (TaskTreeView reads the same fact off the pop-up host and goes deaf).
    // Focus is taken when it opens, taken back on every press on a row, and handed to the row's own field
    // while one is being edited.
    val keyboardFocus = remember(listId) { FocusRequester() }
    LaunchedEffect(listId) { keyboardFocus.requestFocus() }
    val tableRows = priorityWeightTableRows(state, listId, optionalTaskIds)
    var draggedColumn by remember(listId) { mutableStateOf<Int?>(null) }
    var columnDropIndex by remember(listId) { mutableStateOf<Int?>(null) }
    // PRD §5: the pins are the ACCOUNT's, not this window session's — they outlive the window and reach
    // the other devices (see [SchedulerState.priorityWeightPins]), so they are read from the state here
    // rather than remembered beside it.
    val pinnedWeightFields = state.priorityWeightPins[listId].orEmpty()
    val pinnedWeightColumns = pinnedWeightFields.filter { it.cellId == null }.map { it.column }.toSet()
    // The table as this window found it: captured on the composition that opened it, and kept across
    // every edit made since — Cancel always goes back to the start, never one step.
    val openedTable = remember(listId) { weightTableSnapshot(state, listId) }
    val tableEdited = weightTableSnapshot(state, listId) != openedTable

    val keyed = modifier
        .focusRequester(keyboardFocus)
        .focusable()
        // PRD §4, the tree's own keyboard on the selected row: Delete/Backspace empties it, and a
        // printable character opens its Edit Mode seeded with that character. Only the rows this table
        // owns answer either — a member row is a cell of the TREE, drawn here and edited there.
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            if (event.isCtrlPressed || event.isMetaPressed || event.isAltPressed) {
                return@onPreviewKeyEvent false
            }
            // A row already in Edit Mode owns its own field; the weight inputs own theirs.
            if (editingRowId != null) return@onPreviewKeyEvent false
            val selected = selectedRowId ?: return@onPreviewKeyEvent false
            val row =
                tableRows.firstOrNull { priorityWeightRowId(listId, it) == selected }
                    ?: return@onPreviewKeyEvent false
            if (!row.isOptional) return@onPreviewKeyEvent false
            if (event.key == Key.Delete || event.key == Key.Backspace) {
                // PRD §4: the blank title is what deletes, so emptying the row IS removing it — the
                // same one intent the editor's own blank exit raises. The add row holds no task and so
                // has nothing to empty; the key is left unhandled there rather than swallowed.
                val task = row.taskId ?: return@onPreviewKeyEvent false
                onIntent(SchedulerIntent.SetPriorityWeightTableRow(listId, replacing = task))
                selectedRowId = null
                return@onPreviewKeyEvent true
            }
            // A dead key (^, ¨, ~ …) carries no character of its own, so Edit Mode opens empty and the
            // composed letter lands in the field — the tree's reasoning, verbatim.
            val typed =
                if (event.isDeadKey()) "" else event.printableChar() ?: return@onPreviewKeyEvent false
            editingRowDraft = typed
            editingRowTask = row.taskId
            editingRowId = selected
            true
        }
    val content: @Composable () -> Unit = {
        Column(Modifier.padding(16.dp)) {
            // `fill = false` so a short table keeps the window short; the Cancel bar below always shows.
            Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.Top) {
                // The table takes the remaining width and scrolls if it is wider/taller than the window,
                // leaving the fixed-width chart column always visible on the right.
                Column(
                    Modifier
                        .weight(1f)
                        .verticalScrollWithBar(rememberScrollState())
                        .horizontalScroll(rememberScrollState()),
                ) {
                    WeightTableHeader(
                        depth = 0,
                        leadingWidth = WEIGHT_WINDOW_LEADING_WIDTH,
                        weightColumns = list.weightColumns,
                        draggedColumn = draggedColumn,
                        dropIndex = columnDropIndex,
                        onDraggedColumnChange = { draggedColumn = it },
                        onDropIndexChange = { columnDropIndex = it },
                        onSetColumnWeight = { c, w -> onIntent(SchedulerIntent.SetPriorityColumnWeight(listId, c, w)) },
                        pinnedColumns = pinnedWeightColumns,
                        onTogglePinnedColumn = { column ->
                            onIntent(SchedulerIntent.TogglePriorityWeightPin(listId, cellId = null, column = column))
                        },
                        onAddColumn = { i -> onIntent(SchedulerIntent.AddPriorityColumn(listId, i)) },
                        onResetColumn = { c -> onIntent(SchedulerIntent.ResetPriorityColumn(listId, c)) },
                        onDeleteColumn = { c -> onIntent(SchedulerIntent.DeletePriorityColumn(listId, c)) },
                        onMoveColumn = { f, t -> onIntent(SchedulerIntent.MovePriorityColumn(listId, f, t)) },
                    )
                    // PRD §4: emptying a row's title is what deletes it, here as in the tree — so an
                    // optional row left blank is removed as the editor closes. The add row has nothing
                    // to remove, and a draft that names no task is simply dropped: a weight-table row
                    // states an EXISTING task's share, so it is only ever committed by picking one out
                    // of the identity menu.
                    val closeRowEditor = closeRowEditor@{
                        val editedTask = editingRowTask
                        val draft = editingRowDraft
                        editingRowId = null
                        editingRowTask = null
                        editingRowDraft = ""
                        keyboardFocus.requestFocus()
                        if (editedTask == null || draft.isNotBlank()) return@closeRowEditor
                        onIntent(SchedulerIntent.SetPriorityWeightTableRow(listId, replacing = editedTask))
                    }
                    tableRows.forEach { row ->
                        val rowId = priorityWeightRowId(listId, row)
                        key(rowId.value) {
                        val cellId = row.cellId
                        val cell = cellId?.let { state.cells[it] }
                        val taskId = row.taskId ?: cell?.taskId
                        // The two rows this table owns — an optional row and the add row — are the ones
                        // it can edit. A member row is a cell of the TREE and is only drawn here.
                        val editable = row.isOptional
                        val isEditing = editable && editingRowId == rowId
                        val title = taskId?.let { state.tasks[it]?.title }.orEmpty()
                        val displayedTitle = if (isEditing) editingRowDraft else title
                        // What the draft names right now — the row's identity menu, measured once for
                        // the menu AND for the colour below. It is the tree's own Change Task rule
                        // (`selectedAssignTaskId` = the first eligible task the text matches), which is
                        // what makes a row answer while it is being typed into.
                        val eligibleTaskIds =
                            if (isEditing) {
                                remember(state.cells, state.lists, state.tasks, editingRowDraft, taskId) {
                                    SchedulerDomain.eligibleWeightTableTaskIds(
                                        state,
                                        listId,
                                        editingRowDraft,
                                        replacing = taskId,
                                    )
                                }
                            } else {
                                emptyList()
                            }
                        // PRD §4: in the tree every keystroke commits the title, so the cell takes its
                        // task's colour as it is typed. A weight-table row cannot do that — it names an
                        // EXISTING task and creates none — so it shows the colour of the task the draft
                        // currently resolves to, and none while it resolves to nothing. Same question,
                        // same instant, the only answer this row can give.
                        val colorTaskId = if (isEditing) eligibleTaskIds.firstOrNull() else taskId
                        val path =
                            if (row.isOptional && taskId != null) {
                                RelativePriorityDomain.optionalTaskPath(state, listId, taskId)
                            } else {
                                emptyList()
                            }
                        val representative = path.lastOrNull()?.let { state.cells[it] }
                        TaskRow(
                            depth = 0,
                            cellId = rowId,
                            renderVia = null,
                            displayTitle = displayedTitle,
                            isMainSelection = selectedRowId == rowId,
                            isInSelectionRange = false,
                            // Every row of the table is a live row, so every row is selectable. It is
                            // what installs the row's gestures AND the one background that wins over
                            // the task colour (ADR 0013), so the optional rows this was false on were
                            // both inert and the only rows that could not be told apart by their
                            // colour. The selection it feeds is the table's own, one row at a time —
                            // never the tree's.
                            selectable = true,
                            isEditing = isEditing,
                            hasChildren = false,
                            expanded = false,
                            moveDropBefore = false,
                            moveDropAfter = false,
                            canMoveFromCell = false,
                            isBeingMoved = false,
                            priorityLabel = null,
                            priorityColumnWidth = WEIGHT_WINDOW_TITLE_WIDTH,
                            taskColor = colorTaskId?.let { taskColors[it] },
                            searchRanges = emptyList(),
                            textOverflow = false,
                            minMinutes = taskId?.let { state.tasks[it]?.minimumMinutes } ?: 0,
                            minTimeEditing = false,
                            cellMenu = null,
                            onTogglePriorityWeights = {},
                            onOpenRelativePriority = {},
                            onSetMinTime = {},
                            onActivateMinTime = {},
                            onClick = { _, _, _, _ ->
                                // PRD §3/§4, the tree's rule verbatim: a press SELECTS the row and only
                                // a double-click on the title opens Edit Mode — the add row included,
                                // which is the tree's empty placeholder by another name. A press on a
                                // row that is not the one being edited also closes that editor (§4
                                // Forced Exit), as clicking another cell of the tree ends its session.
                                if (editingRowId != rowId) closeRowEditor()
                                selectedRowId = rowId
                                // The press may have come from a weight field of another row, which
                                // still held the keyboard; the selected row is what typing acts on.
                                if (editingRowId == null) keyboardFocus.requestFocus()
                            },
                            onDragSelect = { _, _ -> },
                            moveDragActive = false,
                            resolveRowAt = { null },
                            onRowBounds = { _, _, _ -> },
                            onMoveDragStart = {},
                            onMoveDropHover = { _, _, _ -> },
                            onMoveDragEnd = {},
                            onDoubleClick = {
                                if (editable && editingRowId != rowId) {
                                    closeRowEditor()
                                    editingRowDraft = title
                                    // Null on the add row, which has no row to replace. A row's id is
                                    // derived from the task it names, so this cannot go stale.
                                    editingRowTask = taskId
                                    editingRowId = rowId
                                }
                            },
                            onTextChange = { draft -> if (isEditing) editingRowDraft = draft },
                            onExitEdit = { if (isEditing) closeRowEditor() },
                            onToggleExpand = {},
                            editMenus =
                                if (isEditing) {
                                    { _ ->
                                        OptionalTaskEditMenus(
                                            state = state,
                                            eligibleTaskIds = eligibleTaskIds,
                                            draftText = editingRowDraft,
                                            onDraftChange = { editingRowDraft = it },
                                            // Picking a task IS the commit — adding a row on the add
                                            // row, re-pointing this one anywhere else. One intent, so
                                            // either is one history unit.
                                            onPickTask = { picked ->
                                                onIntent(
                                                    SchedulerIntent.SetPriorityWeightTableRow(
                                                        listId = listId,
                                                        replacing = taskId,
                                                        taskId = picked,
                                                    ),
                                                )
                                                editingRowId = null
                                                editingRowTask = null
                                                editingRowDraft = ""
                                            },
                                        )
                                    }
                                } else {
                                    null
                                },
                            rowContent =
                                if (taskId != null) {
                                    {
                                        for (column in list.weightColumns.indices) {
                                            if (draggedColumn != null && columnDropIndex == column) ColumnDropLine()
                                            Box(
                                                modifier = Modifier.background(
                                                    if (draggedColumn == column) SheetColors.moveDragFill else Color.Transparent,
                                                ),
                                            ) {
                                                val value =
                                                    if (row.isOptional) {
                                                        val taskValue = list.optionalTaskValues[taskId]
                                                        taskValue?.getOrElse(column) { 0.0 } ?: 0.0
                                                    } else {
                                                        cell?.priorityWeights?.getOrElse(column) { 1.0 } ?: 1.0
                                                    }
                                                val pinnedCellId = representative?.id ?: cellId
                                                val fieldKey = PriorityWeightPin(pinnedCellId, column)
                                                WeightInputCell(
                                                    value = value,
                                                    pinned = fieldKey in pinnedWeightFields,
                                                    onTogglePinned = {
                                                        onIntent(
                                                            SchedulerIntent.TogglePriorityWeightPin(
                                                                listId,
                                                                cellId = pinnedCellId,
                                                                column = column,
                                                            ),
                                                        )
                                                    },
                                                    onSet = {
                                                        when {
                                                            row.isOptional -> {
                                                                val old = value
                                                                val factor = if (old > 0.0) it / old else it
                                                                onIntent(
                                                                    SchedulerIntent.SetOptionalTaskPathWeight(
                                                                        listId,
                                                                        taskId,
                                                                        column,
                                                                        factor,
                                                                        pinnedCells = pinnedWeightFields
                                                                            .filter { it.column == column }
                                                                            .mapNotNull { it.cellId }
                                                                            .toSet(),
                                                                    ),
                                                                )
                                                            }
                                                            cellId != null -> {
                                                                onIntent(SchedulerIntent.SetPriorityWeight(cellId, column, it))
                                                            }
                                                        }
                                                    },
                                                )
                                            }
                                        }
                                        if (draggedColumn != null && columnDropIndex == list.weightColumns.size) ColumnDropLine()
                                    }
                                } else {
                                    null
                                },
                        )
                        }
                    }
                    // PRD §5: the **default row**, under the add row — what a task arriving in this
                    // table is given. It is in no sum and no slice of the chart beside it, so it is
                    // drawn after every row that is.
                    WeightTableDefaultRow(
                        weights = SchedulerDomain.defaultWeightRow(list),
                        draggedColumn = draggedColumn,
                        dropIndex = columnDropIndex,
                        onSet = { column, value ->
                            onIntent(SchedulerIntent.SetPriorityDefaultWeight(listId, column, value))
                        },
                    )
                }
                Spacer(Modifier.width(16.dp))
                val chartRows = tableRows.filter { it.taskId != null }
                PriorityChart(
                    titles = chartRows.map { it.title },
                    // The legend still names tasks, so it still tints them ([TaskTitleLabel]); only the
                    // SWATCH beside each name is the slice's colour and not the task's — see the note on
                    // [PriorityChart] for why the slices cannot be the tasks' own colours.
                    taskColors = chartRows.map { row -> row.taskId?.let { taskColors[it] } },
                    // PRD §5: each row's share of THIS sub-list — the number the table on the left sets —
                    // rather than the task's absolute priority (its share of the whole tree).
                    fractions = chartRows.map { row ->
                        row.cellId?.let { RelativePriorityDomain.cellShare(state, it) } ?: 0.0
                    },
                    modifier = Modifier.width(220.dp).verticalScrollWithBar(rememberScrollState()),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                // PRD §5 Cancel: back to the table this window opened on, as one undoable content delta.
                TextButton(
                    onClick = {
                        onIntent(
                            SchedulerIntent.RestorePriorityWeights(
                                listId = listId,
                                weightColumns = openedTable.weightColumns,
                                cellWeights = openedTable.cellWeights,
                                defaultWeights = openedTable.defaultWeights,
                            )
                        )
                    },
                    enabled = tableEdited,
                ) {
                    Text("Cancel")
                }
            }
        }
    }
    AppWindowFrame(
        title = "Priority weights",
        state = rememberWindowFrameState(PRIORITY_WEIGHTS_FRAME_ID),
        onClose = onDismiss,
        sizeContext = org.example.project.scheduler.domain.ContextDomain.frameContextId("Priority weights"),
        // Its rows ARE task cells (PRD §4), so it answers keystrokes itself and takes the keyboard off the
        // tree while it is the focused window.
        claimsKeyboard = true,
        contentModifier = keyed,
        // docs/general/window_row.md: the table is a row of its Search window, as tall as the window shows (it scrolls itself).
        rows = listOf(org.example.project.ui.WindowRow("weight table", "Weight table", fill = true) { content() }),
    )
}

/** User rule 2026-11-20: how tall the relative priority stands inside a task's actions. */
internal val EMBEDDED_PRIORITY_MAX_HEIGHT = 480.dp

/**
 * User rule 2026-12-01 (*"when it can be rows it must be rows"*, asked of the weight table): **the "Priority weights" action
 * lists each table as rows under it** — of each sub-list an added task stands in ("Under …" a row of its own where there
 * are several): a "columns" row whose rows are each column (its header weight, its pin, its moves, reset and delete) and
 * "add a column"; a row per task of the table, its share of the sub-list beside it (what the window's chart read) and its
 * weight per column on the row; "add a task", the table's add row ([SchedulerDomain.eligibleWeightTableTaskIds], one
 * [SchedulerIntent.SetPriorityWeightTableRow]); "default" ([SchedulerDomain.defaultWeightRow]); and "Cancel", the table back
 * to what it was when the action was opened. The intents are the window's own; the floating [PriorityWeightWindow] stays
 * only for the default sub-tree's tables, which no Search window lists.
 */
@Composable
internal fun priorityWeightSubRows(
    state: SchedulerState,
    taskIds: List<TaskId>,
    /** Where the changes of the rows under a row go, that row by its key here; null: under the action's own row. */
    intentsUnder: (String?) -> (SchedulerIntent) -> Unit,
): List<org.example.project.ui.SubRowSpec> {
    val wanted = taskIds.toHashSet()
    val lists = remember(state.cells, state.lists, taskIds) {
        state.cells.values
            .filter { it.taskId in wanted && SchedulerDomain.isPopulatedCell(state, it.id) && state.lists[it.parentListId] != null }
            .map { it.parentListId }
            .distinct()
    }
    if (lists.isEmpty()) return listOf(org.example.project.ui.SubRowSpec("none", "No added task stands in the tree"))
    return lists.flatMap { listId ->
        key(listId.value) {
            val listKey = "list/" + listId.value
            val specs = weightTableSubRows(state, listId, intentsUnder(listKey.takeIf { lists.size > 1 }))
            if (lists.size == 1) specs
            else {
                val parent = SchedulerDomain.parentTaskIdOfList(state, listId)
                listOf(org.example.project.ui.SubRowSpec(listKey, "Under " + (parent?.let { SchedulerDomain.taskTitleLabel(state, it) } ?: "?"), children = specs))
            }
        }
    }
}

/**
 * The rows of one sub-list's weight table ([priorityWeightSubRows]). User 2026-12-01 (*"Texts in the priority weights table
 * are horizontally squished. Make sure the version not in rows doesn't have any advantages over the version in rows"*):
 * what a row carries on it scrolls sideways at its own width ([WeightRowControls]) rather than share the row's — and every
 * thing the window offers is offered here: each column's menu (add to the right, reset, delete) and its drag (move left /
 * right), a task's colour, an optional row re-pointed by naming another task and removed by emptying it, the chart.
 */
@Composable
private fun weightTableSubRows(
    state: SchedulerState,
    listId: CellListId,
    onIntent: (SchedulerIntent) -> Unit,
): List<org.example.project.ui.SubRowSpec> {
    val list = state.lists[listId] ?: return emptyList()
    val taskHues = rememberTaskHues(state, TaskHueMemo.account)
    val taskColors = remember(taskHues) { TaskPalette.sheetColors(taskHues) }
    // The table as the action found it when opened: "Cancel" goes back to it, never one step.
    val opened = remember(listId) { weightTableSnapshot(state, listId) }
    val edited = weightTableSnapshot(state, listId) != opened
    val pins = state.priorityWeightPins[listId].orEmpty()
    val pinnedColumns = pins.filter { it.cellId == null }.map { it.column }.toSet()
    val columns = list.weightColumns
    val columnRows = columns.mapIndexed { column, weight ->
        org.example.project.ui.SubRowSpec(
            "column$column", "column ${column + 1}", copyDetail = formatWeight(weight),
            content = {
                WeightRowControls {
                    // PRD §5: a column header weight spans 0..1 and steps by 0.1.
                    WeightInputCell(
                        value = weight,
                        onSet = { onIntent(SchedulerIntent.SetPriorityColumnWeight(listId, column, it)) },
                        pinned = column in pinnedColumns,
                        onTogglePinned = { onIntent(SchedulerIntent.TogglePriorityWeightPin(listId, cellId = null, column = column)) },
                        maxValue = 1.0,
                        step = 0.1,
                    )
                    // The window's column menu and its drag, as buttons of the column's row.
                    WeightRowButton("add to the right") { onIntent(SchedulerIntent.AddPriorityColumn(listId, column + 1)) }
                    WeightRowButton("move left", enabled = column > 0) { onIntent(SchedulerIntent.MovePriorityColumn(listId, column, column - 1)) }
                    WeightRowButton("move right", enabled = column < columns.size - 1) { onIntent(SchedulerIntent.MovePriorityColumn(listId, column, column + 2)) }
                    WeightRowButton("reset to default") { onIntent(SchedulerIntent.ResetPriorityColumn(listId, column)) }
                    WeightRowButton("delete", enabled = columns.size > 1) { onIntent(SchedulerIntent.DeletePriorityColumn(listId, column)) }
                }
            },
        )
    } + org.example.project.ui.SubRowSpec("add-column", "add a column", content = {
        WeightRowControls { WeightRowButton("add") { onIntent(SchedulerIntent.AddPriorityColumn(listId, columns.size)) } }
    })
    val tableRows = priorityWeightTableRows(state, listId, list.optionalTaskIds)
    val taskRows = tableRows.filter { !it.isAddRow }.mapNotNull { row ->
        val taskId = row.taskId ?: return@mapNotNull null
        val cellId = row.cellId
        // An optional row's pin is on the cell its path ends at, as in the window.
        val representative = if (row.isOptional) RelativePriorityDomain.optionalTaskPath(state, listId, taskId).lastOrNull() else null
        val pinnedCellId = representative ?: cellId
        val values = columns.indices.map { priorityWeightTableValue(state, listId, row, it, list.optionalTaskIds) }
        val said = if (row.isOptional) "optional" else cellId?.let { percentFieldText(RelativePriorityDomain.cellShare(state, it)) + " % of the sub-list" }.orEmpty()
        val color = taskColors[taskId]
        org.example.project.ui.SubRowSpec(
            "task/" + taskId.value, SchedulerDomain.taskTitleLabel(state, taskId), said,
            ids = listOf(org.example.project.scheduler.domain.SearchDomain.Kind.Task.name + "/" + taskId.value),
            copyDetail = listOf(said, values.joinToString(" | ") { formatWeight(it) }).filter { it.isNotEmpty() }.joinToString(" — "),
            leading = color?.let { { TaskColorSwatch(it) } },
            content = {
                WeightRowControls {
                    values.forEachIndexed { column, value ->
                        WeightInputCell(
                            value = value,
                            pinned = PriorityWeightPin(pinnedCellId, column) in pins,
                            onTogglePinned = { onIntent(SchedulerIntent.TogglePriorityWeightPin(listId, cellId = pinnedCellId, column = column)) },
                            onSet = {
                                if (row.isOptional) {
                                    val factor = if (value > 0.0) it / value else it
                                    val pinnedCells = pins.filter { p -> p.column == column }.mapNotNull { p -> p.cellId }.toSet()
                                    onIntent(SchedulerIntent.SetOptionalTaskPathWeight(listId, taskId, column, factor, pinnedCells = pinnedCells))
                                } else if (cellId != null) {
                                    onIntent(SchedulerIntent.SetPriorityWeight(cellId, column, it))
                                }
                            },
                        )
                    }
                    if (row.isOptional) {
                        // PRD §4 read here, as the window's row: naming another task re-points the row, emptying it removes it.
                        org.example.project.ui.NamingCell(
                            cellId = priorityWeightRowId(listId, row),
                            shown = SchedulerDomain.taskTitleLabel(state, taskId),
                            identityLabel = "Tasks",
                            identity = { draft -> weightTableTaskRows(state, listId, draft, taskId, taskColors) },
                            suggestions = { emptyList() },
                            onPick = { picked ->
                                onIntent(SchedulerIntent.SetPriorityWeightTableRow(listId, replacing = taskId, taskId = TaskId(picked)))
                            },
                            onCleared = { onIntent(SchedulerIntent.SetPriorityWeightTableRow(listId, replacing = taskId)) },
                            taskColor = color,
                            width = WEIGHT_WINDOW_TITLE_WIDTH,
                        )
                        org.example.project.ui.CrossButton { onIntent(SchedulerIntent.SetPriorityWeightTableRow(listId, replacing = taskId)) }
                    }
                }
            },
        )
    }
    // The table's add row: a field naming an existing task with a chain under the parent; the pick is the commit.
    val addRow = if (tableRows.none { it.isAddRow }) emptyList() else listOf(
        org.example.project.ui.SubRowSpec("add-task", "add a task", content = {
            WeightRowControls {
                org.example.project.ui.NamingCell(
                    cellId = CellId("priority-weight/${listId.value}/add-row"),
                    shown = "",
                    identityLabel = "Tasks",
                    identity = { draft -> weightTableTaskRows(state, listId, draft, null, taskColors) },
                    suggestions = { emptyList() },
                    onPick = { picked -> onIntent(SchedulerIntent.SetPriorityWeightTableRow(listId, replacing = null, taskId = TaskId(picked))) },
                    width = WEIGHT_WINDOW_TITLE_WIDTH,
                )
            }
        }),
    )
    val defaults = SchedulerDomain.defaultWeightRow(list)
    val defaultRow = org.example.project.ui.SubRowSpec(
        "default", "default", "what a task arriving in the table is given",
        copyDetail = defaults.joinToString(" | ") { formatWeight(it) },
        content = {
            WeightRowControls {
                defaults.forEachIndexed { column, weight ->
                    WeightInputCell(value = weight, onSet = { onIntent(SchedulerIntent.SetPriorityDefaultWeight(listId, column, it)) })
                }
            }
        },
    )
    // The window's chart: each task's share of THIS sub-list, the table's own readout. A drawing, so under its row.
    val chartRows = tableRows.filter { it.taskId != null }
    val chartRow = org.example.project.ui.SubRowSpec("chart", "chart", "each task's share of the sub-list", under = true, content = {
        PriorityChart(
            titles = chartRows.map { it.title },
            taskColors = chartRows.map { row -> row.taskId?.let { taskColors[it] } },
            fractions = chartRows.map { row -> row.cellId?.let { RelativePriorityDomain.cellShare(state, it) } ?: 0.0 },
            modifier = Modifier.width(220.dp),
        )
    })
    val cancelRow = org.example.project.ui.SubRowSpec("cancel", "Cancel", "the table as it was when opened", content = {
        WeightRowControls {
            WeightRowButton("Cancel", enabled = edited) {
                onIntent(SchedulerIntent.RestorePriorityWeights(listId, opened.weightColumns, opened.cellWeights, opened.defaultWeights))
            }
        }
    })
    return listOf(org.example.project.ui.SubRowSpec("columns", "columns", columns.size.toString(), children = columnRows)) +
        taskRows + addRow + defaultRow + chartRow + cancelRow
}

/** The tasks a weight-table row can name for [draft] ([SchedulerDomain.eligibleWeightTableTaskIds]), as a field's rows. */
private fun weightTableTaskRows(
    state: SchedulerState,
    listId: CellListId,
    draft: String,
    replacing: TaskId?,
    taskColors: Map<TaskId, Color>,
): List<org.example.project.ui.NamingRow> =
    SchedulerDomain.eligibleWeightTableTaskIds(state, listId, draft, replacing = replacing)
        .map { org.example.project.ui.NamingRow(it.value, SchedulerDomain.taskTitleLabel(state, it), taskColor = taskColors[it], taskId = it) }

/**
 * What a weight-table row carries on it, at its own width: scrolled sideways where the row is narrower, never squeezed
 * (user 2026-12-01: *"Texts in the priority weights table are horizontally squished"* — the buttons shared the row's
 * width with its name and wrapped letter by letter).
 */
@Composable
private fun WeightRowControls(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** A button of a weight-table row: its label on one line, at its own width. */
@Composable
private fun WeightRowButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) { Text(label, maxLines = 1, softWrap = false) }
}

/** The colour of the task a weight-table row names, before its name — the window's task cell wore it whole. */
@Composable
private fun TaskColorSwatch(color: Color) {
    Box(
        Modifier.size(12.dp)
            .background(color, androidx.compose.foundation.shape.RoundedCornerShape(2.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline, androidx.compose.foundation.shape.RoundedCornerShape(2.dp)),
    )
}

/** Distinct slice color for the [index]-th task in a priority pie chart, spread around the hue wheel. */
/**
 * PRD §5 the **relative priority** window, opened from the "relative priority" entry of the percentage's
 * right-click menu. At the top, the priority of this cell's task relative to the ancestor picked in the
 * drop-down (root by default, which is the absolute percentage the cell already shows). Below, one
 * horizontal chain per occurrence of the task under that ancestor, reading from the cell just under the
 * ancestor on the left to the occurrence itself on the right.
 *
 * **A chain link is drawn as a TASK CELL** — [TaskRow], the tree's own row, so a cell reads the same
 * wherever the app shows one (its colour, its border, its title column and its percentage column). It is
 * that row minus what has no meaning off the tree: **no expansion arrow** (a chain is a path, not a tree),
 * **no minimum time** and **no categories** — a chain is about the priorities the window multiplies out and
 * nothing else. So the percentage column shows the cell's share of its **own sub-list** in place of the
 * tree's absolute priority, and behaves exactly as it does in the tree: clicking it opens that sub-list's
 * [PriorityWeightWindow], right-clicking it opens the percentage's own two-option menu. Each cell also
 * carries a **pin**, which holds that share while the number at the top is retargeted.
 *
 * The pins are per (task, ancestor) pair (see [RelativePriorityPinKey]), so pinning here never affects
 * the window opened for another task or against another ancestor.
 */
@Composable
internal fun RelativePriorityWindow(
    state: SchedulerState,
    cellId: CellId,
    onIntent: (SchedulerIntent) -> Unit,
    onDismiss: () -> Unit,
    /**
     * PRD §5: clicking a chain cell's percentage opens that sub-list's priority-weight window — the same
     * answer the tree gives. Hoisted like the tree's own, because both windows share the
     * app's top layer and opening one closes the other.
     */
    onOpenWeightWindow: (CellListId) -> Unit = {},
    /** …and right-clicking it re-opens this very window on that chain cell, as the tree's menu does. */
    onOpenRelativePriority: (CellId) -> Unit = {},
    modifier: Modifier = Modifier,
    /** User rule 2026-11-20: also found in a task element's actions ("Relative priority"), drawn there without a frame. */
    embedded: Boolean = false,
) {
    val taskId = state.cells[cellId]?.taskId ?: return
    val options = RelativePriorityDomain.relativeToOptions(state, cellId)
    var relativeTo by remember(cellId) { mutableStateOf(WellKnownIds.ROOT_TASK) }
    // An ancestor can disappear under the window (the tree is live); fall back to the root then.
    if (relativeTo !in options) relativeTo = WellKnownIds.ROOT_TASK
    var relativeToMenuOpen by remember(cellId) { mutableStateOf(false) }

    val chains = RelativePriorityDomain.occurrenceChains(state, taskId, relativeTo)
    // ADR 0013: the chain cells are task cells, so they take the task's own colour — read through the same
    // memo the tree and the calendar read, which is what makes it the SAME colour and not a second answer.
    val taskHues = rememberTaskHues(state, TaskHueMemo.account)
    val taskColors = remember(taskHues) { TaskPalette.sheetColors(taskHues) }
    val value = RelativePriorityDomain.relativePriority(state, taskId, relativeTo)
    val pinned = state.relativePriorityPins[RelativePriorityPinKey(taskId, relativeTo)].orEmpty()

    // PRD §5 the **task relations** window: opening this window on a (task, `t_r`) pair is what puts that
    // pair on the account's relations list, and whether it ends up in that window's "edited" or "opened"
    // section is decided HERE — the rule is about where the number ends up, so it is judged against the
    // percentage the pair read when this window settled on it, not against "an edit happened". Switching
    // the drop-down is settling on a new pair and takes a baseline of its own.
    //
    // The field commits every keystroke (see [PercentInputField]), so the verdict is re-reported on every
    // one of them: typing a value and putting it back reports "unchanged" and demotes the pair again. The
    // reducer returns the state untouched when the verdict has not moved, so the keystrokes that change
    // nothing cost neither a save nor a push.
    val shownPercent = percentFieldText(value)
    val baseline = remember(cellId, taskId, relativeTo) { shownPercent }
    // Drawn in a task's actions, it is in front of the user without being opened on the pair: the pair reaches the
    // relations list once its number has moved there, not by being looked at.
    var reported by remember(cellId, taskId, relativeTo) { mutableStateOf(!embedded) }
    LaunchedEffect(cellId, taskId, relativeTo, shownPercent) {
        if (shownPercent != baseline) reported = true
        if (reported) onIntent(SchedulerIntent.RecordTaskRelation(taskId, relativeTo, changed = shownPercent != baseline))
    }

    val content: @Composable () -> Unit = {
        Column(Modifier.padding(16.dp)) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                PercentInputField(
                    fraction = value,
                    onSet = { onIntent(SchedulerIntent.SetRelativePriority(taskId, relativeTo, it)) },
                )
                Spacer(Modifier.width(16.dp))
                Text(
                    text = "Relative to:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(6.dp))
                Box {
                    TextButton(onClick = { relativeToMenuOpen = true }) {
                        Text(relativeToLabel(state, relativeTo))
                    }
                    // User rule 2026-11-12: the menu is a Search window of its entries.
                    // Root first, then this cell's ancestors from the root-most down to its parent.
                    org.example.project.ui.ActionMenu("RelativePriorityWindow",
                        open = relativeToMenuOpen,
                        onDismiss = { relativeToMenuOpen = false },
                        actions = options.map { option -> org.example.project.ui.MenuAction(relativeToLabel(state, option), id = "relative to") { relativeTo = option } },
                    )
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { onIntent(SchedulerIntent.ClearRelativePriorityPins(taskId, relativeTo)) },
                    enabled = pinned.isNotEmpty(),
                ) {
                    Text("Clear pins")
                }
            }
            Spacer(Modifier.height(6.dp))
            HorizontalDivider(color = SheetColors.grid)
            Spacer(Modifier.height(8.dp))
            if (chains.isEmpty()) {
                Text(
                    text = "No occurrence of this task under " + relativeToLabel(state, relativeTo) + ".",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Column(
                    Modifier
                        .verticalScrollWithBar(rememberScrollState())
                        .horizontalScroll(rememberScrollState()),
                ) {
                    chains.forEach { chain ->
                        Row(
                            modifier = Modifier.padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            chain.forEachIndexed { index, chainCellId ->
                                if (index > 0) {
                                    Text(
                                        text = " > ",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                RelativePriorityChainCell(
                                    state = state,
                                    cellId = chainCellId,
                                    taskColors = taskColors,
                                    pinned = chainCellId in pinned,
                                    onTogglePin = {
                                        onIntent(
                                            SchedulerIntent.ToggleRelativePriorityPin(
                                                taskId,
                                                relativeTo,
                                                chainCellId,
                                            )
                                        )
                                    },
                                    onOpenWeightWindow = onOpenWeightWindow,
                                    onOpenRelativePriority = onOpenRelativePriority,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    if (embedded) {
        Box(modifier.fillMaxWidth().heightIn(max = EMBEDDED_PRIORITY_MAX_HEIGHT)) { content() }
    } else {
        AppWindowFrame(
            title = "Relative priority of " + quoted(state.tasks[taskId]?.title.orEmpty()),
            state = rememberWindowFrameState(RELATIVE_PRIORITY_FRAME_ID),
            onClose = onDismiss,
            sizeContext = org.example.project.scheduler.domain.ContextDomain.frameContextId("Relative priority"),
            claimsKeyboard = true,
            modifier = modifier,
            // docs/general/window_row.md: its content is a row of its Search window.
            rows = listOf(org.example.project.ui.WindowRow("relative priority", "Relative priority", fill = true) { content() }),
        )
    }
}

/** The window's title quotes the task, and a task with no title reads as the tree's own placeholder. */
private fun quoted(title: String): String = "\"" + SchedulerDomain.taskTitleLabel(title) + "\""

/** The drop-down's label for a `t_r` choice: the conceptual root is named, every other task is its title. */
private fun relativeToLabel(state: SchedulerState, taskId: TaskId): String =
    if (taskId == WellKnownIds.ROOT_TASK) {
        SchedulerDomain.ROOT_LABEL
    } else {
        SchedulerDomain.taskTitleLabel(state, taskId)
    }

/**
 * One cell of an occurrence chain, drawn as **the tree's own task cell** ([TaskRow]) so a cell reads the
 * same wherever the app shows one — a second drawing of a row is exactly what drifts.
 *
 * Three of the row's columns have no meaning here and are left out: the **expansion arrow** (a chain is a
 * path, so there is nothing to open under a link), the **minimum time** and the **categories**. What is
 * left is the title and the percentage, which is the whole of what a chain says: the cell's share of its
 * **own sub-list**, the factor this link contributes to the number at the top of the window. That column
 * keeps the tree's behaviour whole — a click opens the sub-list's [PriorityWeightWindow], a right-click the
 * percentage's own two-option menu.
 *
 * The row's remaining column carries the **pin**, which holds this cell's share while the window's number
 * is retargeted; a pinned cell is drawn with the active border, so the set is readable at a glance.
 *
 * The window has no selection and no editing of its own, so the row's selection, drag-move and Edit Mode
 * callbacks are given nothing to do: this is a *drawing* of the cell, and the only things the user reaches
 * through it are the pin and the percentage's two windows.
 */
@Composable
private fun RelativePriorityChainCell(
    state: SchedulerState,
    cellId: CellId,
    taskColors: Map<TaskId, Color>,
    pinned: Boolean,
    onTogglePin: () -> Unit,
    onOpenWeightWindow: (CellListId) -> Unit,
    onOpenRelativePriority: (CellId) -> Unit,
) {
    val cell = state.cells[cellId] ?: return
    val title = cell.taskId?.let { state.tasks[it]?.title }.orEmpty()
    // PRD §2: the title column is sized to this cell's OWN text (clamped like the tree's). The tree sizes it
    // per sub-list so that list's percentages line up; a chain link's neighbours are cells of other
    // sub-lists, so there is no such column to line up with here.
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val bodyStyle = MaterialTheme.typography.bodyMedium
    val titlePx = if (title.isEmpty()) 0 else textMeasurer.measure(title, bodyStyle).size.width
    val columnWidth =
        with(density) { titlePx.toDp() }.coerceIn(PRIORITY_COLUMN_MIN, PRIORITY_COLUMN_MAX)
    val columnPx = with(density) { columnWidth.toPx() }

    TaskRow(
        depth = 0,
        cellId = cellId,
        renderVia = null,
        displayTitle = title,
        // The window has no selection of its own; the active border says "pinned" instead, which is the one
        // thing about a chain cell the user changes.
        isMainSelection = pinned,
        isInSelectionRange = false,
        selectable = SchedulerDomain.isSelectableCell(state, cellId),
        isEditing = false,
        hasChildren = false,
        expanded = false,
        moveDropBefore = false,
        moveDropAfter = false,
        canMoveFromCell = false,
        isBeingMoved = false,
        // PRD §5: in place of the tree's absolute priority, the share of this cell's own sub-list — the
        // factor this link contributes to the number at the top of the window.
        priorityLabel = formatPriorityPercent(RelativePriorityDomain.cellShare(state, cellId)),
        priorityColumnWidth = columnWidth,
        taskColor = cell.taskId?.let { taskColors[it] },
        searchRanges = emptyList(),
        textOverflow = titlePx > columnPx,
        minMinutes = 0,
        minTimeEditing = false,
        // PRD §13: the cell's own contextual menu belongs to the surfaces that draw the TREE; this window is
        // about the chain's priorities, and the percentage keeps its own menu below.
        cellMenu = null,
        onTogglePriorityWeights = { onOpenWeightWindow(cell.parentListId) },
        onOpenRelativePriority = { onOpenRelativePriority(cellId) },
        onSetMinTime = {},
        onActivateMinTime = {},
        onClick = { _, _, _, _ -> },
        onDragSelect = { _, _ -> },
        moveDragActive = false,
        resolveRowAt = { null },
        onRowBounds = { _, _, _ -> },
        onMoveDragStart = {},
        onMoveDropHover = { _, _, _ -> },
        onMoveDragEnd = {},
        onDoubleClick = {},
        onTextChange = {},
        onExitEdit = {},
        onToggleExpand = {},
        editMenus = null,
        showExpandArrow = false,
        showMinTime = false,
        // The pin takes the column the minimum time and the categories vacate.
        rowTrailing = { RelativePriorityPinCell(pinned = pinned, onTogglePin = onTogglePin) },
    )
}

/** PRD §5: a chain cell's pin — it holds that cell's share while the window's number is retargeted. */
@Composable
private fun RelativePriorityPinCell(pinned: Boolean, onTogglePin: () -> Unit) {
    Box(
        modifier = Modifier
            .padding(start = 8.dp)
            .border(1.dp, if (pinned) SheetColors.activeBorder else SheetColors.grid)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTogglePin,
            )
            .padding(horizontal = 4.dp, vertical = 1.dp),
    ) {
        Text(
            text = if (pinned) "pinned" else "pin",
            style = MaterialTheme.typography.labelSmall,
            color = onTaskCell(if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant),
        )
    }
}

/**
 * What the relative-priority window's percentage field shows for a fraction — rounded to the hundredth of a
 * percent, the resolution the field itself edits at. Spelled once because the window's task-relations
 * recording compares against it: judging "did this window session change the number" against the raw
 * `Double` would call a bisection landing one ulp away a change the user never made.
 */
private fun percentFieldText(fraction: Double): String =
    formatWeight((fraction * 10_000).roundToInt() / 100.0)

/**
 * The window's percentage field: the same "numbers and comma" input as the weight table (PRD §5), reading
 * and writing a fraction as a percentage. Like a weight field it commits every valid keystroke — which is
 * safe here because the edit targets an ABSOLUTE value: retargeting 5% and then 12% lands exactly where
 * going straight to 12% would (the scale factors compose), so a half-typed number leaves nothing skewed.
 */
@Composable
internal fun PercentInputField(fraction: Double, onSet: (Double) -> Unit) {
    var text by remember(fraction) { mutableStateOf(percentFieldText(fraction)) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = text,
            onValueChange = { raw ->
                val cleaned = raw.filter { it.isDigit() || it == ',' || it == '.' }
                text = cleaned
                cleaned.replace(',', '.').toDoubleOrNull()?.let { onSet((it / 100.0).coerceIn(0.0, 1.0)) }
            },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.End,
            ),
            cursorBrush = SolidColor(SheetColors.activeBorder),
            modifier = Modifier
                .width(72.dp)
                .border(1.dp, SheetColors.grid)
                .padding(horizontal = 4.dp, vertical = 4.dp)
                .leavesEditOnEnter(),
        )
        Text(
            text = " %",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun priorityChartColor(index: Int, count: Int): Color {
    val hue = if (count <= 0) 0f else (index.toFloat() / count) * 360f
    return Color.hsv(hue, 0.55f, 0.85f)
}

/**
 * PRD §5: a circular (pie) chart of the priority percentages [fractions] (0..1) of the tasks [titles]
 * **within one sub-list** — each task's share of that list, not of the whole tree. Each slice's sweep is
 * proportional to its fraction relative to the sub-list total, followed by a colour-keyed legend giving
 * each task's title and percentage.
 */
@Composable
private fun PriorityChart(
    titles: List<String>,
    /**
     * Each task's own colour, behind its name in the legend — the app's one rule for a named task
     * ([org.example.project.ui.TaskTitleLabel]).
     *
     * The **slices** are the one place that rule does not reach, and deliberately: a slice's colour has to
     * separate it from the slice beside it, and the tasks' own colours cannot do that here. ADR 0013 spreads
     * the childless tasks around the circle in the tree's depth-first order, so the leaves of ONE sub-list —
     * exactly what this chart draws — are a contiguous run of neighbouring hues. Keyed by the task, a pie of
     * one sub-list would be a single smear. So the swatch answers "which slice" and the tint behind the name
     * answers "which task", which are two questions the legend has to answer at once.
     */
    taskColors: List<Color?>,
    fractions: List<Double>,
    modifier: Modifier = Modifier,
) {
    val total = fractions.sum().coerceAtLeast(1e-9)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Priorities in this list",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (titles.isEmpty()) {
            Text(
                text = "(no tasks)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }
        Canvas(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .size(140.dp),
        ) {
            val diameter = size.minDimension
            val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
            val arcSize = Size(diameter, diameter)
            var startAngle = -90f
            fractions.forEachIndexed { i, fraction ->
                val sweep = (fraction / total).toFloat() * 360f
                drawArc(
                    color = priorityChartColor(i, fractions.size),
                    startAngle = startAngle,
                    sweepAngle = sweep,
                    useCenter = true,
                    topLeft = topLeft,
                    size = arcSize,
                )
                startAngle += sweep
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            titles.forEachIndexed { i, title ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .background(priorityChartColor(i, titles.size), RoundedCornerShape(2.dp)),
                    )
                    Spacer(Modifier.width(6.dp))
                    TaskTitleLabel(
                        label = SchedulerDomain.taskTitleLabel(title),
                        taskColor = taskColors.getOrNull(i),
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = formatPriorityPercent(fractions[i]),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun TaskRow(
    depth: Int,
    cellId: CellId,
    renderVia: CellId?,
    displayTitle: String,
    isMainSelection: Boolean,
    isInSelectionRange: Boolean,
    /** A menu of the row's that is not drawn here (its path's) is open: the row keeps the look of one under the pointer. */
    menuOpen: Boolean = false,
    selectable: Boolean,
    isEditing: Boolean,
    hasChildren: Boolean,
    expanded: Boolean,
    moveDropBefore: Boolean,
    moveDropAfter: Boolean,
    canMoveFromCell: Boolean,
    isBeingMoved: Boolean,
    priorityLabel: String?,
    priorityColumnWidth: Dp,
    /** This row's task's own colour, or null for a cell holding no coloured task (an empty placeholder). */
    taskColor: Color?,
    /** The hits of the Search window's query inside this row's title (its sub-trees); empty elsewhere. */
    searchRanges: List<IntRange>,
    textOverflow: Boolean,
    minMinutes: Int,
    minTimeEditing: Boolean,
    /** PRD §13: the right-click contextual menu's actions; null for a cell that has no menu. */
    cellMenu: TaskCellMenuActions?,
    /** User rule 2026-11-25: the cell's task is in the Search window's added elements ([org.example.project.ui.addedOutline]). */
    addedOutlined: Boolean = false,
    /**
     * PRD §2: draw this row as the **root strip** — the expand arrow and nothing else. No title column, no
     * percentage, no minimum time, no categories.
     *
     * It is the shape of the one row that names nothing the user wrote: the root stands for the whole tree,
     * so a title ("root") and a percentage (always 100 %) would be two labels stating what the row's
     * POSITION already says. It is as WIDE as every other row (user rule 2026-10-20: *"I want the root cell to be
     * as wide as all the others. This way, the user can easily scroll up by quickly clicking on the cell that
     * appears on top"*): the whole band is the target that selects it ([selectsOnClick]) and the right-click's.
     */
    compact: Boolean = false,
    /**
     * A row that is not [selectable] but still takes the selection on a click — the root row (user rule 2026-10-19).
     * Only the click: no edit, no drag-select, no move start from it (the reducer refuses each for the root).
     */
    selectsOnClick: Boolean = false,
    /** PRD §5: clicking the percentage opens the sub-list's priority-weight window. */
    onTogglePriorityWeights: () -> Unit,
    /** PRD §5: the percentage's own right-click menu opens this cell's relative-priority window. */
    onOpenRelativePriority: () -> Unit,
    onSetMinTime: (Int) -> Unit,
    onActivateMinTime: () -> Unit,
    onClick: (CellId, ctrl: Boolean, shift: Boolean, forceClearMulti: Boolean) -> Unit,
    onDragSelect: (anchor: CellId, hover: CellId) -> Unit,
    moveDragActive: Boolean,
    resolveRowAt: (Float) -> Pair<VisibleOccurrence, Boolean>?,
    onRowBounds: (VisibleOccurrence, Float, Float) -> Unit,
    onMoveDragStart: () -> Unit,
    onMoveDropHover: (CellId, Boolean, CellId?) -> Unit,
    onMoveDragEnd: () -> Unit,
    onDoubleClick: () -> Unit,
    onTextChange: (String) -> Unit,
    onExitEdit: (EditExitNavigation) -> Unit,
    onToggleExpand: () -> Unit,
    /**
     * The menus under the cell while it is in Edit Mode. The argument hands the caret back to the edit
     * field: a menu calls it after a pick that must leave the user typing (PRD §4's Mode selector), because
     * the drop-down it was made in took the focus and nothing in the state changes to give it back.
     */
    editMenus: (@Composable (refocusField: () -> Unit) -> Unit)?,
    /**
     * What a cell of the tree has instead of [editMenus] (user rule 2026-11-02): the rectangle that stands over the
     * windows. Composed for as long as the cell is edited; given what [editMenus] is, the field's bounds in the window
     * (read at layout) and the edit, for the rectangle to count as inside it.
     */
    editPopup: (
        @Composable (refocusField: () -> Unit, anchor: () -> Rect?, region: org.example.project.ui.OutsidePressEditor) -> Unit
    )? = null,
    /**
     * Whether the row opens with the expand/collapse arrow. False only for a row drawn OUTSIDE a tree — the
     * relative-priority window's occurrence chains (PRD §5) — where there is no sub-tree to open under it
     * and so nothing for the arrow's fixed 20 dp box to align.
     */
    showExpandArrow: Boolean = true,
    /**
     * PRD §10: whether the row carries the task's minimum-time column. False for the same rows, and for the
     * same reason: a chain cell is a drawing of the cell's PRIORITY, so it shows its title and its
     * percentage and nothing else. (Its categories are left out by passing no [categoryCell].)
     */
    showMinTime: Boolean = true,
    /** Additional controls rendered after the title and before the task row's trailing spacer. */
    rowContent: (@Composable () -> Unit)? = null,
    /** The task's named numeric inputs, used by a customizable Search row. */
    inputFields: (@Composable () -> Unit)? = null,
    /**
     * PRD §5: the row's **categories** cell, drawn after the minimum time — the task's labels and the
     * drop-down that adds and removes them ([org.example.project.ui.TaskCategoryCell]). Null for a cell
     * holding no task, which has nothing to categorize.
     */
    categoryCell: (@Composable () -> Unit)? = null,
    /** PRD §4: one extra cell at the end of the row — the default sub-tree's switch. Null in the tree. */
    rowTrailing: (@Composable (CellId) -> Unit)? = null,
    /**
     * PRD §7 *Search*: a section drawn INSIDE the cell before its expand arrow — the result row's kind. Inside,
     * so the cell's selection background takes the whole element. Null in the tree.
     */
    rowLeading: (@Composable RowScope.() -> Unit)? = null,
    /**
     * PRD §7 *Search*: a section between the title and the percentage — the result row's path box. When given,
     * the title and it share the row's free width with **the title first** ([TitleThenSection]): the title takes
     * what it needs, the section the rest — never less than [afterTitleMinWidth], so a long title squeezes it to
     * a thin box but never drops it, and the title is clipped (with the tree's red arrow) instead. Null in the
     * tree.
     */
    afterTitle: (@Composable () -> Unit)? = null,
    /** The least [afterTitle] is ever squeezed to. */
    afterTitleMinWidth: Dp = 0.dp,
    /**
     * The cell's minimum height. The tree's rows are 28 dp; the Search window's result rows are its list's one
     * row height, and the cell must FILL that height — its colour and outline are the element — never sit in
     * the middle of a taller slot with a bare band above and below.
     */
    minHeight: Dp = TASK_ROW_MIN_HEIGHT,
    /**
     * User rule 2026-11-22, the Search window's "Row layout" ([org.example.project.scheduler.domain.SearchDomain.Config.rowLayout]):
     * **the parts the row shows, in this order**, each drawn by the code below that draws it in the default row — [rowLeading]
     * the kind, [afterTitle] the path, [rowTrailing] the not-in-a-tree logo. Null, the default row. Given, a title among
     * them is shown whole, never clipped: the list scrolls sideways instead.
     */
    parts: List<org.example.project.scheduler.domain.SearchDomain.RowPart>? = null,
    /** With [parts]: what a part that is a text says of this row (its id, when it was given its category...); null, none. */
    partText: ((org.example.project.scheduler.domain.SearchDomain.RowPart) -> String?)? = null,
    /** The cell's share of its parent ([org.example.project.scheduler.domain.RelativePriorityDomain.cellShare]), for [parts]. */
    relativePriorityLabel: String? = null,
    /** With [parts]: the least the row is wide — the widest row of its list, so every row's band reaches as far. */
    minRowWidth: Dp = 0.dp,
    /** With [parts]: the width the parts take, in px, padding included — what [minRowWidth] is the widest of. */
    onPartsWidth: ((Int) -> Unit)? = null,
) {
    Perf.count("recompose.TaskRow")
    val editFocusRequester = remember { FocusRequester() }
    // Whether this cell's right-click contextual menu ("edit task" / "copy" / "deep copy" / "add default
    // sub-tree") is showing.
    var contextMenuOpen by remember(cellId) { mutableStateOf(false) }
    // PRD §5: the percentage column's own right-click menu ("relative priority" / "priority weights").
    var priorityMenuOpen by remember(cellId) { mutableStateOf(false) }
    val hasContextMenu = cellMenu != null
    // Layout coordinates of this row, used to convert in-row pointer positions to window space so
    // the originating row can map an ongoing drag to the cell currently under the cursor.
    val rowCoordinates = remember { mutableStateOf<LayoutCoordinates?>(null) }
    // PRD §4: only a double-click on the TITLE opens Edit Mode. The row-wide gesture handler below reads
    // the title column's own band out of this to tell a title press from one on the percentage, the
    // minimum time or the empty tail of the row.
    val titleBounds = remember(cellId) { TaskSheetTitleBounds() }
    val currentResolveRowAt by rememberUpdatedState(resolveRowAt)
    // Whether the edit field currently holds the focus. Only read to decide whether this cell is the one
    // that has to give it up — never to end the session, which no longer depends on focus at all.
    var editFieldFocused by remember(cellId) { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    // PRD §4: the SESSION survives whatever the pointer does elsewhere (another window, the tree's empty
    // space, a pop-up), but the CARET follows the keyboard: the field takes focus while this tree owns the
    // keyboard and hands it back when it does not, so keystrokes meant for the window the user just went
    // to never land in a rename they left behind — and coming back puts the caret straight back in it.
    val keyboardOwned = LocalTreeKeyboardOwned.current
    // PRD §4: a pick in the Mode selector — either mode, the one already chosen included — puts the caret
    // back in the field. The drop-down is a focusable popup, so it took the focus; the state cannot say
    // "give it back" (re-picking the current mode is a reducer no-op), so the pick bumps this counter and
    // the ONE effect that owns this field's focus re-runs. Never a second requestFocus call site: the
    // keyboardOwned gate below must hold for this too.
    var fieldRefocusRequests by remember(cellId) { mutableStateOf(0) }
    // Where the field stands in the window, for the rectangle of [editPopup]. Written only while editing.
    var editFieldBounds by remember(cellId) { mutableStateOf<Rect?>(null) }
    // PRD §4 *Forced Exit*: a press anywhere outside the field and its Edit Mode menus (the mode selector, the
    // Tasks menu, the title suggestions) commits the draft and leaves Edit Mode — in this window or any other.
    // The press still does what it was aimed at, so a press on another cell commits here and selects there.
    val latestExitEdit by rememberUpdatedState(onExitEdit)
    val editRegion =
        org.example.project.ui.rememberOutsidePressEditor(isEditing) { latestExitEdit(EditExitNavigation.Stay) }
    LaunchedEffect(isEditing, keyboardOwned, fieldRefocusRequests) {
        when {
            isEditing && keyboardOwned -> {
                // Let the closing drop-down leave the composition first, so its own focus handling on
                // dismissal cannot land after ours.
                if (fieldRefocusRequests > 0) withFrameNanos { }
                editFocusRequester.requestFocus()
            }
            isEditing && editFieldFocused -> focusManager.clearFocus()
        }
    }

    // PRD §7 *Search*: with a section after the title, the title's column is at most [priorityColumnWidth] and
    // may be squeezed below it ([TitleThenSection]); a squeezed title is a clipped one, so it shows the tree's
    // overflow arrow like a title too long for its column.
    var titleSqueezed by remember(cellId) { mutableStateOf(false) }
    val columnPx = with(LocalDensity.current) { priorityColumnWidth.toPx() }
    val titleWidth =
        if (parts != null) {
            // The title whole (user rule 2026-11-22): as wide as it is, the list scrolling sideways to show it.
            Modifier
        } else if (afterTitle == null) {
            Modifier.width(priorityColumnWidth)
        } else {
            Modifier.widthIn(max = priorityColumnWidth).onSizeChanged { titleSqueezed = it.width + 0.5f < columnPx }
        }

    // PRD §3/§4: which of the three states the cell is in. The rule itself lives in [taskCellOutline] because
    // all three drawings of the tree render through this composable and none of them may answer it separately.
    val outline = taskCellOutline(isEditing, isMainSelection, isInSelectionRange)
    val cellHovered = remember(cellId) { mutableStateOf(false) }
    val cellBackground =
        when {
            // PRD §3: a cell being drag-moved gets a grey background (not mirrored elsewhere).
            isBeingMoved -> SheetColors.moveDragFill
            !selectable && !isMainSelection -> SheetColors.nonSelectableFill
            // PRD §3: the selection is said in the BACKGROUND — a grey for a cell of the selection, a darker
            // one for the main selection (user rule 2026-10-01). The task's own colour is not a background
            // here at all: it is the swatch under the expand arrow, so no fill ever hides it.
            // User rule 2026-11-16: a cell under the pointer, not selected, the very light grey — and the one whose menu is open.
            else -> org.example.project.ui.hoverFill(
                outline.fill, selected = outline != org.example.project.ui.TaskCellOutline.None,
                hovered = cellHovered.value || contextMenuOpen || priorityMenuOpen || menuOpen,
            )
        }
    // Edit Mode alone keeps an outline, in its own colour.
    val cellBorder = Modifier.border(outline.borderWidth, outline.borderColor)
    // The row's text sits on the sheet, in the sheet's colours; only the expand arrow is drawn ON the task's
    // colour, and takes the colour of highest WCAG contrast with it ([TaskPalette.foreground]).
    val onTaskColor = taskColor?.let(org.example.project.ui.TaskPalette::foreground)
    val textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface)

    val currentCanMoveFromCell by rememberUpdatedState(canMoveFromCell)

    // docs/general/window_row.md § Row selection (*"left-clicks on another row"*): a right-click selects nothing — its menu acts on this
    // cell, or on the selected ones where it is one of them (`contextMenuCopyTargets`).
    //
    // Read through [rememberUpdatedState] because the lambda is captured by a cellId-keyed gesture: the
    // captured instance must never call the click handler a recomposition has since replaced.
    val currentOnClick by rememberUpdatedState(onClick)
    // The section of a Search window the row is in: whether another press came while a click waited to be a double one.
    val section by rememberUpdatedState(org.example.project.ui.LocalSectionSelection.current)
    // The same for every handler the cellId-keyed gesture below calls: it is started once per cell, so a raw
    // parameter read inside it is the one from the composition that started it. The Search window's row selected
    // through such a stale handler compared against the selection of that old composition and was never made the
    // main selection (anomaly 2026-10-01).
    val currentOnDoubleClick by rememberUpdatedState(onDoubleClick)
    val currentOnDragSelect by rememberUpdatedState(onDragSelect)
    val currentOnMoveDragStart by rememberUpdatedState(onMoveDragStart)
    val currentOnMoveDropHover by rememberUpdatedState(onMoveDropHover)
    val currentOnMoveDragEnd by rememberUpdatedState(onMoveDragEnd)

    @OptIn(ExperimentalComposeUiApi::class)
    fun selectionPointerModifier(): Modifier {
        if (!(selectable || selectsOnClick) || isEditing) return Modifier
        return Modifier
            .onGloballyPositioned { coords -> rowCoordinates.value = coords }
            // Keyed only by cellId so selection-driven flags (which change during the gesture's own
            // clicks) never restart and cancel an in-progress drag; freshness comes from the
            // rememberUpdatedState snapshots above.
            .pointerInput(cellId) {
                val doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis
                val touchSlop = viewConfiguration.touchSlop

                fun windowPositionOf(change: PointerInputChange): Offset? =
                    rowCoordinates.value
                        ?.takeIf { it.isAttached }
                        ?.localToWindow(change.position)

                fun windowYOf(change: PointerInputChange): Float? = windowPositionOf(change)?.y

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // A right-click belongs to the contextual menu's gesture ([contextMenuModifier] answers the same
                    // press first and consumes it). None of the left-button machinery below may run on it: not the
                    // drag-select, not the drag-move, and above all not the deferred single-click reset, which would
                    // collapse the very multi-selection the menu was opened to act on.
                    if (currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
                    down.consume()
                    val press = section?.presses
                    // PRD §4: a double-click only opens Edit Mode when it lands on the title — pressing the
                    // percentage, the minimum time or the row's empty tail still selects and still
                    // drag-moves, but never starts an edit.
                    val onTitle =
                        windowPositionOf(down)?.let { titleBounds.containsWindowX(it.x) } ?: true
                    val modifiers = currentEvent.keyboardModifiers
                    val ctrl = modifiers.pointerCtrlPressed
                    val shift = modifiers.pointerShiftPressed
                    // A finger's drag SCROLLS the tree (`docs/PLATFORMS.md`): it never drag-selects, so it may
                    // only select once it is known to be a tap — or every scroll would move the selection.
                    val touch = down.type == PointerType.Touch

                    if (!touch) currentOnClick(cellId, ctrl, shift, false)

                    // Ctrl / Shift clicks never begin a drag — just wait for release.
                    if (ctrl || shift) {
                        waitForUpOrCancellation()
                        return@awaitEachGesture
                    }

                    // First press: dragging past the touch slop selects a range from this cell
                    // (the anchor) to the cell under the cursor (PRD §3 Single Click & Drag).
                    var dragged = false
                    var traveled = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        if (!event.changes.any { it.pressed }) {
                            // A long-press opened the cell's menu ([contextMenuModifier]) and swallowed the
                            // release: not a click, and above all not the single-click reset below.
                            if (event.changes.any { it.isConsumed }) return@awaitEachGesture
                            break
                        }
                        val change =
                            event.changes.firstOrNull { it.id == down.id } ?: event.changes.first()
                        traveled += change.positionChange().getDistance()
                        // Unconsumed, so the tree's own scroll takes the drag from here.
                        if (touch && (traveled > touchSlop || change.isConsumed)) return@awaitEachGesture
                        if (traveled > touchSlop) {
                            dragged = true
                            change.consume()
                            windowYOf(change)?.let { currentResolveRowAt(it) }?.let { (occ, _) ->
                                currentOnDragSelect(cellId, occ.cellId)
                            }
                        }
                    }
                    if (dragged) return@awaitEachGesture
                    if (touch) currentOnClick(cellId, false, false, false)

                    // No drag: a second press within the timeout makes it a double-click. The first
                    // press kept any existing multi-selection intact (so a double-click & drag can
                    // still move it); now that this resolves as a plain single click, reset the
                    // Selected Cells List down to the clicked cell (PRD §3 Single Click).
                    val secondDown =
                        withTimeoutOrNull(doubleTapTimeout) {
                            awaitFirstDown(requireUnconsumed = false)
                        }
                    if (secondDown == null) {
                        // Not once the user has clicked elsewhere in the section meanwhile: that click has the last word.
                        if (section?.presses == press) currentOnClick(cellId, false, false, true)
                        return@awaitEachGesture
                    }
                    secondDown.consume()

                    // Double-click on a non-movable selection (e.g. a disjoint Ctrl multi-select)
                    // can't be dragged anywhere, so it just enters Edit Mode (PRD §4).
                    if (!currentCanMoveFromCell) {
                        currentOnClick(cellId, false, false, true)
                        waitForUpOrCancellation()
                        if (onTitle) currentOnDoubleClick()
                        return@awaitEachGesture
                    }

                    // Double-click & drag on a movable selection (one cell or a contiguous block):
                    // dragging past the slop blurs the cells and tracks the blue drop line, and
                    // release commits the move. Without a drag it falls through to Edit Mode (PRD §3).
                    var moveStarted = false
                    var moveTraveled = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        if (!event.changes.any { it.pressed }) {
                            if (moveStarted) {
                                currentOnMoveDragEnd()
                            } else {
                                currentOnClick(cellId, false, false, true)
                                if (onTitle) currentOnDoubleClick()
                            }
                            break
                        }
                        val change =
                            event.changes.firstOrNull { it.id == secondDown.id }
                                ?: event.changes.first()
                        moveTraveled += change.positionChange().getDistance()
                        if (!moveStarted && moveTraveled > touchSlop) {
                            moveStarted = true
                            currentOnMoveDragStart()
                        }
                        if (moveStarted) {
                            change.consume()
                            windowYOf(change)?.let { currentResolveRowAt(it) }
                                ?.let { (occ, before) ->
                                    currentOnMoveDropHover(occ.cellId, before, occ.renderVia)
                                }
                        }
                    }
                }
            }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        if (moveDropBefore) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = (depth * INDENT_STEP_DP).dp)
                    .height(2.dp)
                    .background(SheetColors.activeBorder),
            )
        }
        Row(
            modifier = Modifier
                // The root strip too (user rule 2026-10-20): as wide as every other row, so the row on top is a wide
                // target — one quick click on it selects the root and scrolls the tree to its top.
                .fillMaxWidth()
                // PRD §2: guide-lines on the left illustrate the parent-child hierarchy.
                .taskSheetGuideLines(depth)
                .padding(start = (depth * INDENT_STEP_DP).dp)
                .defaultMinSize(minHeight = if (compact) COMPACT_ROW_MIN_HEIGHT else minHeight)
                .then(if (parts != null) Modifier.widthIn(min = minRowWidth) else Modifier)
                // EVERY row reports its band — the root strip, a placeholder and the cell being edited
                // included — so the tree can tell where any row is: its pinned parent row may be any of
                // them. Only the drag and the reveal read these, both through the occurrences they walk.
                .onGloballyPositioned { coords ->
                    val top = coords.positionInWindow().y
                    onRowBounds(VisibleOccurrence(cellId, renderVia), top, top + coords.size.height)
                }
                // User rule 2026-11-16: hovered and not selected, the very light grey ([hoverFill]).
                .tracksHover(cellHovered)
                .background(cellBackground)
                .then(cellBorder)
                .then(if (addedOutlined) Modifier.addedOutline() else Modifier)
                .then(selectionPointerModifier())
                .then(contextMenuModifier(enabled = hasContextMenu, key = cellId) { contextMenuOpen = true })
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
          // The row rests on the sheet, so what it draws — its own columns and the slots other windows hand
          // it — reads the sheet's colours: [onTaskCell] falls back to them on a null foreground.
          CompositionLocalProvider(org.example.project.ui.LocalTaskCellForeground provides null) {
            // PRD §13 right-click contextual menu on a populated cell.
            if (cellMenu != null) {
                // User rule 2026-11-12: the menu is a Search window of its entries, its bar taking typing — so, the user's
                // choice, the press that closes it is its own (PRD §13 had it reach the cell under it).
                org.example.project.ui.ActionMenu("task cell menu",
                    open = contextMenuOpen,
                    onDismiss = { contextMenuOpen = false },
                    actions = taskCellMenuActions(cellMenu),
                    // At the pointer where the row is a list's, as wide as the list (the Search window's).
                    atPointer = org.example.project.ui.LocalRowMenusAtPointer.current,
                )
            }
            val arrowPart: @Composable () -> Unit = {
                if (showExpandArrow) {
                    TaskSheetExpandArrow(
                        hasChildren = hasChildren,
                        expanded = expanded,
                        onToggle = onToggleExpand,
                        color = onTaskColor ?: MaterialTheme.colorScheme.onSurfaceVariant,
                        background = taskColor,
                    )
                    Spacer(Modifier.width(4.dp))
                } else if (taskColor != null) {
                    // No arrow to sit under (a relative-priority chain link): the task's colour as a bare swatch.
                    Box(Modifier.size(width = 8.dp, height = 20.dp).taskSwatch(taskColor))
                    Spacer(Modifier.width(4.dp))
                }
            }
            val rowPadPx = with(LocalDensity.current) { 8.dp.roundToPx() }
            // User rule 2026-11-22: the parts the Search window's "Row layout" lists, in its order. Only the order and
            // the choice are the layout's: each part is the very drawing the default row makes of it.
            val partsRow: @Composable (
                @Composable () -> Unit,
                (@Composable () -> Unit)?,
                (@Composable () -> Unit)?,
                (@Composable () -> Unit)?,
                (@Composable () -> Unit)?,
            ) -> Unit = { title, percent, minTime, categories, inputs ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.onSizeChanged { onPartsWidth?.invoke(it.width + rowPadPx) },
                ) {
                    parts.orEmpty().forEach { part ->
                        when (part) {
                            SearchDomain.RowPart.Kind -> rowLeading?.invoke(this)
                            SearchDomain.RowPart.Arrow -> arrowPart()
                            // A quota's, not a task's.
                            SearchDomain.RowPart.Progression -> Unit
                            SearchDomain.RowPart.RelativePriority ->
                                if (relativePriorityLabel != null) {
                                    Text(
                                        text = relativePriorityLabel,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = onTaskColor ?: MaterialTheme.colorScheme.onSurfaceVariant,
                                        softWrap = false,
                                        modifier = Modifier
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                                onClick = onOpenRelativePriority,
                                            )
                                            .padding(horizontal = 6.dp),
                                    )
                                }
                            SearchDomain.RowPart.Title -> title()
                            SearchDomain.RowPart.Path -> afterTitle?.invoke()
                            SearchDomain.RowPart.Priority -> percent?.invoke()
                            SearchDomain.RowPart.MinimumTime -> minTime?.invoke()
                            SearchDomain.RowPart.Categories -> categories?.invoke()
                            SearchDomain.RowPart.Inputs -> inputs?.invoke()
                            SearchDomain.RowPart.NotInTree -> rowTrailing?.invoke(cellId)
                            // User 2026-11-29: the parts every row has that are a text - the Search window says them.
                            SearchDomain.RowPart.Detail, SearchDomain.RowPart.Id, SearchDomain.RowPart.CategoryGiven, SearchDomain.RowPart.AddedIn ->
                                partText?.invoke(part)?.let { text ->
                                    Text(
                                        text = text,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = onTaskColor ?: MaterialTheme.colorScheme.onSurfaceVariant,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 6.dp),
                                    )
                                }
                        }
                    }
                }
            }
            if (parts == null) {
                rowLeading?.invoke(this)
                arrowPart()
            }
            if (compact) {
                // Nothing after the arrow: the root strip is the arrow and the space around it.
            } else if (isEditing) {
                // PRD §4: **the field's TEXT is the session's draft, and it is reconciled HERE — during
                // composition — never from a SideEffect.** `displayTitle` IS `editSession.draftText` for the
                // row being edited, so the only thing the field owns is its CARET; that is why this is
                // seeded from the draft rather than from nothing, and why a mismatch is repaired before the
                // value reaches `BasicTextField` rather than after.
                //
                // A SideEffect could only publish the draft on the NEXT frame, and the field is focusable in
                // between (the effect that calls `editFocusRequester.requestFocus()` runs on this one). Every
                // key pressed inside that gap is applied by the field to the buffer it was COMPOSED with, so
                // it overwrote letters the session already held. Two gaps made that happen, and both close
                // here:
                //   - the field's FIRST composition used to hand `BasicTextField` an EMPTY value while the
                //     session already carried the letter that opened it — plus every letter
                //     `SchedulerReducer.reduceBeginEdit` absorbed after it — so the first key that reached
                //     the focused field replaced the whole burst. That is the "the first letters are not
                //     caught" a busy frame produces, and the reducer alone could never fix it: it had the
                //     letters, the field just never asked.
                //   - a key the tree absorbed into the live session while the caret was still on its way to
                //     the field (`TaskTreeView`'s `treeSelfFocused` branch) is one the field's buffer has
                //     never seen; composing off the draft is what lets the very next composition carry it.
                var textFieldValue by remember(cellId) {
                    mutableStateOf(
                        TextFieldValue(text = displayTitle, selection = TextRange(displayTitle.length)),
                    )
                }
                if (textFieldValue.text != displayTitle) {
                    // The draft moved without the field (an absorbed keystroke, a title suggestion, an undo).
                    // The caret goes to the end, which is where the typing that moved it left off.
                    textFieldValue =
                        TextFieldValue(
                            text = displayTitle,
                            selection = TextRange(displayTitle.length),
                        )
                }
                val editTitle: @Composable () -> Unit = {
                    // PRD §2: the same priority text column and red overflow arrow apply in Edit Mode.
                    Box(
                        modifier = Modifier
                            .then(titleWidth)
                            .defaultMinSize(minHeight = 20.dp)
                            .taskSheetTitleBounds(titleBounds)
                            .outsidePressPart(editRegion)
                            .onGloballyPositioned { editFieldBounds = it.boundsInWindow() },
                        contentAlignment = Alignment.CenterStart,
                    ) {
                    BasicTextField(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 20.dp)
                            .focusRequester(editFocusRequester)
                            // Only tells the effect above whether this field is the one holding the focus it
                            // may have to release. Losing focus never ends the session (PRD §4).
                            .onFocusChanged { editFieldFocused = it.isFocused }
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                if (event.key == Key.Delete && !event.isCtrlPressed && !event.isMetaPressed) {
                                    return@onPreviewKeyEvent false
                                }
                                when {
                                    event.key == Key.Enter &&
                                        (event.isCtrlPressed || event.isMetaPressed) -> {
                                        val selection = textFieldValue.selection
                                        val insertAt = selection.min
                                        val newText =
                                            buildString {
                                                append(textFieldValue.text.substring(0, insertAt))
                                                append('\n')
                                                append(textFieldValue.text.substring(selection.max))
                                            }
                                        textFieldValue =
                                            TextFieldValue(
                                                text = newText,
                                                selection = TextRange(insertAt + 1),
                                            )
                                        onTextChange(newText)
                                        true
                                    }
                                    event.key == Key.DirectionUp -> {
                                        val lineStart = textFieldValue.text.lastIndexOf('\n', textFieldValue.selection.min - 1)
                                        if (lineStart < 0) {
                                            textFieldValue =
                                                textFieldValue.copy(
                                                    selection = TextRange(0),
                                                )
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                    event.key == Key.DirectionDown -> {
                                        val text = textFieldValue.text
                                        val cursor = textFieldValue.selection.max
                                        val nextBreak = text.indexOf('\n', cursor)
                                        if (nextBreak < 0) {
                                            textFieldValue =
                                                textFieldValue.copy(
                                                    selection = TextRange(text.length),
                                                )
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                    event.key == Key.Enter && event.isShiftPressed -> {
                                        onExitEdit(EditExitNavigation.Up)
                                        true
                                    }
                                    event.key == Key.Enter -> {
                                        onExitEdit(EditExitNavigation.Down)
                                        true
                                    }
                                    event.key == Key.Tab && event.isShiftPressed -> {
                                        onExitEdit(EditExitNavigation.Up)
                                        true
                                    }
                                    event.key == Key.Tab -> {
                                        onExitEdit(EditExitNavigation.TabToChild)
                                        true
                                    }
                                    else -> false
                                }
                            },
                        value = textFieldValue,
                        onValueChange = { newValue ->
                            textFieldValue = newValue
                            onTextChange(newValue.text)
                        },
                        textStyle = textStyle,
                        cursorBrush = SolidColor(SheetColors.activeBorder),
                        decorationBox = { innerTextField ->
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                innerTextField()
                            }
                        },
                    )
                        if (textOverflow || titleSqueezed) {
                            Text(
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .background(cellBackground),
                                text = "▸",
                                style = MaterialTheme.typography.bodySmall,
                                color = SheetColors.overflowArrow,
                            )
                        }
                    }
                }
                // User rule 2026-11-04: the cell IS the search bar of its rectangle's Search window ([editPopup]), so it
                // has the bar's cross — the same code, the bar's rule: it empties the draft, and the caret stays in the
                // cell. Just after the title's column, at the cell's right: inside the column it wrapped or covered a
                // title as wide as the column.
                val editTitleAndCross: @Composable () -> Unit =
                    if (editPopup == null) editTitle
                    else {
                        {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                editTitle()
                                org.example.project.ui.SearchBarCross(textFieldValue.text) {
                                    textFieldValue = TextFieldValue("")
                                    onTextChange("")
                                    fieldRefocusRequests++
                                }
                                // User rule 2026-11-04: and the bar's configurations arrow, after the cross — the Edit
                                // Mode's Search window's configuration ([CellEditPopupHost.searchConfig]).
                                val popups = org.example.project.ui.LocalCellEditPopupHost.current
                                val shown = popups?.request?.namingSource
                                if (popups != null && shown != null) {
                                    org.example.project.ui.ConfigurationTreeArrow(
                                        state = shown,
                                        config = popups.withDraft(textFieldValue.text),
                                        openedConfig = popups.opened,
                                        onConfigChange = { next ->
                                            popups.change(next, textFieldValue.text) { draft ->
                                                textFieldValue = TextFieldValue(draft, androidx.compose.ui.text.TextRange(draft.length))
                                                onTextChange(draft)
                                            }
                                        },
                                        nowMillis = org.example.project.ui.LocalAppNowMillis.current,
                                        windows = emptyList(),
                                        claudeLogs = org.example.project.claudelogs.ClaudeLogCatalog.EMPTY,
                                    )
                                }
                            }
                        }
                    }
                if (parts != null) {
                    // In Edit Mode the row's figures step aside, as in the default row.
                    partsRow(editTitleAndCross, null, null, null, inputFields)
                } else if (afterTitle != null) {
                    TitleThenSection(editTitleAndCross, afterTitle, afterTitleMinWidth)
                } else {
                    editTitleAndCross()
                    Spacer(Modifier.weight(1f))
                }
            } else {
                // PRD §2 Priority Display: the text occupies a column whose width is shared by the
                // whole sublist (so percentages line up); the percentage sits just after it. When
                // the text exceeds the column it is clipped and a little red arrow marks the
                // hidden overflow on the right.
                val viewTitle: @Composable () -> Unit = {
                    Box(
                        modifier = Modifier
                            .then(titleWidth)
                            .defaultMinSize(minHeight = 20.dp)
                            .taskSheetTitleBounds(titleBounds),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            modifier = Modifier.fillMaxWidth(),
                            text = highlightedTitle(displayTitle, searchRanges),
                            style = textStyle,
                            softWrap = false,
                            overflow = TextOverflow.Clip,
                        )
                        if (textOverflow || titleSqueezed) {
                            Text(
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .background(cellBackground),
                                text = "▸",
                                style = MaterialTheme.typography.bodySmall,
                                color = SheetColors.overflowArrow,
                            )
                        }
                    }
                }
                // PRD §5: the percentage occupies a fixed-width column; clicking it opens the sub-list's
                // priority-weight window (the editable table plus a chart of the sub-list's priorities),
                // and RIGHT-clicking it opens the percentage's own two-option menu instead of the cell's
                // "edit / copy / deep copy" one — the press is consumed here so the row never sees it.
                // User 2026-12-01: in a tree drawn in a Search window, the click opens the weights in a pop-up stuck to the
                // percentage ([org.example.project.ui.WeightsPopup]), as does the menu's "priority weights" ([weightsAsk]).
                val weightsPopups = org.example.project.ui.LocalWeightsPopup.current?.takeIf { priorityLabel != null && it.has(cellId) }
                var weightsAsk by remember { mutableStateOf(0) }
                val percentPart: @Composable () -> Unit = {
                org.example.project.ui.WithWeightsPopup(weightsPopups, cellId, weightsAsk) {
                Box(
                    modifier = Modifier
                        .width(if (org.example.project.ui.LocalTightRowColumns.current) org.example.project.ui.TIGHT_PERCENT_WIDTH else PERCENT_COLUMN_WIDTH)
                        .then(
                            if (priorityLabel != null) {
                                Modifier
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        // The pop-up opens on the release ([org.example.project.ui.HoverPopupRow]).
                                        onClick = if (weightsPopups != null) ({}) else onTogglePriorityWeights,
                                    )
                                    .then(contextMenuModifier(enabled = true, key = cellId) { priorityMenuOpen = true })
                            } else {
                                Modifier
                            }
                        )
                        .padding(start = 8.dp),
                ) {
                    if (priorityLabel != null) {
                        Text(
                            text = priorityLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        // Same rule as the row's own menu: dismissed by the app-root observer, so the
                        // press that closes it still selects whatever it landed on.
                        // User rule 2026-11-12: the menu is a Search window of its entries.
                        org.example.project.ui.ActionMenu("priority column menu",
                            open = priorityMenuOpen,
                            onDismiss = { priorityMenuOpen = false },
                            actions = listOf(
                                org.example.project.ui.MenuAction("relative priority") { onOpenRelativePriority() },
                                org.example.project.ui.MenuAction("priority weights") {
                                    if (weightsPopups != null) weightsAsk++ else onTogglePriorityWeights()
                                },
                            ),
                        )
                    }
                }
                }
                }
                // PRD §10: the task's minimum-time field sits just to the right of the percentage. It
                // shows as a plain label until clicked, then expands into an input field with
                // increment/decrement arrows.
                val minTimePart: @Composable () -> Unit = {
                    if (showMinTime && priorityLabel != null) {
                        if (minTimeEditing) {
                            MinTimeInputCell(minutes = minMinutes, onSet = onSetMinTime)
                        } else {
                            MinTimeDisplayCell(minutes = minMinutes, onClick = onActivateMinTime)
                        }
                    }
                }
                // PRD §5: the categories field, in its own column after the minimum time. Only a
                // populated cell has one — an empty placeholder holds no task to label, exactly as it
                // shows no percentage and no minimum time.
                val categoriesPart: @Composable () -> Unit = { if (priorityLabel != null) categoryCell?.invoke() }
                if (parts != null) {
                    partsRow(viewTitle, percentPart, minTimePart, categoriesPart, inputFields)
                } else {
                    if (afterTitle != null) TitleThenSection(viewTitle, afterTitle, afterTitleMinWidth) else viewTitle()
                    percentPart()
                    minTimePart()
                    categoriesPart()
                    // PRD §4: the default sub-tree's switch, in its own column after the minimum time so both
                    // trees line up down every column they share. Nothing in the account's own tree.
                    rowTrailing?.invoke(cellId)
                    if (afterTitle == null) Spacer(Modifier.weight(1f))
                }
            }
            rowContent?.invoke()
          }
        }
        if (moveDropAfter) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = (depth * INDENT_STEP_DP).dp)
                    .height(2.dp)
                    .background(SheetColors.activeBorder),
            )
        }
        if (isEditing) {
            // [editMenus] (the rows that name a task outside the tree) render directly below the cell without
            // a background or a border of their own. The box only supplies indentation; a row with no menu to
            // show renders nothing in it, so the row below is pushed down only while a menu is visible.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = (depth * INDENT_STEP_DP).dp)
                    .outsidePressPart(editRegion),
            ) {
                editMenus?.invoke { fieldRefocusRequests++ }
            }
            editPopup?.invoke({ fieldRefocusRequests++ }, { editFieldBounds }, editRegion)
        }
    }
}

/**
 * A right-click (secondary button) opens a contextual menu — the cell's own ("edit task" / "copy" / "deep copy" /
 * "add default sub-tree")
 * on the row, the two-option one on the priority-percentage column (PRD §5), and the "go to task" one on an
 * **id row of Edit Mode's Tasks menu** (PRD §4, `org.example.project.ui.EditMenuRow`). Returns a
 * no-op modifier
 * when [enabled] is false, so only eligible targets react. It selects nothing (docs/general/window_row.md § *Row selection*). [onOpen]
 * flips the local menu-visible flag. The press is consumed, which both keeps the freshly opened menu from
 * being dismissed by its own click and stops the row's handler re-opening the cell menu underneath the
 * percentage's (children are dispatched to first, so the inner menu wins that column) — and, on a menu row,
 * is what keeps a right-click from also *picking* the id it opened the menu on.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal fun contextMenuModifier(
    enabled: Boolean,
    /**
     * Identity of the thing the gesture speaks for — the cell id on a task row. The captured lambdas are
     * only re-captured when this changes, so a composition slot reused for another cell must say so or the
     * gesture keeps opening (and selecting) the cell that slot used to hold.
     */
    key: Any? = Unit,
    pass: PointerEventPass = PointerEventPass.Main,
    onOpen: () -> Unit,
): Modifier {
    if (!enabled) return Modifier
    return Modifier.pointerInput(key, pass) {
        awaitPointerEventScope {
            while (true) {
                var press = awaitPointerEvent(pass)
                while (press.type != PointerEventType.Press) {
                    press = awaitPointerEvent(pass)
                }
                // A right-click the percentage column already answered arrives here with its changes
                // consumed: that column's menu REPLACES the cell's, so the row must let it pass.
                if (press.buttons.isSecondaryPressed && press.changes.none { it.isConsumed }) {
                    // Consume so the freshly opened menu isn't dismissed by this same click.
                    press.changes.forEach { it.consume() }
                    onOpen()
                    continue
                }
                // A finger has no secondary button: a long-press is its right-click (`docs/PLATFORMS.md`). An
                // inner menu that already answered it has consumed the press, exactly as for the mouse.
                val down = press.changes.singleOrNull()?.takeIf { !it.isConsumed } ?: continue
                if (awaitTouchLongPress(down) == TouchPressOutcome.Held) {
                    onOpen()
                    consumeUntilUp()
                }
            }
        }
    }
}

/**
 * PRD §7 *Search*: a cell's title and the section after it, sharing the row's free width with **the title
 * first**. The title is measured first and allowed everything but the section's minimum; the section takes what
 * is left, never less than [sectionMinWidth]. A [Row] cannot say this: it measures its unweighted children
 * first and gives a weighted one what remains — the section vanished to nothing behind a long title.
 */
@Composable
private fun RowScope.TitleThenSection(
    title: @Composable () -> Unit,
    section: @Composable () -> Unit,
    sectionMinWidth: Dp,
) {
    Layout(contents = listOf(title, section), modifier = Modifier.weight(1f)) { (titleM, sectionM), constraints ->
        // No maximum width — a parent sized by its content's INTRINSIC width (a drop-down, a tree cell's edit menus)
        // asks how wide the row would be, and a sideways-scrolling one offers no bound at all. There is no free width
        // to share then: the title takes what it needs and the section what IT needs (never less than its minimum),
        // and the row is exactly that wide. Reading the unbounded maximum as a width made the section
        // "infinity − the title" wide: "Can't represent a width of 2147483563 … in Constraints" (anomaly 2026-10-03,
        // an id suggestion list's task row).
        if (!constraints.hasBoundedWidth) {
            val titleP = titleM.first().measure(Constraints(maxHeight = constraints.maxHeight))
            val wanted = maxOf(sectionMinWidth.roundToPx(), sectionM.first().maxIntrinsicWidth(titleP.height))
            val sectionP = sectionM.first().measure(Constraints.fixedWidth(wanted).copy(maxHeight = constraints.maxHeight))
            val height = maxOf(titleP.height, sectionP.height)
            return@Layout layout(titleP.width + sectionP.width, height) {
                titleP.place(0, (height - titleP.height) / 2)
                sectionP.place(titleP.width, (height - sectionP.height) / 2)
            }
        }
        val width = constraints.maxWidth
        val minSection = sectionMinWidth.roundToPx().coerceAtMost(width)
        val titleP =
            titleM.first().measure(Constraints(maxWidth = (width - minSection).coerceAtLeast(0), maxHeight = constraints.maxHeight))
        val sectionWidth = (width - titleP.width).coerceAtLeast(minSection)
        val sectionP =
            sectionM.first().measure(Constraints(minWidth = sectionWidth, maxWidth = sectionWidth, maxHeight = constraints.maxHeight))
        val height = maxOf(titleP.height, sectionP.height)
        layout(width, height) {
            titleP.place(0, (height - titleP.height) / 2)
            sectionP.place(titleP.width, (height - sectionP.height) / 2)
        }
    }
}

/**
 * User rule 2026-11-25: *"Unify the right-click menu of all the rows of the app."* **The entries of a row's right-click
 * menu, in their order** — the ONE list of them, used by the tree's cells, the Search window's task rows, its element rows
 * and the children under an element's arrow, so no two rows offer different things. User rule 2026-11-12: the menu is a
 * Search window of them ([org.example.project.ui.ActionMenu]). What only some rows can do is greyed, never hidden, but
 * "start this task now" and "edit task", which name one task's own window or plan. "go to calendar", "go to task tree"
 * and "add default sub-tree" are a task's actions in the actions section, never on the menu (user rule 2026-11-25).
 */
internal fun taskCellMenuActions(cellMenu: TaskCellMenuActions): List<org.example.project.ui.MenuAction> =
    buildList {
        // PRD §13: only offered on a schedulable leaf — a parent task is never placed.
        cellMenu.onStartNow?.let { add(org.example.project.ui.MenuAction("start this task now", onClick = it)) }
        // PRD §7 Search (user rule 2026-10-01): a result row's menu ADDS its element to the window's added elements, in the
        // place "edit task" has elsewhere — the row is already in the window that edits it.
        cellMenu.onAdd?.let { add(org.example.project.ui.MenuAction("add", onClick = it)) }
        // ... and the same, emptying the added elements first: they become what this adds (user rule 2026-10-01).
        cellMenu.onAddReplacing?.let { add(org.example.project.ui.MenuAction(ADD_REPLACING_LABEL, onClick = it)) }
        addAll(cellMenu.extra)
        // User 2026-12-29: greyed where every DAG was read already: another round would find the same.
        cellMenu.dagRound?.let { of ->
            val go = of()
            add(org.example.project.ui.MenuAction(org.example.project.scheduler.domain.ContextDomain.DAG_ROUND_ENTRY, enabled = go != null) { go?.invoke() })
        }
        // User 2026-11-28: what a new user right-clicks a task for first, each naming the key that does it in the tree.
        cellMenu.onRename?.let { add(org.example.project.ui.MenuAction(RENAME_LABEL, onClick = it)) }
        cellMenu.onAddSubTask?.let { add(org.example.project.ui.MenuAction(ADD_SUB_TASK_LABEL, onClick = it)) }
        // User 2026-12-28: tasks are kept apart by a category sub-list alone, made here of the selected ones or of the row and those beside it.
        cellMenu.oneAtATime?.let { of ->
            val put = of()
            add(org.example.project.ui.MenuAction(org.example.project.scheduler.domain.ContextDomain.ONE_AT_A_TIME_ENTRY, enabled = put != null) { put?.invoke() })
        }
        cellMenu.onDelete?.let { add(org.example.project.ui.MenuAction(DELETE_LABEL, onClick = it)) }
        // PRD §13: named "edit task" — the calendar's panel menu offers the very same window beside its own panel "Edit"
        // (PRD §8), so the two surfaces must not call it two things.
        cellMenu.onEdit?.let { add(org.example.project.ui.MenuAction("edit task", onClick = it)) }
        // User rule 2026-11-25: Ctrl+C on any row copies its id; the entry names the chord.
        add(org.example.project.ui.MenuAction(COPY_ID_LABEL, enabled = cellMenu.onCopyId != null) { cellMenu.onCopyId?.invoke() })
        add(org.example.project.ui.MenuAction(COPY_PATH_LABEL, enabled = cellMenu.onCopyPath != null) { cellMenu.onCopyPath?.invoke() })
        // User 2026-11-27: a row of an actions section shows its deep copy's rows while the entry is hovered, pinned by a click.
        // User 2026-11-27: any other row, over itself ([TaskCellMenuActions.self]).
        val deepCopyPopup = cellMenu.deepCopyPopup
            ?: cellMenu.self.takeIf { cellMenu.onDeepCopy == null }?.let { self -> { org.example.project.ui.SubRowDeepCopy(remember { self() }) } }
        if (deepCopyPopup != null) add(org.example.project.ui.MenuAction(DEEP_COPY_LABEL, hoverPopup = deepCopyPopup) {})
        else add(org.example.project.ui.MenuAction(DEEP_COPY_LABEL, enabled = cellMenu.onDeepCopy != null) { cellMenu.onDeepCopy?.invoke() })
        // User 2026-11-26: "collapse", its row holding the level from which the children stay as they are.
        add(
            org.example.project.ui.MenuAction(
                COLLAPSE_LABEL, enabled = cellMenu.onCollapse != null, trailing = { CollapseLevelField() },
            ) { cellMenu.onCollapse?.invoke(collapseKeepLevels.value) },
        )
    }

/**
 * User 2026-11-26: **the level of the menu's "collapse"** ([SearchDomain.collapses]) — how many levels from the row stay as
 * they are: 0 (the default) closes the row and all under it, 1 keeps the row open on its children and closes them. One
 * for the app, kept while it runs.
 */
internal val collapseKeepLevels = androidx.compose.runtime.mutableStateOf(SearchDomain.COLLAPSE_DEFAULT_LEVEL)

/** The field on the "collapse" row ([collapseKeepLevels]); a press in it is the field's, never the entry's. */
@Composable
private fun CollapseLevelField() {
    var text by remember { mutableStateOf(collapseKeepLevels.value.toString()) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("level", style = MaterialTheme.typography.labelSmall)
        org.example.project.ui.OutlinedTextField(
            value = text,
            onValueChange = { raw ->
                text = raw.filter { it.isDigit() }.take(3)
                // Emptied while typing: the default until a number is typed.
                collapseKeepLevels.value = text.toIntOrNull() ?: SearchDomain.COLLAPSE_DEFAULT_LEVEL
            },
            singleLine = true,
            modifier = Modifier.width(56.dp),
        )
    }
}

/** The row menu's entries every row shows ([taskCellMenuActions]), each greyed where the row has nothing to do. */
const val COPY_ID_LABEL: String = "copy id (ctrl c)"
const val COPY_PATH_LABEL: String = "copy path"
const val DEEP_COPY_LABEL: String = "deep copy"
const val COLLAPSE_LABEL: String = "collapse"

/** User 2026-11-28: the tree row's own edits, where its keys alone did them (Enter, the arrow, Delete). */
const val RENAME_LABEL: String = "rename (enter)"
const val ADD_SUB_TASK_LABEL: String = "add a sub-task"
const val DELETE_LABEL: String = "remove from this list (del)"

/**
 * PRD §13 the actions of a row's right-click contextual menu ([taskCellMenuActions]). Bundled so a row either has the
 * whole menu or none of it. A null action is an entry greyed (or, for [onStartNow] and [onEdit], absent).
 */
internal class TaskCellMenuActions(
    /** Null when the row's task is not a schedulable leaf, or the row is no task's: a parent task is never placed. */
    val onStartNow: (() -> Unit)?,
    /**
     * PRD §13 **"edit task"** — null on the PRD §2 root row, the one row with a menu but no task to edit, and on a
     * Search row, which is in the window that edits it.
     */
    val onEdit: (() -> Unit)?,
    /**
     * User rule 2026-11-25 **"copy id (ctrl c)"** — the row's id: a task's in the reference shape a paste turns back
     * into "point this cell at that task", any other element's its key. Ctrl+C's own gesture, named in the row so the
     * chord is discoverable. Null on a row standing for no element (an empty placeholder).
     */
    val onCopyId: (() -> Unit)?,
    /** User rule 2026-11-25 **"copy path"**: the titles of the row's ancestors as drawn, root first. */
    val onCopyPath: (() -> Unit)?,
    /** Null (greyed) for a Search row whose task no live cell holds, and for an element that is no task. */
    val onDeepCopy: (() -> Unit)?,
    /**
     * User 2026-11-26 **"collapse"**: given how many levels from the row stay as they are ([SearchDomain.collapses]: 0, the
     * row and all under it close; 1, the row stays open on its children, which close). Null when nothing is under it.
     */
    val onCollapse: ((Int) -> Unit)?,
    /** PRD §7 Search: "add" — the element into the Search window's added elements; null everywhere else. */
    val onAdd: (() -> Unit)? = null,
    /** PRD §7 Search: [onAdd] with every element added before removed from the added elements; null elsewhere. */
    val onAddReplacing: (() -> Unit)? = null,
    /**
     * Entries of the surface the row stands in, where "add" stands elsewhere: an added element's "remove" (user rule
     * 2026-11-13), a row a lateral window still owns its "open in …".
     */
    val extra: List<org.example.project.ui.MenuAction> = emptyList(),
    /**
     * User 2026-11-27 (*"Shouldn't the deep copy open a window to select what kind of deep copy I want?"*): what "deep copy"
     * shows while hovered — the "Deep copy" rows of a row of an actions section ([org.example.project.ui.SubRowDeepCopy]).
     * Null: [onDeepCopy] runs on a click.
     */
    val deepCopyPopup: (@Composable () -> Unit)? = null,
    /**
     * User 2026-11-27 (*"'deep copy' must work on any row in the app, right?"*): **the row itself**, for a row with no deep
     * copy of its own — its title and the keys it stands for; "deep copy" then shows the "Deep copy" rows over it alone.
     */
    val self: (() -> org.example.project.ui.SubRowSpec)? = null,
    /** User 2026-11-28 **"rename (enter)"**: the row in Edit Mode, renaming its task. Null (absent) where the row has none. */
    val onRename: (() -> Unit)? = null,
    /** User 2026-11-28 **"add a sub-task"** ([SchedulerIntent.AddSubTask]). Null (absent) where the row has none. */
    val onAddSubTask: (() -> Unit)? = null,
    /**
     * User 2026-12-28 **"one at a time (category sub-list)"**: what it does to the tasks selected, or to the row's and those beside it, asked as the
     * menu opens ([org.example.project.scheduler.domain.ElementCategories.oneAtATime]); null, greyed, where nothing is to do.
     */
    val oneAtATime: (() -> (() -> Unit)?)? = null,
    /** User 2026-12-29: one more round of the minimum-node DAG's search ([org.example.project.scheduler.domain.TaskDag]), on the root row; null, greyed, where it could find nothing else. */
    val dagRound: (() -> (() -> Unit)?)? = null,
    /** User 2026-11-28 **"remove from this list (del)"** (was "delete", user rule 2026-12-01): what Delete does to the selection ([SchedulerIntent.EmptySelectedCells]) — the rows go, their tasks stay. */
    val onDelete: (() -> Unit)? = null,
)


/** The Search window's row-menu entry that adds while removing every other added element — one name in both menus. */
const val ADD_REPLACING_LABEL: String = "add and remove the others"

/**
 * PRD §8 "go to calendar", provided once by `App` to every surface that draws a task cell's menu (the tree, its
 * Search sub-trees, the Search window's task rows) rather than threaded through each: [reach] says how the entry is
 * offered for a task ([CalendarLockDomain.reach], on the live state), [go] opens the calendar locked on it.
 */
class CalendarGoTo(val reach: (TaskId) -> CalendarLockDomain.Reach, val go: (TaskId) -> Unit)

val LocalCalendarGoTo = staticCompositionLocalOf<CalendarGoTo?> { null }

/**
 * PRD §13 Edition Window: the floating "edit task" editor opened from a cell's contextual menu (and from a
 * calendar task panel's, PRD §8), in three
 * sections — the no-screen switch, the schedule unit, and the task's text document. The first two only
 * exist for a schedulable leaf task ([isLeaf]); a parent task gets the text section alone.
 *
 * Schedule unit: the entries listed vertically — each a title field plus a spanning-time field with
 * increment/decrement buttons, a bin (remove) and a plus (insert above); a single trailing plus appends.
 * The Save button is disabled while the summed spanning times exceed the task's minimum time
 * ([SchedulerDomain.canSaveScheduleUnit]).
 */
/**
 * PRD §13 the schedule unit's entries, edited: each a title field plus a spanning-time field with increment/decrement
 * buttons, a bin (remove) and a plus (insert above); a single trailing plus appends. The one drawing of them — the
 * task edit window's section and the Search window's action over several tasks.
 */
@Composable
internal fun ScheduleUnitEditor(entries: List<ScheduleUnitEntry>, onChange: (List<ScheduleUnitEntry>) -> Unit) {
    entries.forEachIndexed { index, entry ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OutlinedTextField(
                value = entry.title,
                onValueChange = { newTitle -> onChange(entries.toMutableList().also { it[index] = entry.copy(title = newTitle) }) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = entry.spanMinutes.toString(),
                onValueChange = { raw ->
                    val parsed = raw.filter { it.isDigit() }.toIntOrNull() ?: 0
                    onChange(entries.toMutableList().also { it[index] = entry.copy(spanMinutes = parsed) })
                },
                singleLine = true,
                modifier = Modifier.width(72.dp),
            )
            Column {
                WeightStepButton("+") {
                    onChange(entries.toMutableList().also { it[index] = entry.copy(spanMinutes = entry.spanMinutes + 1) })
                }
                WeightStepButton("−") {
                    onChange(
                        entries.toMutableList().also {
                            it[index] = entry.copy(spanMinutes = (entry.spanMinutes - 1).coerceAtLeast(0))
                        },
                    )
                }
            }
            // Bin: remove this pair.
            TextButton(onClick = { onChange(entries.toMutableList().also { it.removeAt(index) }) }) { Text("🗑") }
            // Plus: insert a new pair above this one.
            TextButton(onClick = { onChange(entries.toMutableList().also { it.add(index, ScheduleUnitEntry("", 0)) }) }) {
                Text("+")
            }
        }
    }
    // Trailing single plus: append a new pair at the end of the list.
    TextButton(onClick = { onChange(entries + ScheduleUnitEntry("", 0)) }) { Text("+ add step") }
}

/**
 * `side-dev/README.md`'s resilience, as a field: a multiplier in `[0, 1]` typed as a **percentage**, which
 * is what it means — 0 % forbids the task inside a period of that kind, 100 % leaves it untouched.
 *
 * The text is local while it is being typed so a half-typed "1" does not snap to 1 %, and only a value that
 * parses is reported; anything else leaves the stored multiplier where it was.
 */
@Composable
private fun PercentField(value: Double, onValueChange: (Double) -> Unit) {
    var text by remember(value) { mutableStateOf(formatPercent(value)) }
    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            text = raw
            raw.trim().removeSuffix("%").trim().replace(',', '.').toDoubleOrNull()?.let {
                onValueChange(PeriodKinds.clamp(it / 100.0))
            }
        },
        singleLine = true,
        suffix = { Text("%") },
        modifier = Modifier.width(88.dp),
    )
}

/** A multiplier as a percentage with no trailing zeros — `0`, `50`, `12.5`. */
private fun formatPercent(value: Double): String {
    val pct = value * 100.0
    val rounded = kotlin.math.round(pct * 10.0) / 10.0
    return if (rounded == kotlin.math.floor(rounded)) rounded.toInt().toString() else rounded.toString()
}

/**
 * The task edit window's **Paths**: one row per place the task sits in the live tree — the path down to it, and a
 * ✕ that takes the task out of that list (not offered for its last place: deleting a task is the tree's blank
 * title) — then an "Add under…" field whose suggestions are the places the tree's rules let it go.
 */
@Composable
private fun TaskPathsSection(
    paths: List<TaskPathsDomain.Occurrence>,
    candidates: (String) -> List<TaskPathsDomain.Candidate>,
    titleSuggestions: (String) -> List<String>,
    onAddPath: (TaskId?) -> Unit,
    onRemovePath: (CellId) -> Unit,
) {
    Text("Paths", style = MaterialTheme.typography.labelMedium)
    if (paths.isEmpty()) {
        Text("In no place of the open task tree.", style = MaterialTheme.typography.bodySmall)
    }
    for (place in paths) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(place.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            if (paths.size > 1) org.example.project.ui.CrossButton { onRemovePath(place.cellId) }
        }
    }
    org.example.project.ui.AddUnderField(CellId("task-edit/add-under"), candidates, titleSuggestions, onAddPath)
    HorizontalDivider()
}

@Composable
internal fun TaskEditWindow(
    task: Task,
    isLeaf: Boolean,
    /**
     * `side-dev/README.md` § *Restrictive Period*: every kind of restrictive period the account knows —
     * the app's own plus the ones the user has defined
     * ([org.example.project.scheduler.state.SchedulerState.periodKinds]).
     *
     * All but one of them gets a row: **"inactivity" has no resilience to choose**, because it is where there is no
     * task ([PeriodKinds.isResilienceEditable]). The list
     * arrives whole so the *filter* lives here, next to the rows it governs, rather than at the call site.
     */
    periodKinds: List<String>,
    /**
     * The `+` beside the name field: define a new kind here and now. It is added to **every** task at the
     * default value `0` ([PeriodKinds.defaultResilience]) — a restrictive period restricts — so the new
     * period turns everybody away until its own edit window hands somebody a value above zero.
     */
    onAddPeriodKind: (String) -> Unit,
    /**
     * The ✎ on a period's row: open **that period's** edit window, which is where it is deleted and where
     * every task's resilience to it is handed out at once. This row shows one TASK's value for every kind;
     * that window shows one KIND's value for every task. It is a window about one kind, so opening it
     * dismisses this window — the price of the sort (see `ui/PopupWindows.kt`).
     */
    onEditPeriodKind: (String) -> Unit,
    onSave: (resilience: Map<String, Double>, entries: List<ScheduleUnitEntry>) -> Unit,
    onDismiss: () -> Unit,
    /**
     * PRD §13 **Paths** (user spec 2026-09-26): where the task sits in the live tree ([TaskPathsDomain]) and the
     * places it may be added under for a query. Null = no such section (a default sub-tree's task).
     */
    paths: List<TaskPathsDomain.Occurrence>? = null,
    pathCandidates: (query: String) -> List<TaskPathsDomain.Candidate> = { emptyList() },
    /** The task title suggestions of "Add under…" — every title the draft appears in, as in a tree cell. */
    pathTitleSuggestions: (draft: String) -> List<String> = { emptyList() },
    /** Put the task under this parent as well (null = the top level). Applied at once, one History Unit. */
    onAddPath: (parentTaskId: TaskId?) -> Unit = {},
    /** Take the task out of the list this cell is in. Applied at once, one History Unit. */
    onRemovePath: (CellId) -> Unit = {},
) {
    val minimumMinutes = task.minimumMinutes
    // The whole resilience map is edited here, kind by kind, and handed back on Save — one intent per kind
    // that actually moved, so an untouched window records nothing (PRD §6).
    var resilience by remember(task.id) { mutableStateOf(task.resilience) }
    var newKind by remember(task.id) { mutableStateOf("") }
    var entries by remember(task.id) { mutableStateOf(task.scheduleUnit) }
    val sum = SchedulerDomain.scheduleUnitSumMinutes(entries)
    // A parent task's schedule unit is not editable here, so it can never block its own Save.
    val canSave = !isLeaf || SchedulerDomain.canSaveScheduleUnit(entries, minimumMinutes)
    val frame = rememberWindowFrameState(TASK_EDIT_FRAME_ID)

    TransientPopupLayer(frame.id) {
        AppWindowFrame(
            title = task.title.ifBlank { "Task" },
            state = frame,
            onClose = onDismiss,
            sizeContext = org.example.project.scheduler.domain.ContextDomain.frameContextId("Task"),
            claimsKeyboard = true,
            modifier = Modifier.align(Alignment.Center),
            // docs/general/window_row.md: its content is rows of its Search window, a row per field.
            rows = listOfNotNull(
                org.example.project.ui.WindowRow("paths", "Where the task sits") {
                // Section 0: where the task sits, and where else it may go. Structural, so applied at once — each
                // add and each removal its own History Unit — rather than held for Save.
                if (paths != null) TaskPathsSection(paths, pathCandidates, pathTitleSuggestions, onAddPath, onRemovePath)
                }.takeIf { paths != null },
                org.example.project.ui.WindowRow("resilience", "Resilience to restrictive periods") {

                // Section 1 (leaf only): `side-dev/README.md` § *Restrictive Period* — this task's
                // RESILIENCE to each kind of restrictive period, and the place new kinds are defined.
                //
                // One row per kind, showing the multiplier as a percentage because that is what it means:
                // 0 % forbids the task inside such a period, 100 % leaves it untouched, and anything between
                // scales its priority percentage for as long as the period lasts. A kind the task has never
                // been given a value for shows that KIND's default, which is exactly what the absent override
                // means — nothing is written until the user moves it. That default is 0 % for a kind the user
                // defined (a restrictive period restricts), and 100 % for those that turn nobody away by themselves.
                //
                // Each row also carries a ✎ onto the PERIOD's own window: this section is one task and every
                // kind, that window is one kind and every task — which is the question you have the moment a
                // period is defined, since defining one turns everybody away. It is where a period is
                // deleted, too, the row's old × having said "remove this from this task".
                //
                // "inactivity" is NOT among them: it is where there is no task, so offering a field there
                // would be offering to write a number the app then ignores.
                //
                // "On screen" is a 0 % against "no screen", and that alone keeps a task out of the screen breaks, the hour
                // before bed and the night too, which all bring it ([SchedulerDomain.periodRefuses]): said under the rows.
                if (isLeaf) {
                    HorizontalDivider()
                    Text("Resilience to restrictive periods", style = MaterialTheme.typography.labelMedium)
                    Text(
                        "A multiplier on this task\u2019s priority inside a period of that kind: " +
                            "0 % forbids it there, 100 % leaves it untouched. A period also counts as the ones it brings: " +
                            "by default, 0 % to \u201cno screen\u201d forbids the eye breaks, the hour before bed and the night too.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    for (kind in periodKinds.filter(PeriodKinds::isResilienceEditable)) {
                        val current = PeriodKinds.resilienceFor(resilience, kind)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = kind,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            PercentField(
                                value = current,
                                onValueChange = { next ->
                                    // Written as an OVERRIDE only while it differs from the kind\u2019s own
                                    // default, so an untouched kind stays absent and a changed default reaches
                                    // every task that never moved it.
                                    resilience =
                                        if (next == PeriodKinds.defaultResilience(kind)) resilience - kind
                                        else resilience + (kind to next)
                                },
                            )
                            // The period itself is an object: this opens its own window, where it is
                            // deleted and where every task’s value for it is handed out together. Offered
                            // for the built-in "no on-screen task" too — it cannot be deleted, but "which
                            // tasks need a screen" is exactly the question that window answers.
                            TextButton(onClick = { onEditPeriodKind(kind) }) { Text("✎") }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedTextField(
                            value = newKind,
                            onValueChange = { newKind = it },
                            singleLine = true,
                            label = { Text("New kind of period") },
                            modifier = Modifier.weight(1f),
                        )
                        // The `+`: define the named period. It is added to every task at the default 0.
                        TextButton(
                            enabled = PeriodKinds.isUserDefined(PeriodKinds.normalize(newKind)) &&
                                periodKinds.none { it.equals(PeriodKinds.normalize(newKind), ignoreCase = true) },
                            onClick = {
                                onAddPeriodKind(newKind)
                                newKind = ""
                            },
                        ) { Text("+") }
                    }
                }

                }.takeIf { isLeaf },
                org.example.project.ui.WindowRow("schedule unit", "Schedule unit") {
                // Section 2 (leaf only): the schedule unit.
                if (isLeaf) {
                    HorizontalDivider()
                    Text("Schedule unit", style = MaterialTheme.typography.labelMedium)
                }

                if (isLeaf) {
                    ScheduleUnitEditor(entries) { entries = it }

                    Text(
                        text = "Total: $sum min (max $minimumMinutes)",
                        style = MaterialTheme.typography.labelSmall,
                        color =
                            if (canSave) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.error,
                    )
                }

                // The task's text is its md elements now (user rule 2026-11-19): its Search window's "Md elements".

                }.takeIf { isLeaf },
                org.example.project.ui.WindowRow("save", "Save") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Spacer(Modifier.width(8.dp))
                    // PRD §13: Save is not clickable while the spans exceed the task's minimum time.
                    TextButton(
                        enabled = canSave,
                        onClick = { onSave(resilience, entries) },
                    ) { Text("Save") }
                }
            },
            ),
        )
    }
}

/**
 * `side-dev/README.md` § *Restrictive Period*: what the **period edit window** held — removed 2026-10-01 (user rule:
 * its actions are the Search window's on its added periods, `AddedElementsConfigurationWindow`). Its parts are drawn
 * there from here: the combinations ([PeriodCombinationsSection]) and the drawing's swatch ([DrawingSwatch]).
 */
/** A drawing as the calendar draws it, in a small box: the periods' drawing field and its options. */
@Composable
internal fun DrawingSwatch(drawing: PeriodDrawing) {
    Box(
        Modifier.size(width = 40.dp, height = 20.dp)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(3.dp))
            .periodDrawing(drawing, MaterialTheme.colorScheme.onSurface),
    )
}

/**
 * PRD §13 "deep copy": the floating window that asks **how deep** the copy goes before making it.
 *
 * [cellIds] is what the menu resolved to — the right-clicked cell, or the whole selection block when the
 * right-click landed inside one. The number alone would say nothing about the tree, so under it the window
 * prints ONE path down to the deepest level that depth reaches (the deepest branch under whichever copied
 * cell reaches furthest, cut to the asked-for number of levels). A path too long for the window scrolls
 * horizontally and is **held at its deep end** —
 * the newly-reached levels are what the user is choosing between — so the parents are hidden off to the
 * left and the scrollbar under it is how they are brought back.
 *
 * Under the depth sit five switches saying **what** each copied task carries — its **id**, its sub-list's
 * **priority table** (off: the cell's percentage of that sub-list instead, itself a switch), its **minimum
 * time** and its **text** — and a title whose tasks are left out ([SchedulerDomain.CopyOptions]).
 *
 * **Enter** and the **copy** button both copy and close; **reset** puts the depth back to
 * [SchedulerDomain.DEEP_COPY_DEFAULT_DEPTH], turns every switch back on and empties the excluded title.
 *
 * The depth and the switches are **the account's settings** ([SchedulerState.deepCopyMaxDepth] and the
 * `copy*` flags), not this copy's: the window opens on them and copying writes them back. §4's
 * Ctrl+C / Ctrl+X take the whole sub-tree (the depth is this window's), but they carry what these switches
 * say. Cancelling leaves them all alone.
 */
@Composable
internal fun DeepCopyWindow(
    state: SchedulerState,
    cellIds: List<CellId>,
    onCopy: (List<CellId>, Int, Boolean, SchedulerDomain.CopyOptions) -> Unit,
    onDismiss: () -> Unit,
) {
    val key = cellIds.firstOrNull()
    // The raw text, so the field can be emptied while typing; a blank/0 depth simply copies nothing.
    var depthText by remember(key) { mutableStateOf(state.deepCopyMaxDepth.toString()) }
    var unlimited by remember(key) { mutableStateOf(state.deepCopyUnlimited) }
    var options by remember(key) { mutableStateOf(SchedulerDomain.CopyOptions.from(state)) }
    val depth = if (unlimited) SchedulerDomain.FULL_SUBTREE_DEPTH else depthText.toIntOrNull() ?: 0
    val path = SchedulerDomain.deepCopyPathTitles(state, cellIds, depth)
    val canCopy = depth >= 1 && cellIds.isNotEmpty()
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(key) { focusRequester.requestFocus() }
    fun setDepth(value: Int) {
        depthText = value.coerceIn(SchedulerDomain.DEEP_COPY_DEPTH_RANGE).toString()
    }
    val frame = rememberWindowFrameState(DEEP_COPY_FRAME_ID)

    TransientPopupLayer(frame.id) {
        AppWindowFrame(
            // Say how many cells are going, since the menu was opened on one of them.
            title = if (cellIds.size > 1) "Deep copy — ${cellIds.size} cells" else "Deep copy",
            state = frame,
            onClose = onDismiss,
            sizeContext = org.example.project.scheduler.domain.ContextDomain.frameContextId("Deep copy"),
            claimsKeyboard = true,
            modifier = Modifier
                .align(Alignment.Center)
                // The depth field holds the focus, so this ancestor sees its keys first: Enter is the
                // window's own accept, not a character the field should ever receive.
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Enter) {
                        if (canCopy) onCopy(cellIds, depth, unlimited, options)
                        true
                    } else {
                        false
                    }
                },
            // docs/general/window_row.md: its content is rows of its Search window, a row per field.
            rows = listOf(
                org.example.project.ui.WindowRow("depth", "Maximum depth") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Maximum depth",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = if (unlimited) "∞" else depthText,
                        onValueChange = { raw -> depthText = raw.filter { it.isDigit() }.take(3) },
                        singleLine = true,
                        enabled = !unlimited,
                        modifier = Modifier.width(88.dp).focusRequester(focusRequester),
                    )
                    Column {
                        WeightStepButton("+") { setDepth(depth + 1) }
                        WeightStepButton("−") { setDepth(depth - 1) }
                    }
                }

                },
                org.example.project.ui.WindowRow("whole", "Copy the entire sub-tree") {
                DeepCopySwitchRow(
                    label = "Copy the entire sub-tree",
                    checked = unlimited,
                    onCheckedChange = { unlimited = it },
                )

                HorizontalDivider()
                // What each copied task carries. The percentage row says which of the two forms the
                // priority travels in, so the switch reads as a choice rather than as a loss.
                },
                org.example.project.ui.WindowRow("ids", "Copy the task ids") {
                DeepCopySwitchRow(
                    label = "Copy the task ids",
                    checked = options.includeIds,
                    onCheckedChange = { options = options.copy(includeIds = it) },
                )
                },
                org.example.project.ui.WindowRow("tables", "Copy the priority weight tables") {
                DeepCopySwitchRow(
                    label = "Copy the priority weight tables",
                    checked = options.priorityTables,
                    onCheckedChange = { options = options.copy(priorityTables = it) },
                )
                },
                org.example.project.ui.WindowRow("percentages", "Copy priority percentages") {
                DeepCopySwitchRow(
                    label = "Copy priority percentages",
                    checked = options.includePriorityPercentages,
                    onCheckedChange = { options = options.copy(includePriorityPercentages = it) },
                )
                },
                org.example.project.ui.WindowRow("minimum", "Copy minimum time") {
                DeepCopySwitchRow(
                    label = "Copy minimum time",
                    checked = options.includeMinimumTime,
                    onCheckedChange = { options = options.copy(includeMinimumTime = it) },
                )
                },
                org.example.project.ui.WindowRow("text", "Copy the task text") {
                DeepCopySwitchRow(
                    label = "Copy the task text",
                    checked = options.includeText,
                    onCheckedChange = { options = options.copy(includeText = it) },
                )
                },
                org.example.project.ui.WindowRow("exclude", "Exclude tasks with title") {
                OutlinedTextField(
                    value = options.excludeTitle,
                    onValueChange = { options = options.copy(excludeTitle = it) },
                    label = { Text("Exclude tasks with title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                },
                org.example.project.ui.WindowRow("path", "Copied down to") {
                HorizontalDivider()
                Text(
                    text = if (cellIds.size > 1) "Deepest of them copied down to" else "Copied down to",
                    style = MaterialTheme.typography.labelMedium,
                )
                DeepCopyPathRow(path)

                },
                org.example.project.ui.WindowRow("copy", "Copy") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = {
                            setDepth(SchedulerDomain.DEEP_COPY_DEFAULT_DEPTH)
                            unlimited = false
                            options = SchedulerDomain.CopyOptions()
                        },
                    ) {
                        Text("reset")
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Spacer(Modifier.width(8.dp))
                    // The window's own Enter does exactly this (the ancestor handler above), so the button
                    // names that chord on hover like every other control that duplicates one.
                    ShortcutHint(ControlChords.ENTER) {
                        TextButton(enabled = canCopy, onClick = { onCopy(cellIds, depth, unlimited, options) }) {
                            Text("copy")
                        }
                    }
                }
            },
            ),
        )
    }
}

/** One of the deep-copy window's "what does the copy carry" switches (see [DeepCopyWindow]). */
@Composable
private fun DeepCopySwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * One path down the copied sub-tree, on a single scrolled line held at its deep end (see [DeepCopyWindow]),
 * with a draggable scrollbar under it for the parents that fall off the left.
 */
@Composable
internal fun DeepCopyPathRow(path: List<String>) {
    val scroll = rememberScrollState()
    // Before the row is measured `maxValue` is Int.MAX_VALUE, which is not a length to divide by.
    val maxScroll = scroll.maxValue.takeIf { it != Int.MAX_VALUE } ?: 0
    // Re-run on the measured length too: the path changes with every keystroke, and the effect must land
    // after the new width is known. Scrolling back to the parents changes neither key, so a deliberate
    // scroll left is never yanked back.
    LaunchedEffect(path, maxScroll) { scroll.scrollTo(scroll.maxValue) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(SheetColors.nonSelectableFill, RoundedCornerShape(4.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .horizontalScroll(scroll),
        ) {
            Text(
                text =
                    if (path.isEmpty()) "—"
                    else path.joinToString("  ›  ") { SchedulerDomain.taskTitleLabel(it) },
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                softWrap = false,
            )
        }
        HorizontalScrollThumb(scroll)
    }
}


/**
 * The draggable bar under a line that scrolls sideways ([scroll]): a track, and a thumb covering the visible share
 * of the line. Nothing while the line fits. The deep copy's path and the Search window's rows (user rule 2026-11-22,
 * "Row layout") both draw it.
 */
@Composable
internal fun HorizontalScrollThumb(scroll: androidx.compose.foundation.ScrollState) {
    // Before the line is measured `maxValue` is Int.MAX_VALUE, which is not a length to divide by.
    val maxScroll = scroll.maxValue.takeIf { it != Int.MAX_VALUE } ?: 0
    if (maxScroll > 0) {
        val scope = rememberCoroutineScope()
        BoxWithConstraints(Modifier.fillMaxWidth().height(8.dp)) {
            val trackWidth = maxWidth
            val trackPx = with(LocalDensity.current) { trackWidth.toPx() }
            // The thumb covers the visible share of the whole line.
            val thumbWidth = trackWidth * (trackPx / (trackPx + maxScroll))
            val travel = trackWidth - thumbWidth
            // The drag maps thumb travel to an ABSOLUTE scroll position rather than a raw delta, so
            // there is no direction convention to get backwards.
            val perPixel = rememberUpdatedState(
                with(LocalDensity.current) { travel.toPx() }.let { if (it > 0f) maxScroll / it else 0f },
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .background(SheetColors.grid, RoundedCornerShape(3.dp)),
            )
            Box(
                Modifier
                    .offset(x = travel * (scroll.value.toFloat() / maxScroll))
                    .width(thumbWidth)
                    .height(6.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp))
                    .draggable(
                        orientation = Orientation.Horizontal,
                        state = rememberDraggableState { delta ->
                            val target = scroll.value + delta * perPixel.value
                            scope.launch { scroll.scrollTo(target.roundToInt()) }
                        },
                    ),
            )
        }
    }
}

/**
 * The frame ids of the per-object windows drawn here, before their number (`TaskEdit#3`). `App` keeps an open one
 * across restarts under that id ([org.example.project.ui.ObjectWindowKey.Kind.frameBase]), so the window and the
 * row must agree on it — hence one constant, not a literal in each.
 */
const val PRIORITY_WEIGHTS_FRAME_ID: String = "PriorityWeights"
const val RELATIVE_PRIORITY_FRAME_ID: String = "RelativePriority"
const val TASK_EDIT_FRAME_ID: String = "TaskEdit"
const val PERIOD_KIND_EDIT_FRAME_ID: String = "PeriodKindEdit"
const val DEEP_COPY_FRAME_ID: String = "DeepCopy"

/**
 * The period edit window's **Combinations** section (user rule, 2026-09-30: *"select a combination of periods, and select
 * which periods appear when this combination is present"*). One block per rule naming [kind] — on either side — with its
 * "When" formula and its "then" fields; and a button starting a new rule with [kind] in it. Every change writes the
 * whole list ([onSetCombinations]).
 *
 * Each field is a period selector: a check-box drop-down over [allKinds] (user rule, 2026-10-01: *"instead of showing all
 * periods, only show a field that opens a drop-down list with check boxes"*), whose checked kinds must all be present.
 * Under "When" the buttons "not", "or", "and", "(" and ")" build a formula of them ([PeriodFormula]); under "then" the
 * same but "not" (user rule, 2026-10-01). A "then" with an "or" fires from the periods the user draws: the kind left of
 * each "or" is derived where neither side is already there ([PeriodCombination.isPlacement]).
 */
@Composable
internal fun PeriodCombinationsSection(
    /** The periods whose rules are listed — each rule naming any of them, ONCE; a new rule starts with the first. */
    kinds: List<String>,
    allKinds: List<String>,
    combinations: List<org.example.project.scheduler.domain.PeriodCombination>,
    onSetCombinations: (List<org.example.project.scheduler.domain.PeriodCombination>) -> Unit,
) {
    fun update(rule: org.example.project.scheduler.domain.PeriodCombination) =
        onSetCombinations(combinations.map { if (it.id == rule.id) rule else it })
    Text("Combinations", style = MaterialTheme.typography.titleSmall)
    Text(
        "Wherever the “When” formula holds, the “then” formula is made true there (never stored). A field holds " +
            "where every kind checked in it is present; “not” wherever there is none on the whole timeline. Under " +
            "“then”, for “A or B” the left period is added over the periods you draw, except where A or B already is.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val shown = combinations.filter { rule -> kinds.any { it in rule.named } }
    for (rule in shown) {
        Column(
            Modifier.fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp))
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("When", style = MaterialTheme.typography.labelMedium)
            PeriodFormulaEditor(allKinds, rule.condition) { update(rule.copy(condition = it)) }
            Text("then", style = MaterialTheme.typography.labelMedium)
            PeriodFormulaEditor(allKinds, rule.then, allowNot = false) { update(rule.copy(then = it)) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { onSetCombinations(combinations.filterNot { it.id == rule.id }) }) {
                    Text("Remove combination")
                }
            }
        }
    }
    TextButton(
        onClick = {
            val taken = combinations.map { it.id }.toSet()
            val id = generateSequence(1) { it + 1 }.map { "combination-$it" }.first { it !in taken }
            onSetCombinations(
                combinations +
                    org.example.project.scheduler.domain.PeriodCombination(id, PeriodFormula.of(setOfNotNull(kinds.firstOrNull())), PeriodFormula.of(emptySet())),
            )
        },
    ) { Text("Add a combination") }
}

/** One period selector field: the check-box drop-down over [allKinds], its face the checked kinds. */
@Composable
private fun PeriodSelectorField(allKinds: List<String>, kinds: Set<String>, onChange: (Set<String>) -> Unit) {
    org.example.project.ui.CheckBoxDropDown("PeriodSelectorField",
        options = allKinds,
        checked = kinds,
        face = if (kinds.isEmpty()) "choose periods" else allKinds.filter { it in kinds }.joinToString(" + "),
        label = { it },
        onChange = onChange,
    )
}

/** An operator or bracket of a formula, drawn between its fields. */
@Composable
private fun FormulaWord(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 2.dp, vertical = 14.dp),
    )
}

/** One of the formula's step buttons: "not", "or", "and", "(", ")" and the undo of the last step. */
@Composable
private fun FormulaButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    androidx.compose.material3.OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp),
        modifier = Modifier.height(32.dp),
    ) { Text(text) }
}

/**
 * One of a rule's formulas ([PeriodFormula]): its fields and words wrapping over as many lines as the window needs, and
 * under them the buttons that append a step — each enabled only where that step can go, so the formula is always one
 * the rule can read (a `(` left open closes at the end). [allowNot] is false for a "then", which has no "not".
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun PeriodFormulaEditor(
    allKinds: List<String>,
    tokens: List<PeriodFormulaToken>,
    allowNot: Boolean = true,
    onChange: (List<PeriodFormulaToken>) -> Unit,
) {
    val shown = tokens.ifEmpty { PeriodFormula.of(emptySet()) }
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        shown.forEachIndexed { i, token ->
            when (token) {
                is PeriodFormulaToken.Kinds ->
                    PeriodSelectorField(allKinds, token.kinds) { kinds ->
                        onChange(shown.mapIndexed { j, t -> if (j == i) PeriodFormulaToken.Kinds(kinds) else t })
                    }
                PeriodFormulaToken.And -> FormulaWord("and")
                PeriodFormulaToken.Or -> FormulaWord("or")
                PeriodFormulaToken.Not -> FormulaWord("not")
                PeriodFormulaToken.Open -> FormulaWord("(")
                PeriodFormulaToken.Close -> FormulaWord(")")
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (allowNot) FormulaButton("not", PeriodFormula.canOpen(shown)) { onChange(PeriodFormula.negate(shown)) }
        FormulaButton("or", PeriodFormula.canAppendOperator(shown)) {
            onChange(PeriodFormula.appendOperator(shown, PeriodFormulaToken.Or))
        }
        FormulaButton("and", PeriodFormula.canAppendOperator(shown)) {
            onChange(PeriodFormula.appendOperator(shown, PeriodFormulaToken.And))
        }
        FormulaButton("(", PeriodFormula.canOpen(shown)) { onChange(PeriodFormula.open(shown)) }
        FormulaButton(")", PeriodFormula.canClose(shown)) { onChange(PeriodFormula.close(shown)) }
        FormulaButton("⌫", PeriodFormula.canRemoveLast(shown)) { onChange(PeriodFormula.removeLast(shown)) }
    }
}
