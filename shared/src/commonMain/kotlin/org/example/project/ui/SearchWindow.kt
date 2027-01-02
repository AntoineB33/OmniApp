package org.example.project.ui

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed as isPointerCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed as isPointerMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed as isPointerShiftPressed
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import org.example.project.scheduler.domain.ElementTree
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.RowProblem
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.platform.writeSystemClipboardText
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.state.defaultSubtreeIsEmpty
import org.example.project.scheduler.ui.contextMenuModifier
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.rememberTextMeasurer
import org.example.project.scheduler.model.CellListId
import org.example.project.scheduler.state.projectSearchSubtree
import org.example.project.scheduler.state.EditExitNavigation
import org.example.project.scheduler.ui.formatPriorityPercent
import org.example.project.scheduler.ui.TaskTreeView
import org.example.project.scheduler.ui.TaskRow
import androidx.compose.ui.platform.LocalDensity
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.windowSelectionKey
import org.example.project.scheduler.ui.TaskCellMenuActions
import org.example.project.scheduler.ui.ADD_REPLACING_LABEL

/** The standard height of a row of a Search window: the least it has, a row whose content needs more growing from it. */
internal val RESULT_ROW_HEIGHT: Dp = 34.dp

/** Every row's kind section is this one width, so the names line up whatever the kinds (fits "restrictive period"). */
internal val KIND_SECTION_WIDTH: Dp = 104.dp


/** The narrowest the path box may be squeezed to by a long title — room for its arrow and a sliver of text. */
private val MIN_PATH_BOX_WIDTH: Dp = 34.dp

private const val NOT_IN_TREE_HINT: String =
    "Not in any task tree. The task is still referenced — by its past on the timeline, for example — so it " +
        "is kept, and its path is the last one it had in a task tree."

/**
 * PRD §7 **Search**: a floating window that finds a thing of the account by name. Two sections, top to
 * bottom — the **configuration** (a search bar, and a drop-down with a check box for each kind of thing to
 * look for — every checked kind is searched at once) and the **result list**.
 *
 * **Every row is the same height and the full width of the list** (an expanded task row's sub-tree hangs
 * under it), and **opens on a section naming its kind**. A **task row is the task tree's own cell**
 * ([SearchTaskRow] → [TaskRow]): its colour, its expand arrow, its title and Edit Mode, its percentage, minimum
 * time and categories, its outline, its menu — with the path box between the title and the percentage (the
 * shortest path; an arrow lists them all when there are several) and, for a task no task tree holds any more,
 * a **logo** saying so, last. A task no tree holds shows the path it had when it left
 * ([org.example.project.scheduler.model.Task.lastTreePath]). Every other kind is its name and one detail
 * ([SearchDomain.itemResults]).
 *
 * **While the user is in the search bar, no row is selected** — the task tree's rule for its selector's field:
 * ↓ or Enter there moves into the list, a click on a row does too, and ↑ on the first row goes back. **Typing on
 * a selected task row enters Edit Mode, stuck to Rename** (no mode selector): it commits
 * [SchedulerIntent.RenameTask], which a task no cell holds takes too.
 *
 * **A row answers the gestures a task cell does** — the fixed-height form of them, since a row here is not
 * a cell and cannot grow into an editor: a click selects it, `↑`/`↓` walk the selection, a double-click or
 * `Enter` opens it (a task's "edit task" window, a category's or a period kind's own window, the Alarms or the
 * Reminders window that owns an alarm, a timer or a reminder), `Ctrl + C` on a task copies its id, and a
 * right-click selects it and opens its contextual menu. A task's menu is the TREE CELL's own
 * ([org.example.project.scheduler.ui.taskCellMenuActions]) — "go to task tree" included — on the row, on its path box and on each line of its list
 * of paths, each speaking for that path's occurrence ([SearchDomain.occurrenceAtPath]). The selection looks
 * as it does in the tree (the grey fill, [taskCellOutline]), and moving it scrolls the list only when it would
 * leave what is shown.
 *
 * The query and the checked kinds are **local-only view state** ([SearchDomain.Config]): `App` keeps them on this
 * device, so the window comes back with them after a close or a restart, and never syncs them — how the user is
 * looking for something is not a fact about the account. The selection is Compose-only. Nothing here writes the
 * state except through the gestures' own intents.
 */
/**
 * The Search window's sections as a way of looking at it: its two lines — the search section's share of the width,
 * the actions' share of the right side's height — and which of the three are retracted to their arrow.
 */
data class SearchSplits(
    val left: Float = 0.5f,
    val topRight: Float = 0.5f,
    val searchHidden: Boolean = false,
    val actionsHidden: Boolean = false,
    val addedHidden: Boolean = false,
    /**
     * User rule 2026-10-31: the task rows whose sub-tree is open, of the result list and of the added elements, by task
     * id. Here and not in the configuration: opening a row is no History Unit, and no other window than the one the
     * menu button that made it finds.
     */
    val expandedResults: Set<String> = emptySet(),
    val expandedAdded: Set<String> = emptySet(),
    /** User rule 2026-11-02: the rows of other kinds that are open, of both lists: [RESULT_SURFACE] or [ADDED_SURFACE] + the row's key. */
    val expandedElements: Set<String> = emptySet(),
    /**
     * Anomaly 2026-11-19: the cells open in this window's sub-trees, by cell id — the window's own
     * ([SchedulerState.searchExpanded] under its id, [subtreeWindowKey]), kept here with its other open rows so a restart
     * and the menu button that opened it put them back.
     */
    val expandedCells: Set<String> = emptySet(),
    /**
     * User rule 2026-11-05: where the result list and the added elements are scrolled, each its first row shown and how
     * far under the top ([WindowLayout.scrolls]'s order): a menu button keeps them with the window, and puts them back.
     */
    val scrolls: List<Int> = emptyList(),
    /**
     * User rule 2026-11-11: what the window's background menu took off it — not retracted to an arrow, not there: the
     * window's header (its head: the title and the buttons, [AppWindowFrame]'s `showHead`) and each of the three sections.
     */
    val headerRemoved: Boolean = false,
    val searchRemoved: Boolean = false,
    val actionsRemoved: Boolean = false,
    val addedRemoved: Boolean = false,
    /**
     * User rule 2026-11-12: the search bar taken off by the background menu — the bar and its configurations arrow (▾) —
     * the rest of the search section staying ([SearchPart.Bar]).
     */
    val barRemoved: Boolean = false,
    /**
     * docs/general/window_row.md § caller (user 2026-12-20: *"The caller defines the search configuration of the window it summons
     * and other attributes"*): **the head of each section hidden** — its title, its count and its fold arrow; a folded
     * section is then opened by dragging its line. Null: the window's own default ([sectionHeadsRemovedFor]): hidden in a
     * pop-up window, shown elsewhere as they always were.
     */
    val sectionHeadsRemoved: Boolean? = null,
    /**
     * User 2026-12-20: **no margins between the rows and the sides of the window** — the room a pop-up's surface and its
     * sections leave around their rows. Null: the window's own default ([marginsRemovedFor]): none in a pop-up window,
     * kept elsewhere (the left-side menu's margins are its particularity, docs/general/window_row.md § types of windows).
     */
    val marginsRemoved: Boolean? = null,
) {
    /**
     * The flags as [WindowSections.hidden] keeps them: the three retracted, then the four removed, then the bar, then the
     * section heads and the margins, each as two flags — said, and its value — so one an older build did not write is
     * read back as not said (null): the window's own default.
     */
    val hiddenFlags: List<Boolean>
        get() = listOf(
            searchHidden, actionsHidden, addedHidden, headerRemoved, searchRemoved, actionsRemoved, addedRemoved, barRemoved,
            sectionHeadsRemoved != null, sectionHeadsRemoved == true, marginsRemoved != null, marginsRemoved == true,
        )

    /** [hiddenFlags] as text: what a caller keeps of its window's parts ([org.example.project.scheduler.domain.PressBinding.parts]). */
    val flagsText: String get() = hiddenFlags.joinToString("") { if (it) "1" else "0" }

    /** These sizes and open rows, the parts hidden as [text] says ([flagsText]). */
    fun withFlags(text: String): SearchSplits =
        of(left, topRight, text.map { it == '1' }).copy(
            expandedResults = expandedResults, expandedAdded = expandedAdded, expandedElements = expandedElements, expandedCells = expandedCells, scrolls = scrolls,
        )

    companion object {
        /**
         * User rule 2026-11-21: [from] showing its actions section alone — the search and the added elements REMOVED, as
         * the background menu takes them off (*"not minimized but really hidden"*), the actions neither retracted nor
         * removed (the default Calendar menu button's window).
         */
        fun actionsOnly(from: SearchSplits): SearchSplits =
            from.copy(
                searchHidden = false, actionsHidden = false, addedHidden = false,
                searchRemoved = true, actionsRemoved = false, addedRemoved = true,
            )

        /**
         * User 2026-12-01: [from] showing its search results alone - the actions and the added elements REMOVED, as
         * [actionsOnly] removes the others (the default Token limits menu button's window: "two rows").
         */
        fun resultsOnly(from: SearchSplits): SearchSplits =
            from.copy(
                searchHidden = false, actionsHidden = false, addedHidden = false,
                searchRemoved = false, actionsRemoved = true, addedRemoved = true,
            )

        /** Read back from [hiddenFlags]; a flag an older build did not write is off. */
        fun of(left: Float, topRight: Float, hidden: List<Boolean>): SearchSplits =
            SearchSplits(
                left, topRight,
                searchHidden = hidden.getOrNull(0) ?: false,
                actionsHidden = hidden.getOrNull(1) ?: false,
                addedHidden = hidden.getOrNull(2) ?: false,
                headerRemoved = hidden.getOrNull(3) ?: false,
                searchRemoved = hidden.getOrNull(4) ?: false,
                actionsRemoved = hidden.getOrNull(5) ?: false,
                addedRemoved = hidden.getOrNull(6) ?: false,
                barRemoved = hidden.getOrNull(7) ?: false,
                sectionHeadsRemoved = hidden.getOrNull(9)?.takeIf { hidden.getOrNull(8) == true },
                marginsRemoved = hidden.getOrNull(11)?.takeIf { hidden.getOrNull(10) == true },
            )

        /**
         * User 2026-12-20 (docs/general/window_row.md § caller: *"By default, they all say that the header of the sections are
         * hidden"*): whether a window hides its sections' heads — what [splits] says, else hidden in a [popup] window, shown
         * in any other as they always were.
         */
        fun sectionHeadsRemovedFor(splits: SearchSplits?, popup: Boolean): Boolean = splits?.sectionHeadsRemoved ?: popup

        /** User 2026-12-20 (*"there are no margins between the rows and the sides of the pop-up windows"*): as [sectionHeadsRemovedFor], for a [popup]. */
        fun marginsRemovedFor(splits: SearchSplits?, popup: Boolean): Boolean = splits?.marginsRemoved ?: popup

        /**
         * User 2026-12-20: **what a pop-up dragged by its head becomes** — a window of the window bar showing exactly what
         * the pop-up showed ([shown], every attribute resolved, so none falls back to the default of the window it becomes),
         * its head the one change, which the drag needs: *"the only difference is that it is now associated with a tab"*.
         */
        fun detached(shown: SearchSplits): SearchSplits = shown.copy(headerRemoved = false)
    }
}

/**
 * User rule 2026-11-02: **the Search window a task cell's Edit Mode shows** ([CellEditPopupLayer]): no head, no added
 * elements and no actions, nor anything that serves them (the check boxes, Add, the configurations) — not retracted, not
 * there. It looks through the tasks the cell may take ([eligible]), its rows open no sub-tree, and one click on a row is
 * the answer: [onPick], while [canPick] (off in Rename, whose field names the cell's own task: no row has anything to act
 * on). The selection is its own, never the state's, and it leaves the caret where the Edit Mode put it.
 */
class SearchPicker(
    val eligible: Set<TaskId>,
    val canPick: Boolean,
    val onPick: (TaskId) -> Unit,
    /**
     * What the creation row, first of the list, does at one click (user rule 2026-11-04): the cell's task id replaced
     * by a new one of the same title. Null where the cell cannot change task (Rename): no creation row.
     */
    val onNewTask: (() -> Unit)?,
    /** Leaves the Edit Mode, the draft abandoned: the ✕ of its head, once shown (user rule 2026-11-11). */
    val onCancel: () -> Unit = {},
    /**
     * A row drawn at the top of the list, before its first result (user rule 2026-11-19: the "relative to" window's
     * "parent distance" row and its field).
     */
    val leading: (@Composable () -> Unit)? = null,
)

/** A press and release on a row of a [SearchPicker]'s list, taken before the row: nothing in the row answers it. */
private fun Modifier.pickOnClick(onClick: () -> Unit): Modifier =
    composed {
        val latest by rememberUpdatedState(onClick)
        pointerInput(Unit) {
            awaitEachGesture {
                val press = awaitPointerEvent(PointerEventPass.Initial)
                if (press.type != PointerEventType.Press) return@awaitEachGesture
                val down = press.changes.first()
                if (down.byFinger) {
                    if (!down.isConsumed) awaitTap(down, PointerEventPass.Initial)?.let { it.consume(); latest() }
                    return@awaitEachGesture
                }
                if (!press.buttons.isPrimaryPressed) return@awaitEachGesture
                down.consume()
                var traveled = 0f
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    traveled += (change.position - change.previousPosition).getDistance()
                    // Dragged: no click.
                    if (traveled > viewConfiguration.touchSlop) return@awaitEachGesture
                    if (!change.pressed) {
                        latest()
                        return@awaitEachGesture
                    }
                }
            }
        }
    }

/**
 * User rule 2026-11-02: the search bar's **completion list** ([SearchDomain.completionOptions]), between the bar and the
 * result list, which it moves down. A click writes the option in the bar and the list stays, showing what now completes.
 */
@Composable
private fun CompletionList(options: List<String>, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    if (options.isEmpty()) return
    // Its scrollbar is the result list's ([ListScrollbar]): anomaly 2026-11-14, a lazy list scrolled with none.
    val listState = rememberLazyListState()
    Box(modifier.fillMaxWidth().heightIn(max = COMPLETION_LIST_MAX_HEIGHT)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().padding(end = SCROLLBAR_ROOM),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(options.size, key = { options[it] }) { index ->
                val option = options[index]
                EditMenuRow(label = option, focusPreserving = true) { onPick(option) }
            }
        }
        ListScrollbar(listState, Modifier.align(Alignment.CenterEnd))
    }
}

/** Five rows: the list must leave the results room. */
private val COMPLETION_LIST_MAX_HEIGHT: Dp = 140.dp

/**
 * How a row of the Search window is OPENED, whatever its kind — the one mapping from a row to the handler the
 * rest of the app already has for it (a task's "edit task" window, a category's or a period kind's own window,
 * the one element's window of an alarm, a timer, a chrono, a reminder or a history unit, the lateral-menu window that
 * owns a task tree, a task relation or a shortcut, a window brought back, a creation made). The result
 * list and the added elements' "Open each" (both windows that list it) go through [open]: never a second copy.
 */
data class SearchRowOpeners(
    val onOpenTaskEdit: (TaskId) -> Unit,
    val onOpenCategory: (CategoryId) -> Unit,
    val onOpenPeriodKind: (String) -> Unit,
    /**
     * The per-object window of ONE alarm, timer or chrono, with every setting it has — what opening its row does
     * (Enter, or the menu; a double-click adds the row instead — user rule 2026-10-01).
     */
    val onEditAlarmOrTimer: (AlarmWindowSubject) -> Unit,
    /** The per-object window of ONE reminder (by id), with every setting it has — opened like an alarm's. */
    val onEditReminder: (String) -> Unit,
    /** A history unit's own window (by its row id): the Search window holding it alone, its "Information" action. */
    val onOpenHistoryUnit: (String) -> Unit = {},
    /** Opens the Search window holding that quota alone — its actions are its editor (user rule 2026-10-03). */
    val onOpenQuota: (String) -> Unit = {},
    /** The lateral-menu windows that own a task relation and a keyboard shortcut. */
    val onOpenTaskRelations: () -> Unit = {},
    val onOpenShortcuts: () -> Unit = {},
    /** Opens the window a window row names (by frame id), or brings it back — a minimized one included. */
    val onOpenWindow: (String) -> Unit = {},
    /**
     * A "creation" row opened: make a new element of this kind and open its window — what that kind's own
     * "+ New …" does ([SearchDomain.Kind.Creation]).
     */
    val onCreate: (SearchDomain.Kind) -> Unit = {},
    /** An app setting's row (by [SearchDomain.AppSettingEntry] name): the Search window holding it alone. */
    val onOpenAppSetting: (String) -> Unit = {},
    /** A calendar block's row: what is on the calendar at its start — the calendar's own "edit…" there. */
    val onOpenCalendarAt: (Long) -> Unit = {},
    /** The calendar element's row (user rule 2026-11-12): a Search window showing the calendar. */
    val onOpenCalendar: () -> Unit = {},
    /** A workplace setup's row, by id: it is applied (user rule 2026-11-01), a command like a "creation" row. */
    val onApplyWorkplaceSetup: (String) -> Unit = {},
    /**
     * The blank field under an element's children, double-clicked: a Search window coming from it
     * ([ElementTree.childSearchConfig]). Its frame id, the field being its search bar from then on (user rule 2026-11-19).
     */
    val onOpenChildSearch: (parent: String) -> String? = { null },
    /**
     * User rule 2026-11-19: **the Search window [windowId] a row's field is the search bar of**, while it is open — its
     * configuration and what sets it; null once it is closed, the field blank again.
     */
    val linkedWindow: (windowId: String) -> LinkedSearchWindow? = { null },
) {
    companion object {
        /** The kinds a double-click on a result row opens: commands — [org.example.project.scheduler.domain.PressDomain]'s rule. */
        fun doubleClickOpens(kind: SearchDomain.Kind): Boolean =
            org.example.project.scheduler.domain.PressDomain.doubleClickOpens(kind)
    }

    /**
     * These openers, each run inside [around] (user rule 2026-10-18): what a Search window is handed, so `App` knows
     * which window a row was opened from and links the window it opens to it ([SearchDomain.linkedConfig]). The
     * lateral menu keeps the plain ones: nothing it opens is any Search window's.
     */
    fun askedThrough(around: (() -> Unit) -> Unit): SearchRowOpeners =
        copy(
            onOpenTaskEdit = { around { onOpenTaskEdit(it) } },
            onOpenCategory = { around { onOpenCategory(it) } },
            onOpenPeriodKind = { around { onOpenPeriodKind(it) } },
            onEditAlarmOrTimer = { around { onEditAlarmOrTimer(it) } },
            onEditReminder = { around { onEditReminder(it) } },
            onOpenHistoryUnit = { around { onOpenHistoryUnit(it) } },
            onOpenQuota = { around { onOpenQuota(it) } },
            onOpenTaskRelations = { around { onOpenTaskRelations() } },
            onOpenShortcuts = { around { onOpenShortcuts() } },
            onOpenWindow = { around { onOpenWindow(it) } },
            onCreate = { around { onCreate(it) } },
            onOpenAppSetting = { around { onOpenAppSetting(it) } },
            onOpenCalendarAt = { around { onOpenCalendarAt(it) } },
            onOpenCalendar = { around { onOpenCalendar() } },
            onApplyWorkplaceSetup = { around { onApplyWorkplaceSetup(it) } },
            onOpenChildSearch = { parent ->
                var opened: String? = null
                around { opened = onOpenChildSearch(parent) }
                opened
            },
        )

    /** Open [result]: a task only while the account still holds it (a task only a stored tree holds has no editor). */
    fun open(state: SchedulerState, result: SearchDomain.Result) {
        when (result) {
            is SearchDomain.TaskResult -> if (result.taskId in state.tasks) onOpenTaskEdit(result.taskId)
            is SearchDomain.ItemResult -> openItem(state, result)
        }
    }

    private fun openItem(state: SchedulerState, item: SearchDomain.ItemResult) {
        when (item.kind) {
            SearchDomain.Kind.Task -> Unit
            SearchDomain.Kind.Category -> onOpenCategory(CategoryId(item.id))
            SearchDomain.Kind.RestrictivePeriod -> onOpenPeriodKind(item.id)
            SearchDomain.Kind.Alarm -> onEditAlarmOrTimer(AlarmWindowSubject(item.id, AlarmWindowSubject.Kind.Alarm))
            SearchDomain.Kind.Timer -> onEditAlarmOrTimer(AlarmWindowSubject(item.id, AlarmWindowSubject.Kind.Timer))
            SearchDomain.Kind.Chrono -> onEditAlarmOrTimer(AlarmWindowSubject(item.id, AlarmWindowSubject.Kind.Chrono))
            SearchDomain.Kind.Reminder -> onEditReminder(item.id)
            SearchDomain.Kind.Quota -> onOpenQuota(item.id)
            SearchDomain.Kind.HistoryUnit -> onOpenHistoryUnit(item.id)
            // A notification is a fact that happened: it has nothing to open. Nor has a log entry — its actions show it.
            // A search configuration is set in the configurations tree, where it stands with its control.
            SearchDomain.Kind.Notification, SearchDomain.Kind.ClaudePrompt, SearchDomain.Kind.ClaudeAnswer,
            SearchDomain.Kind.ClaudeReasoning, SearchDomain.Kind.SearchConfiguration, SearchDomain.Kind.Option, SearchDomain.Kind.MenuItem, SearchDomain.Kind.Integer,
            SearchDomain.Kind.Action -> Unit
            // A type node of a tree to navigate opens and closes in its list (user rule 2026-12-01).
            SearchDomain.Kind.Type -> Unit
            // A context is seen and changed in the actions of its search configurations (user rule 2026-11-25).
            SearchDomain.Kind.Context -> Unit
            // An md element is read and edited in its actions (user rule 2026-11-19).
            SearchDomain.Kind.Md -> Unit
            // An audio and a playlist are played and edited in their actions: only Play starts one.
            SearchDomain.Kind.Audio, SearchDomain.Kind.Playlist -> Unit
            // A presence ratio target evolution is edited in the actions of its tasks (user rule 2026-11-19).
            SearchDomain.Kind.PresenceEvolution, SearchDomain.Kind.MinimumEvolution -> Unit
            SearchDomain.Kind.WorkplaceSetup -> onApplyWorkplaceSetup(item.id)
            SearchDomain.Kind.CalendarBlock ->
                SearchDomain.calendarBlockOf(state, item.id)?.let { onOpenCalendarAt(it.startMillis) }
            // User 2026-12-16: an interval, a bound, opens the calendar where it starts.
            SearchDomain.Kind.Interval ->
                org.example.project.scheduler.domain.ElementIntervals.intervalOf(state, item.id)?.let { onOpenCalendarAt(it.startMillis) }
            SearchDomain.Kind.IntervalBound ->
                org.example.project.scheduler.domain.ElementIntervals.boundOf(state, item.id)?.let { onOpenCalendarAt(it.atMillis) }
            SearchDomain.Kind.TaskRelation -> onOpenTaskRelations()
            SearchDomain.Kind.Shortcut -> onOpenShortcuts()
            SearchDomain.Kind.Window -> onOpenWindow(item.id)
            SearchDomain.Kind.AppSetting -> onOpenAppSetting(item.id)
            SearchDomain.Kind.Calendar -> onOpenCalendar()
            SearchDomain.Kind.Creation ->
                SearchDomain.Kind.entries.firstOrNull { it.name == item.id }?.let(onCreate)
        }
    }
}

/**
 * User rule 2026-11-20: **the pin of a Search window's bar.** Each keystroke in the bar is a History Unit of its own
 * (`ExternalKeys.SEARCH_TEXT`; Ctrl+Z goes back a character at a time). ↑ / ↓ in the bar walk this pin alone — the bar's
 * keystrokes, nothing else of the window — stopping only at a text the user left the bar at: a keystroke after which
 * they did something else ([runEnded]; a press or a scroll anywhere ends a run too, `TransientMenuHost.onActivity`). At
 * the newest text ↓ goes to the row below, at the oldest ↑ to the row above.
 */
class SearchBarPin(
    /**
     * Moves the pin to the previous ([back]) or next text the user left the bar at; false at that end of its walk, or
     * when the bar does not hold ([shown]) the text the pin stands at.
     */
    val step: (back: Boolean, shown: String) -> Boolean,
    /** The user did something else than changing the bar's text: the next keystroke starts a run. */
    val runEnded: () -> Unit,
)

/**
 * User rule 2026-11-20: **every Search window's bar has its pin** — the Search window and its copies, the left-side menu,
 * a ▾ window, a list drawn inside a window. Found by the window itself from its own id ([LocalArrowOwner]), the id of
 * the window that stores its configuration ([LocalArrowRoot]) and the caller of the field's window it is drawn in
 * ([LocalFieldCaller], "" outside one); `App` gives it. Null: outside the app (a test).
 */
val LocalSearchBarPins = androidx.compose.runtime.compositionLocalOf<((owner: String, root: String, caller: String) -> SearchBarPin)?> { null }

/** A key that changes the bar's text, or a modifier on its own: the run of keystrokes goes on. Any other ends it. */
internal fun typesInBar(event: androidx.compose.ui.input.key.KeyEvent): Boolean {
    val ctrl = event.isCtrlPressed || event.isMetaPressed
    return when (event.key) {
        Key.ShiftLeft, Key.ShiftRight, Key.CtrlLeft, Key.CtrlRight, Key.AltLeft, Key.AltRight,
        Key.MetaLeft, Key.MetaRight, Key.CapsLock,
        Key.Backspace, Key.Delete,
        -> true
        Key.V, Key.X -> ctrl || (!event.isAltPressed && event.utf16CodePoint > 31)
        Key.Insert -> event.isShiftPressed
        else -> !ctrl && !event.isAltPressed && event.utf16CodePoint > 31 && event.utf16CodePoint != 127
    }
}

@Composable
fun SearchWindow(
    /** The live state — the search is about the account's own things. */
    state: SchedulerState,
    /** How a row is opened ([SearchRowOpeners]) — shared with the Added elements configurations window. */
    openers: SearchRowOpeners,
    onStartTaskNow: (TaskId) -> Unit,
    /**
     * PRD §8 "go to task tree" — the app's one handler, shared with the calendar: the task's cell
     * at the given occurrence (a path the user right-clicked), else its first one.
     */
    onGoToTaskTree: (TaskId, SchedulerDomain.TaskOccurrence?) -> Unit,
    onDeepCopyCell: (CellId) -> Unit,
    /** The group of actions `App` asks this window to show: a new element joined it. [onActionRevealTaken] once it has. */
    actionRevealAsked: String? = null,
    onActionRevealTaken: () -> Unit = {},
    /** What the actions on the added elements open or draw ([AddedActionHandlers]): `App`'s, shared with the window of them all. */
    actionHandlers: AddedActionHandlers,
    /** The calendar's layer bands' kinds at an instant, for the "is on the calendar at" filter (`App` draws them). */
    calendarLayerKindsAt: (Long) -> Set<String> = { emptySet() },
    /**
     * The tree's own intents — the cell menu's entries that act on a cell, a row's minimum time and categories,
     * [SchedulerIntent.RenameTask] from a row's Edit Mode, and an expanded row's sub-tree
     * ([SchedulerIntent.InSearchSubtree]).
     */
    onIntent: (SchedulerIntent) -> Unit,
    /** PRD §5: a row's percentage opens its sub-list's weight table, as a tree cell's does. */
    onSetWeightWindow: (CellListId?) -> Unit = {},
    /** PRD §5: the percentage's right-click opens the cell's relative-priority window. */
    onSetRelativeWindow: (CellId?) -> Unit = {},
    /**
     * Every window of the app, open or not, one entry per instance ([SearchDomain.WindowEntry]) — the rows of the
     * "window" kind. `App` holds them, not the state.
     */
    windows: List<SearchDomain.WindowEntry> = emptyList(),
    /** The scheduler engine's runs (`TaskSchedulerViewModel.schedulerRuns`): its entries among the notification rows. */
    schedulerRuns: List<org.example.project.scheduler.state.SchedulerRunEntry> = emptyList(),
    /** The app's clock — what a timer's or a chrono's run, started from the added elements' actions, is read at. */
    nowMillis: () -> Long = { 0L },
    /** A box bound of the configurations tree picked by a click on the calendar ([SearchDomain.BoxBound]). */
    onPickOnCalendar: (SearchDomain.BoxBound) -> Unit = {},
    /** The Claude Code logs as last read (`App` reads them): the rows of the logs' kinds ([SearchDomain.CLAUDE_KINDS]). */
    claudeLogs: org.example.project.claudelogs.ClaudeLogCatalog = org.example.project.claudelogs.ClaudeLogCatalog.EMPTY,
    onDismiss: () -> Unit,
    /**
     * The configuration — query, checked kinds, filters. Held by `App`, not here: the Configuration Search
     * window edits the same one, and it outlives this window (local-only view state, kept across restarts).
     */
    config: SearchDomain.Config,
    onConfigChange: (SearchDomain.Config) -> Unit,
    /** The configuration this window opened with — what Reset goes back to first ([SearchDomain.resetConfig]). */
    openedConfig: SearchDomain.Config? = null,
    /** What the window is about, on or off: first in its ▾'s "Relevant here" ([SearchDomain.configurationTree]). */
    relevantSettings: List<SearchDomain.Setting> = emptyList(),
    /**
     * Open with the type selector deployed (the calendar's "add…", user rule 2026-10-01): a one-shot — the drop-down
     * opens once and [onKindsDeployed] takes the request back.
     */
    deployKinds: Boolean = false,
    onKindsDeployed: () -> Unit = {},
    /** Opens the Added elements configurations window, which lists every action on the added elements. */
    onOpenAddedConfigurations: () -> Unit = {},
    /**
     * Where the two lines between the three sections stand ([SearchSplits]), when the caller has a word on it (a
     * menu button's window, put back as the button kept it), and each drag of one told back. Null: half and half.
     */
    splits: SearchSplits? = null,
    onSplitsChange: (SearchSplits) -> Unit = {},
    /** Set: this is the window of a cell in Edit Mode, its search section alone ([SearchPicker]). */
    picker: SearchPicker? = null,
    /**
     * User rule 2026-11-12: **a Search window drawn inside another one** — the "List of parents" of the actions section
     * ([LocalEmbeddedSearch]): no frame, no section title, its selection its own (not the app window's), and the bar takes
     * no focus on appearing. Which parts it shows is [splits]' word, as for any Search window.
     */
    embedded: Boolean = false,
    /** The rows of a framed window ([AppWindowFrame]): its header, and its right-click menu, are the frame's ([FrameHead]). */
    frameMenu: WindowMenu? = null,
    /**
     * User 2026-12-12: an [embedded] one that a caller made appear (a drop-down, a right-click menu, a ▾), not a section of
     * a window: its bar opens in edit mode too, while its configuration says so ([SearchDomain.Config.barInEditMode]).
     */
    summoned: Boolean = false,
    /** Drawn inside another ([embedded]): its own id, its ▾'s owner ([EmbeddedSearchRequest.id]). */
    embeddedId: String? = null,
    /**
     * What a row's drop button does, while [SearchDomain.Config.dropButtons] is on: the "List of parents" takes the parent
     * off. Null: the row leaves the list, an excluded element of this window's configuration ([SearchDomain.Filters.excludedElements]).
     */
    onDrop: ((SearchDomain.Result) -> Unit)? = null,
    /** Whether [onDrop] can drop the row: a task's last place in the tree cannot be taken ([ElementTree.canUnlink]). */
    canDrop: (SearchDomain.Result) -> Boolean = { true },
    /**
     * User rule 2026-11-12: **its search bar is a field outside it** ([PopupSearchField], as a picker's is the cell): no bar
     * of its own; the query is the field's, through [config].
     */
    barOutside: Boolean = false,
    /**
     * Anomaly 2026-11-20 (*"I selected the default presence ratio target evolution, but in relative to there is
     * nothing"*): told the rows the user selected that its added elements show without being added ([selectedOnly]), so
     * the field it is the window of acts on them as it acts on the added ones.
     */
    onSelectedAdded: ((List<String>) -> Unit)? = null,
    /**
     * User rule 2026-11-12: **a drop-down's list** ([OptionSearchMenu]): its rows are these entries, not the account's list.
     * They are [SearchDomain.Kind.Option] unless [SearchOptions.rowKinds] gives an entry its domain kind.
     */
    options: SearchOptions? = null,
    /**
     * User rule 2026-11-12: **the actions section** ([AddedActionList]): its rows are these ([SearchDomain.Kind.Action]) —
     * a group or an action, each opened by its arrow, an open action's controls under it.
     */
    actionRows: ActionSearchRows? = null,
    /**
     * User rule 2026-11-13: **the added elements list** ([AddedSearchRows]): its rows are the elements added to the
     * window it is drawn in, a row's menu and its drop button taking them off that list.
     */
    addedList: AddedSearchRows? = null,
    /**
     * User rule 2026-11-13: **the left-side menu** ([MenuSearchRows], [LateralMenu]): its list is the menu's items, drawn
     * by the menu's own code, the bar keeping those it finds; laid out at the menu's width, never at a section's least.
     */
    menuList: MenuSearchRows? = null,
    /**
     * User rule 2026-11-15 (*"Yes, rebuild it"*: the ▾ configurations pop-up a real Search window): **the configurations
     * tree in place of the result list** ([SearchTreeList]) — the window's head, bar, background menu, actions and added
     * elements its own, as any Search window's.
     */
    treeList: SearchTreeList? = null,
    /**
     * docs/general/window_row.md § *Row selection*: the section this window is — the actions, the added elements — and what is selected in
     * it, held by the window it is a section of, which says where its clicks are ([sectionArea]). Null: this window holds its own.
     */
    section: SectionSelection? = null,
    modifier: Modifier = Modifier,
    initialOffset: Offset = Offset.Zero,
    initialSize: Size = Size.Zero,
    onGeometryChange: (Offset, Size) -> Unit = { _, _ -> },
    onRaise: () -> Unit = {},
) {
    // User 2026-12-09 (docs/general/window_row.md: *"The caller defines the search configuration of the window it summons. The user
    // can change it."*): **a window's rows are its configuration's answer** — the left-side menu's ("In the left-side menu
    // of"), a field's entries ("Entries of its field"), the added elements ("Added in window"), the actions ("Actions of
    // window"), each a filter its ▾ lists and turns off. A field that picks a task says "Can be picked here" unless the
    // user turned it off: [SearchDomain.withCallerDefaults], the one place a caller's own rule enters a configuration.
    @Suppress("NAME_SHADOWING")
    val config = SearchDomain.withCallerDefaults(config, picks = picker != null)
    @Suppress("NAME_SHADOWING")
    val openedConfig = openedConfig?.let { SearchDomain.withCallerDefaults(it, picks = picker != null) }
    val frame = if (picker == null && !embedded) rememberWindowFrameState("Search", initialOffset, initialSize) else null
    // User 2026-11-29 (*"Any pop-up window is a search window."*): every Search window's added elements list - the frames',
    // the pop-ups', the windows drawn in another - read off `App`'s one list of them ([SearchDomain.addedListsOf]).
    val searchRegistry = LocalArrowSearches.current
    val addedListsNow = { SearchDomain.addedListsOf(searchRegistry?.searchWindows?.invoke().orEmpty()) }
    // This window's own id among them: its added elements are its "remove", never a "remove from" it.
    val ownWindowId = frame?.id ?: LocalArrowOwner.current
    val query = config.query
    // User rule 2026-11-04: the kinds searched are the checked ones among those offered ([SearchDomain.Config.searchedKinds]).
    val kinds = config.searchedKinds
    val filters = config.filters
    val sorts = config.sorts
    // Which copy of the window this is: its selection is its own (PRD §5, `Alt+←` walks it back).
    val instance = LocalWindowInstance.current?.suffix ?: ""
    // User rule 2026-11-20: its bar's pin ([SearchBarPin]), found by its own id — the same for every Search window.
    val barPin = run {
        val owner = LocalArrowOwner.current
        val root = LocalArrowRoot.current
        val pins = LocalSearchBarPins.current
        // Drawn in a field's window, its pin is that window's caller's (user rule 2026-11-21).
        val caller = LocalFieldCaller.current
        // A window drawn inside another under that window's own id is not that window: its bar is another bar. The
        // left-side menu, drawn inside the app under its own id, is the one embedded window that stores itself.
        val borrowed = embedded && owner == root && menuList == null
        if (barOutside || borrowed || owner == null || root == null || pins == null || !owner.startsWith(root)) null
        else remember(pins, owner, root, caller) { pins(owner, root, caller) }
    }
    // The elements the window this one is a section of shows as added only because they are selected ([LocalNotAdded]).
    val notAddedAbove = LocalNotAdded.current
    // Drawn as a pop-up that can become a window: its head is a window's ([PopupWindowHeadBar]) — the one its host gives
    // (a field's pop-up, the ▾ tree's), else its own below ([ownPopupHead]).
    val givenPopupWindow = LocalSearchPopupWindow.current
    // Drawn as a pop-up: it wears a window's surface itself ([WindowSurface]).
    val popupChrome = LocalPopupChrome.current
    // docs/general/window_row.md § *Pop-up windows*: *"The pop-up window must never be bigger than its list."* A pop-up, and the two
    // right sections of one (Search windows of their own), are as tall as their rows, within the room they are given.
    val fitsList = frame == null && (popupChrome != null || LocalFitsItsList.current)
    // docs/general/window_row.md § Row selection: what is selected in this window's search results ([SectionSelection]). A window drawn
    // inside another under that window's own id (a field's, a menu's) is not that window: its selection is its own.
    val isSection = section != null
    val heldSections = LocalSectionSelections.current.takeIf { frame != null }
    @Suppress("NAME_SHADOWING")
    val section = section ?: run {
        val windowKey = subtreeWindowKey()
        val enclosing = LocalSectionSelection.current
        val place = androidx.compose.runtime.currentCompositeKeyHash.toString(36)
        remember(heldSections, frame?.id, windowKey, enclosing) {
            if (frame == null) SectionSelection("$windowKey/$place", enclosing) else heldSections?.of(frame.id, windowKey) ?: SectionSelection(windowKey, enclosing)
        }.also { own -> if (heldSections == null) androidx.compose.runtime.DisposableEffect(own) { onDispose { own.forget() } } }
    }
    val currentState by rememberUpdatedState(state)
    val latestOnIntent by rememberUpdatedState(onIntent)
    remember(section) {
        section.endCells = { if (section.key in currentState.searchSelections) latestOnIntent(SchedulerIntent.EndSearchSelection(section.key)) }
    }
    val listState = rememberLazyListState(splits?.scrolls?.getOrNull(0) ?: 0, splits?.scrolls?.getOrNull(1) ?: 0)
    androidx.compose.runtime.DisposableEffect(section, listState) {
        section.list = listState
        onDispose { if (section.list === listState) section.list = null }
    }
    // User rule 2026-11-15: narrowed until cut, the list scrolls sideways under Shift+wheel ([shiftWheelScrolls]).
    val listCut = remember { SideCut() }
    // User rule 2026-10-14: typing in the bar brings the result list back to its top.
    ScrollsToTopWhenTyped(query, listState)
    val fieldFocus = remember { FocusRequester() }
    val listFocus = remember { FocusRequester() }
    // The bar holds the focus from the moment the window opens: it is where the user types.
    // A picker's is not: the caret is in the cell (`task-tree.md`: the first letters typed are never lost).
    // Nor an embedded one's: it appears inside a window the user is working in.
    // User 2026-12-12: its configuration's word, on by default ([SearchDomain.Setting.BarInEditMode]).
    LaunchedEffect(Unit) {
        if (config.barInEditMode && ((picker == null && !embedded) || summoned)) runCatching { fieldFocus.requestFocus() }
    }
    // The task tree's rule (its selector's name field above it): while the user is in the search BAR, no row is
    // selected. ↓ or Enter there moves into the list, a click on a row does too, and ↑ on the first row goes back.
    var fieldFocused by remember { mutableStateOf(!embedded) }
    // The picker's list shows a selection only once the keyboard went there, the caret being in the cell until then.
    var listFocused by remember { mutableStateOf(false) }
    // Nor does an info bubble, which nothing touches ([LocalInfoBubble]).
    val infoBubble = LocalInfoBubble.current
    // A task row in its rename-only Edit Mode (the tree's own field, TaskRow's): the task, and what is typed.
    var editingTaskId by remember { mutableStateOf<TaskId?>(null) }
    var editDraft by remember { mutableStateOf("") }
    // User rule 2026-11-11: the head and the sections the background menu took off ([SearchPart]). Here and not in the
    // content: the frame draws the head, and the row menu's "add" is offered while the added elements are there.
    // A picker given nothing opens as the cell's Edit Mode shows it: its search section alone.
    val shownSplits = splits ?: CellEditPopupHost.PICKER_SPLITS.takeIf { picker != null }
    var headerRemoved by remember { mutableStateOf(shownSplits?.headerRemoved == true) }
    // docs/general/window_row.md § caller (user 2026-12-20): the attributes its caller gives it — its sections' heads, its
    // margins — else the window's own default: a pop-up window shows neither ([SearchSplits.sectionHeadsRemovedFor]).
    val isPopupWindow = frame == null && menuList == null && (popupChrome != null || summoned || picker != null)
    var sectionHeadsRemoved by remember { mutableStateOf(SearchSplits.sectionHeadsRemovedFor(shownSplits, popup = isPopupWindow)) }
    var marginsRemoved by remember { mutableStateOf(SearchSplits.marginsRemovedFor(shownSplits, popup = isPopupWindow)) }
    // User 2026-12-20: the background menu's "Show the search configuration" — its ▾ window, opened at each ask.
    var configurationAsked by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    // docs/general/window_row.md (*"a search bar row at the top"*): the bar is a row of the window's configuration, pinned at its top
    // ([SearchDomain.Config.pinned]). [barRemoved] is what an older build kept in the window's parts: it is handed to the
    // configuration once, and hides nothing after that.
    var barRemoved by remember { mutableStateOf(shownSplits?.barRemoved == true) }
    val barShown = !barRemoved && SearchDomain.hasBarRow(config)
    fun setBarShown(show: Boolean) {
        val others = config.pinned - SearchDomain.PINNED_SEARCH_BAR
        onConfigChange(config.copy(pinned = if (show) listOf(SearchDomain.PINNED_SEARCH_BAR) + others else others))
        barRemoved = false
    }
    LaunchedEffect(barRemoved) { if (barRemoved && SearchDomain.hasBarRow(config)) setBarShown(false) }
    var searchRemoved by remember { mutableStateOf(shownSplits?.searchRemoved == true) }
    var actionsRemoved by remember { mutableStateOf(shownSplits?.actionsRemoved == true) }
    var addedRemoved by remember { mutableStateOf(shownSplits?.addedRemoved == true) }
    // The rows whose sub-tree is open, kept with the window's sections ([SearchSplits]), and the one whose sub-tree
    // holds the keyboard, Compose-only.
    var expandedTasks by remember { mutableStateOf(splits?.expandedResults.orEmpty().map { TaskId(it) }.toSet()) }
    var expandedAdded by remember { mutableStateOf(splits?.expandedAdded.orEmpty().map { TaskId(it) }.toSet()) }
    var expandedElements by remember { mutableStateOf(splits?.expandedElements.orEmpty()) }
    val visibleExpandedElements = if (config.showExpandedChildren && !config.expandInPopup) expandedElements else emptySet()
    val toggleElement: (String) -> Unit = { key -> expandedElements = if (key in expandedElements) expandedElements - key else expandedElements + key }
    // Anomaly 2026-11-05: the children under an element's arrow are selected as the rows are ([ElementChildSelection]).
    val childSelection = section.children
    // The key of this window's open sub-tree cells ([SchedulerState.searchExpanded]), for the row menu's retracting.
    val subtreeCellsKey = subtreeWindowKey()
    val elementCategories = remember(state.elementLinks, state.categories) { ElementTree.categoryTitles(state) }
    var subtreeFocusOwner by remember { mutableStateOf<TaskId?>(null) }
    // Anomaly 2026-11-19: down on an expanded task row, up on the row under one, walks INTO its sub-tree - the tree's
    // walk, which goes from a cell to its first child and from a row to the last row drawn above it ([SubtreeEnter]).
    var subtreeEnter by remember { mutableStateOf<Pair<TaskId, SubtreeEnter>?>(null) }
    // The list itself holds the keyboard — not a field or a tree inside one of its rows.
    var listSelfFocused by remember { mutableStateOf(false) }
    // The "Children" action's sub-tree holding the keyboard (user rule 2026-11-12), apart from the rows' own.
    var actionsSubtreeFocus by remember { mutableStateOf<TaskId?>(null) }
    // The pinned parent row of the result list ([pinnedListRow]): the list's top in the window, which an expanded
    // row's sub-tree reckons its own pinned row from, and the row whose sub-tree is pinning a deeper parent there.
    var resultListTop by remember { mutableStateOf<Float?>(null) }
    var resultNestedPin by remember { mutableStateOf<TaskId?>(null) }
    // PRD §10: the row whose minimum time is open as an input — it closes when the selection moves, as in the tree.
    var minTimeEditTaskId by remember { mutableStateOf<TaskId?>(null) }

    // Every path of every task is a walk of every task tree, so it is held on the trees alone — a keystroke
    // in the search bar filters it, it does not redo it. Keyed on the tree fields rather than on the whole
    // state, which every engine tick replaces (records live on the tasks) — ADR 0009.
    // The added elements (the right half), read off the live state the way the result list reads its rows.
    val addedRows =
        if (actionRows != null) {
            // User rule 2026-11-13: the actions section's own added elements are rows of it — actions, by their key; one
            // whose row is gone (its elements left the window's list) is not listed.
            remember(config.added, actionRows.rows) {
                config.added.mapNotNull { key ->
                    actionRows.byKey[key.removePrefix(SearchDomain.Kind.Action.name + "/")]
                        ?.let { SearchDomain.ItemResult(SearchDomain.Kind.Action, it.key, it.title, it.detail) }
                }
            }
        } else if (options != null) {
            // User rule 2026-11-25: a menu's added entries, by the key of each supplied row.
            remember(config.added, options.options, options.rowKinds) {
                val byKey = options.givenRows().associateBy(SearchDomain::keyOf)
                config.added.mapNotNull(byKey::get)
            }
        } else
        remember(
            config.added, state.tasks, state.categories, state.periodKinds, state.panels, state.hiddenPanels, state.alarms,
            state.timers, state.chronos, state.quotas, state.chores, state.histories, state.taskRelations, state.shortcutBindings,
            state.cells, state.lists, windows, state.notificationLog, schedulerRuns, claudeLogs,
        ) {
            // An added task shows its shortest path; listing every path is the result list's walk, not needed here.
            SearchDomain.resolve(state, config.added, { emptyMap() }, windows, schedulerRuns, claudeLogs)
        }
    // "In the left-side menu of" lists the menu's items alone: no task path is read for it, whatever the types.
    val searchesTasks = (SearchDomain.Kind.Task in kinds && filters.menuOf == null) || filters.includedElements.any { it.startsWith(SearchDomain.Kind.Task.name + "/") }
    val allPaths =
        // The added elements list searches no task: its rows are given, each with the path it was resolved at.
        remember(searchesTasks && addedList == null, state.cells, state.lists, state.tasks) {
            if (searchesTasks && addedList == null) SearchDomain.allPathsInAnyTree(state) else emptyMap()
        }
    // User 2026-12-16: how many rows of a kind with no end ([SearchDomain.ENDLESS_KINDS]) are listed; more as its end comes in view.
    var endlessCount by remember { mutableStateOf(org.example.project.scheduler.domain.ElementIntervals.PAGE) }
    val listed: List<SearchDomain.Result> =
        if (treeList != null) {
            // The tree draws what it finds itself ([SearchTreeList]): no row of a list to select.
            emptyList()
        } else if (options?.integers != null && filters.optionsOf != null) {
            // User rule 2026-11-13: a list of integers, with no end ([SearchDomain.integerResults]) — "Entries of its field"'s
            // answer, narrowed by the rest of its configuration (user 2026-12-09).
            val integers = options.integers
            remember(integers, query, kinds, filters) {
                val given = SearchDomain.integerResults(integers.highestLabel, integers.highest, integers.count, query)
                val keptKeys = SearchDomain.entriesKept(state, config, given)
                given.filter { SearchDomain.keyOf(it) in keptKeys }
            }
        } else if (options != null && filters.optionsOf != null) {
            remember(options.options, options.rowKinds, options.checked, query, config.kinds, filters) {
                val givenRows = options.givenRows()
                val rowById = options.options.mapIndexed { index, (id, _) -> id to givenRows[index] }.toMap()
                // User 2026-12-09: "Entries of its field" lists what the field gives, the rest of the configuration narrowing it.
                val keptKeys = SearchDomain.entriesKept(state, config, givenRows)
                val kept = options.options.filter { (id, _) ->
                    if (id in options.separators) config.separators && query.isBlank()
                    else rowById[id]?.let { SearchDomain.keyOf(it) in keptKeys } == true
                }
                // User rule 2026-11-25: the entries its "Entries, in order" names, in that order; none set, all of them.
                val ordered =
                    if (config.entries.isEmpty()) kept
                    else orderedByEntries(kept, config.entries, options.separators) { (id, name) -> options.elementIds[id] ?: name }
                // A separator stands BETWEEN entries: none at an end, none doubled.
                val shown = ordered.filterIndexed { i, (id, _) ->
                    id !in options.separators || (i > 0 && i < ordered.lastIndex && ordered[i + 1].first !in options.separators)
                }
                SearchDomain.optionResults(shown, query, options.checked, creates = options.onCreate != null).map { row ->
                    row.copy(kind = options.rowKinds[row.id] ?: row.kind)
                }
            }
        } else
        remember(
            kinds, query, filters, sorts, allPaths, state.tasks, state.categories, state.periodKinds,
            state.panels, state.hiddenPanels, state.alarms, state.timers, state.chronos, state.quotas, state.chores, state.histories, state.taskRelations,
            state.shortcutBindings, state.cells, state.lists, windows, state.notificationLog, schedulerRuns,
            // The parents of an element ([SearchDomain.Filters.parentsOf]) that are links come and go with them.
            state.elementLinks,
            // The calendar filter's "without removing anything" lays what "Add to the calendar" would, as long as it would.
            config.placement.takeIf { filters.calendarAddKeeping },
            addedRows.takeIf { filters.calendarAddKeeping },
            claudeLogs,
            picker?.eligible,
            config.filters.queryOptions,
            config.extraQueries,
            config.queryFormula,
            // User rule 2026-11-29: "Added in window" reads the added elements of the window it names — this one's (the
            // window the list stands in, for the added elements list), another's by its id — in the order added.
            addedList?.rows,
            addedRows,
            // Another window's lists, read where "Added in window" names one (the registry's maps are snapshot state).
            filters.addedIn?.takeIf { it != SearchDomain.ADDED_IN_THIS_WINDOW }?.let { addedListsNow().map { l -> listOf(l.id, l.added, l.open, l.tab, l.addedShown) } },
            // "The order dragged into" ([SearchDomain.SortKey.Arranged]).
            config.arranged,
            // "Actions of the elements added in window" ([SearchDomain.Filters.actionsOf]): the section's rows as they stand,
            // another window's added elements where it names one.
            actionRows?.rows,
            filters.actionsOf?.takeIf { it != SearchDomain.ADDED_IN_THIS_WINDOW }?.let { addedListsNow().map { l -> l.id to l.added } },
            // "In the left-side menu of" ([SearchDomain.Filters.menuOf]): the menu's items as its bar finds them.
            menuList?.rows,
            config.pinned,
            endlessCount,
        ) {
            val own = addedList?.rows ?: addedRows
            val resolveKeys = { keys: List<String> -> SearchDomain.resolve(state, keys, { allPaths }, windows, schedulerRuns, claudeLogs) }
            val addedRowsOf = { id: String ->
                when (id) {
                    SearchDomain.ADDED_IN_THIS_WINDOW -> own
                    // User request 2026-11-29: every Search window's, pop-ups included, this one's first, each element once.
                    // User request 2026-11-29: only the windows that are what its check boxes ask (open, no tab, list hidden…).
                    SearchDomain.ADDED_IN_ANY_WINDOW -> SearchDomain.addedInAnyWindow(own, addedListsNow(), ownWindowId, filters.addedInWindows, resolveKeys)
                    else -> addedListsNow().firstOrNull { it.id == id }?.added?.let(resolveKeys)
                }
            }
            // User 2026-12-05: "Actions of the elements added in window" - this one's: the window an actions section stands
            // in ([ActionSearchRows.source]), or a window's own added elements; another's, laid out as this one lays them.
            val actionsOf = { id: String ->
                if (id == SearchDomain.ADDED_IN_THIS_WINDOW && actionRows != null) actionRows.source
                else addedRowsOf(id)?.let { SearchDomain.ActionsSource(it, actionRows?.source?.layout ?: config, claudeLogs = claudeLogs, laidOut = state.contextDefaults) }
            }
            val found =
                SearchDomain.results(
                    // An actions section's bar is its layout's ([SearchDomain.Config.actionSearch]: it sorts, or filters, the
                    // actions in their groups), not a name every row must hold.
                    state, kinds, if (actionRows != null) "" else query, { allPaths }, filters, sorts, windows, nowMillis = nowMillis(), layerKindsAt = calendarLayerKindsAt,
                    schedulerRuns = schedulerRuns, placement = config.placement,
                    placementOwnLength = if (filters.calendarAddKeeping) SearchDomain.placementDefaultLength(state, addedRows) else null,
                    claudeLogs = claudeLogs,
                    // User rule 2026-11-13: the global root is a parent a picker can give ("add a parent").
                    withRoot = picker?.eligible?.contains(org.example.project.scheduler.model.WellKnownIds.ROOT_TASK) == true,
                    match = config.filters.queryOptions,
                    extraQueries = config.extraQueries,
                    queryFormula = config.queryFormula,
                    // The added elements list's rows are its "Added in window"'s answer, never given beside its configuration.
                    addedRowsOf = addedRowsOf,
                    arranged = config.arranged,
                    actionsOf = actionsOf,
                    // User 2026-12-09: "In the left-side menu of: this page" - the menu this window is, its items as its bar
                    // finds them (a folder by its items too), in its order.
                    // "Can be picked here" ([SearchDomain.Filters.pickable]): what the field that opened it can take.
                    pickableTasks = picker?.eligible,
                    endlessCount = endlessCount,
                    menuItemsOf = { menu, _ ->
                        menuList?.rows?.takeIf { menu == SearchDomain.MENU_OF_THIS_PAGE }
                            ?.map { SearchDomain.ItemResult(SearchDomain.Kind.MenuItem, it.key, it.title, "") }
                    },
                )
                    // A pinned row stands above the list, once ([SearchDomain.pinnedRows]).
                    .let { rows -> SearchDomain.pinnedKeys(config).takeIf { it.isNotEmpty() }?.let { pinned -> rows.filterNot { SearchDomain.keyOf(it) in pinned } } ?: rows }
            if (addedList != null || actionRows != null) {
                found
            } else if (picker != null) {
                SearchDomain.withPickerCreation(state, found, creation = picker.onNewTask != null)
            } else {
                // One kind checked and nothing of it found: its "creation" row stands in the list.
                SearchDomain.withCreationWhenEmpty(state, found, kinds)
            }
        }
    // User rule 2026-11-14, "Arrange by dragging": a press selects and activates nothing, a held press drags the
    // selected rows, and the order they are dragged into is kept — the menu's by the menu, any other list's in
    // [SearchDomain.Config.arranged]. Not for a drop-down's options nor the actions section: their order is their own.
    val arranging = config.menuCustomizing && options == null && actionRows == null && picker == null
    // User 2026-12-09 (docs/general/window_row.md): **the rows pinned at the top** ([SearchDomain.Config.pinned]) — the bar's is drawn
    // as the window's bar; the left-side menu's page selector is a row the menu gives. Each filter keeps or drops one only
    // from the row it starts at ("Search text from row 2" finds the page selector), so by default none is taken away.
    val pinnedResults = remember(config.pinned, config.filtersFrom, config.query, config.kinds, filters, menuList?.rows) {
        SearchDomain.pinnedRows(
            state, config,
            rowOf = { key ->
                menuList?.byKey?.get(menuItemOf(key))?.takeIf { key == menuListKey(it.key) }
                    ?.let { SearchDomain.ItemResult(SearchDomain.Kind.MenuItem, it.key, it.title, "") }
            },
            barMatches = { row, q -> menuList?.answers?.invoke((row as? SearchDomain.ItemResult)?.id ?: "", q) ?: (q.isBlank() || SearchDomain.matchRank(row.name, q) != null) },
        )
    }
    // User rule 2026-12-01: a list of elements laid out as a tree to navigate while no bar holds text - the task trees,
    // then a node per type ([SearchDomain.navigationTreeOf]). Typed into, every row flat: a name typed finds its row.
    // User 2026-12-22, "Tree by categories": laid out by the categories of the elements listed, in place of their children.
    val layable = !arranging && treeList == null && options == null && actionRows == null && addedList == null && picker == null && menuList == null
    val categoriesCarried =
        if (!config.categoryTree || !layable || config.treeRoot?.startsWith(SearchDomain.CATEGORY_NODE) == false) null
        else remember(listed, state.tasks, state.panels, state.mdElements, state.elementLinks, state.categories, state.elementCategories, state.categorySubLists, state.graphRules, state.cells, state.lists, state.categoryPriorities) {
            val of = ElementTree.ascendants(state)
            val carried = listed.map { of(resultKey(it)) }
            // (the titles of the other elements that are categories too: a task renamed is a category renamed)
            listOf(state.categories.map { it.id to it.title }, carried, SearchDomain.categoryTitlesOf(state, carried.flatten().toSet()), state.categorySubLists, state.graphRules, org.example.project.scheduler.domain.TaskDag.hostKeys(state, org.example.project.scheduler.domain.ElementCategories.inCategoryTree(state)), ElementTree.directParents(state))
        }
    val underElement = config.treeRoot?.startsWith(SearchDomain.CATEGORY_NODE) == false
    val navigation: SearchDomain.NavigationTree? =
        remember(listed, underElement, config.navigationTree, config.categoryTree, config.categoryOrder, state.planResources, query, config.extraQueries, arranging, categoriesCarried) {
            val typed = query.isNotBlank() || config.extraQueries.any { it.isNotBlank() }
            when {
                !layable -> null
                // Under one element, its rows are the graph's, read where it stands ([ElementGraph]).
                underElement -> null
                config.categoryTree -> SearchDomain.categoryTreeOf(state, listed, flat = typed, order = config.categoryOrder)
                config.navigationTree && !typed -> SearchDomain.navigationTreeOf(state, listed)
                else -> null
            }
        }
    // Laid out by categories, no row opens on its own children ([SearchDomain.categoryTreeOf]).
    val byCategory = config.categoryTree && navigation != null
    val taskTreesShown = config.showExpandedChildren && !config.expandInPopup && !byCategory
    val typeRows = navigation?.rowsOf.orEmpty()
    val results: List<SearchDomain.Result> =
        config.treeRoot?.let { root ->
            val typed = query.isNotBlank() || config.extraQueries.any { it.isNotBlank() }
            remember(navigation, listed, root, typed, state.elementCategories, state.elementLinks, state.categorySubLists, state.graphRules, state.cells, state.mdElements) {
                SearchDomain.underTreeRoot(state, navigation, listed, root, typed)
            }
        } ?: navigation?.roots?.map { row ->
            // (a task that holds others there opens on them as any row does, not on its own sub-list)
            if (byCategory && row is SearchDomain.TaskResult && typeRows[SearchDomain.nodeKeyOf(row)]?.isNotEmpty() == true) {
                org.example.project.scheduler.domain.ElementGraph.at(SearchDomain.elementRowOf(row), row.node)
            } else row
        } ?: (pinnedResults + if (arranging) remember(listed, config.arranged) { SearchDomain.arrangedResults(listed, config.arranged) } else listed)
    val count = results.size
    val resultKeys = remember(results) { results.map(::resultKey) }
    // PRD §5: a frame's selected row lives in the state, by its result key, so `Alt+←` can put it back. A key not among the
    // results (another question, a thing deleted) selects none of them: the keys start at the first row.
    val inState = picker == null && !embedded
    var pickerSelectedKey by section::row
    val selectedKey = if (inState) state.windowSelections[windowSelectionKey(HistoryWindow.Search, instance)] else pickerSelectedKey
    val selected = resultKeys.indexOf(selectedKey).coerceAtLeast(0)
    // The rows selected with Ctrl+click and Shift+click (user rule 2026-10-01), by result key — what the row menu's
    // "add" adds. Null: the selection is the selected row alone. Compose-only, like the check boxes; the selected row
    // above (the outline the keys move) stays the state's, so `Alt+←` still walks it.
    var multiSelection by section::rows
    var deselected by section::ended
    // Where a Shift+click's range starts ([ClickSelection]): the last row clicked, or moved to with the keys.
    var selectionAnchor by section::anchor
    // The row this window selected itself, last ([select]): the selected row coming back as that one is no history move.
    var ownSelection by section::own
    // Whether the selected row is one the user selected (a click, the keys), not the row the window starts a new question
    // at ([select]'s `record` false).
    var userSelected by section::byUser
    // The last move of the selection - a click's, the keys', the history's - which the list follows ([RowMove]). Drawn again
    // with no scroll kept, it starts at the row selected in it.
    var moved by remember {
        val from = selectedKey.takeIf { userSelected && !deselected && splits?.scrolls.isNullOrEmpty() }
        mutableStateOf(from?.let { RowMove(it, clicked = false) })
    }
    /**
     * Select the row at [index] — alone: the keys and every other way of selecting one row drop a multi-selection
     * ([clickRow] puts its own back). [record] false is the window's own reset, not a position the user took.
     */
    fun select(index: Int, record: Boolean = true) {
        val key = results.getOrNull(index)?.let(::resultKey)
        // Adjacent rows are ordinary browsing, not a useful history position. Keep the
        // previous farther position so Alt+arrows can return to it directly.
        val closeToCurrent = selected in results.indices && kotlin.math.abs(index - selected) <= 1
        val shouldRecord = record && !closeToCurrent
        multiSelection = null
        deselected = false
        if (record && key != null) moved = RowMove(key, clicked = false)
        childSelection.clear()
        // The section's one selection: no cell of a tree drawn in it holds it any more.
        if (record) section.endCells()
        selectionAnchor = key
        ownSelection = key
        userSelected = record
        if (!inState) {
            pickerSelectedKey = key
            return
        }
        // No "already selected?" test here: this runs from row gestures started long before, whose `selectedKey`
        // would be that old composition's — the reducer answers it against the live state instead.
        onIntent(SchedulerIntent.SelectInWindow(HistoryWindow.Search, instance, key, shouldRecord))
    }
    // A new question starts at its best answer. Not the rows its caller gives being renamed (anomaly 2026-11-26: *"I click
    // 'pin this row', and the row gets selected then unselected and the 'add' row gets selected"* — the entry turned to
    // "unpin this row" and the menu started over on its first): where the rows come from is the question, its filters, not
    // what they are called now — none of them holds the entries' names since 2026-12-09.
    // docs/general/window_row.md § Row selection: a question deselects nothing, only a click does — the rows the user selected stay
    // so, shown while they are listed.
    LaunchedEffect(kinds, query, filters, sorts) {
        val question = listOf(kinds, query, filters, sorts)
        // Drawn again (its section shown again, its page come back to): as it was left.
        if (question == section.question) return@LaunchedEffect
        val opening = section.question == null
        section.question = question
        val chosen = (userSelected && !deselected) || childSelection.selected.isNotEmpty() || section.key in currentState.searchSelections
        if (opening || !chosen) select(0, record = false)
    }
    // The section's one selection: a tree drawn in it takes it from its rows.
    val cellsSelected = state.searchSelections[section.key]
    LaunchedEffect(cellsSelected) { if (cellsSelected != null) section.endRows() }
    // History navigation changes the authoritative row without passing through clickRow. Anomaly 2026-11-14 (*"I do
    // shift+click to select several rows, but it doesn't work. ctrl+click doesn't work either"*): it also ran for the
    // row a click had just selected, a frame after the click, and threw away the Ctrl/Shift selection the click made.
    val drawn = remember(section) { BooleanArray(1) }
    LaunchedEffect(selectedKey) {
        // What a window opened again finds there is no move of the user's.
        val first = !drawn[0]
        drawn[0] = true
        if (first || selectedKey == ownSelection) return@LaunchedEffect
        multiSelection = null
        childSelection.clear()
        section.endCells()
        deselected = selectedKey == null
        userSelected = selectedKey != null
        selectionAnchor = selectedKey
        if (selectedKey != null) moved = RowMove(selectedKey, clicked = false)
    }
    // A list read at its top stays at its top when rows arrive above it. The rows are keyed, and a keyed lazy
    // list anchors its scroll on the first VISIBLE row: a new history unit sorted first (a move of the focus,
    // newest on top) landed just above the view, so the list looked frozen while it was growing (anomaly,
    // 2026-09-25). Whether it was at the top is read before the new rows are laid out — here, in composition —
    // and only as a boolean, so scrolling does not recompose the window.
    val atTop by remember {
        derivedStateOf { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 }
    }
    val stayAtTop = atTop
    LaunchedEffect(selected) { minTimeEditTaskId = null }
    // User rule 2026-11-01: the actions section STARTS at the group asked for ([ActionSearchRows.reveal]).
    // User rule 2026-11-21 (*"scrolled up at maximum where the parent of the 'Calendar' row doesn't appear. It must be this
    // way even if I change the rows appearing in the action section"*): the row asked for stands at the very top, its
    // parent just out of view — however few rows follow it. Where the list ends too soon to scroll it there, the list is
    // given the room it lacks after its last row ([revealRoomPx]), then scrolled again.
    var revealRoomPx by remember { mutableStateOf(0) }
    LaunchedEffect(actionRows?.reveal) {
        val (key, _) = actionRows?.reveal ?: return@LaunchedEffect
        revealRoomPx = 0
        withFrameNanos { }
        val at = results.indexOfFirst { (it as? SearchDomain.ItemResult)?.id == key }
        if (at < 0) return@LaunchedEffect
        listState.scrollToItem(at)
        withFrameNanos { }
        val info = listState.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.index == at } ?: return@LaunchedEffect
        val last = info.visibleItemsInfo.lastOrNull() ?: return@LaunchedEffect
        // Still below the top: the list ended first. Room enough for the row and what follows it to fill the viewport. Not in
        // a pop-up, never bigger than its list: it is scrolled as far as its rows allow.
        if (!fitsList && row.offset > info.viewportStartOffset && last.index == info.totalItemsCount - 1) {
            val fromRowToEnd = last.offset + last.size - row.offset
            revealRoomPx = (info.viewportSize.height - fromRowToEnd - info.afterContentPadding).coerceAtLeast(0)
            withFrameNanos { }
            listState.scrollToItem(at)
        }
    }
    // User 2026-12-16: a list of a kind with no end (intervals of elements, their bounds) asks more the same way.
    val endlessList = options == null && SearchDomain.isEndless(kinds, filters)
    LaunchedEffect(listState, endlessList) {
        if (!endlessList) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow { listState.layoutInfo.let { info -> (info.visibleItemsInfo.lastOrNull()?.index ?: -1) >= info.totalItemsCount - 3 } }
            .distinctUntilChanged()
            .collect { near -> if (near) endlessCount += org.example.project.scheduler.domain.ElementIntervals.PAGE }
    }
    // A drop-down's list with no end ([SearchOptions.onNearEnd]): more is asked as its last rows come in view.
    val latestOnNearEnd by rememberUpdatedState(options?.onNearEnd)
    LaunchedEffect(listState, options?.onNearEnd != null) {
        if (options?.onNearEnd == null) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow { listState.layoutInfo.let { info -> (info.visibleItemsInfo.lastOrNull()?.index ?: -1) >= info.totalItemsCount - 3 } }
            .distinctUntilChanged()
            .collect { near -> if (near) latestOnNearEnd?.invoke() }
    }
    // **The list scrolls when its selection moves, and holds still otherwise** (the task tree's rule, `task-tree.md` § *A list
    // holds still*). Anomaly 2027-01-02: it scrolled back to the selected row, or to its top, each time a row was opened,
    // closed or came - on a phone, far from what was just touched.
    val bandPx = with(LocalDensity.current) { RESULT_ROW_HEIGHT.roundToPx() }
    /** How deep the row at [index] hangs under others of the list: an action under its group, a menu item in its folder. */
    fun depthOf(index: Int): Int? {
        val id = (results.getOrNull(index) as? SearchDomain.ItemResult)?.id
        return actionRows?.byKey?.get(id)?.depth ?: menuList?.byKey?.get(id)?.depth
    }
    /** What the row at [index] opens is drawn under its own line, in the same item of the list. */
    fun holdsRows(index: Int): Boolean =
        when (val row = results.getOrNull(index)) {
            is SearchDomain.TaskResult -> taskTreesShown && row.taskId in expandedTasks
            // An element opened by its arrow, its children under it (anomaly 2026-11-16, the same rule).
            is SearchDomain.ItemResult -> actionRows == null && RESULT_SURFACE + resultKey(row) in visibleExpandedElements
            else -> false
        }
    /** What stands over the list's top once the row at [index] is there: the title of the one it hangs under ([pinnedListRow]). */
    fun titleOver(index: Int): Int = if ((depthOf(index) ?: 0) > 0) bandPx else 0
    suspend fun showRow(index: Int, clicked: Boolean) =
        listState.showRow(
            resultKeys, index, before = if (picker?.leading != null) 1 else 0, above = titleOver(index),
            clicked = clicked, line = bandPx.takeIf { holdsRows(index) },
        )
    // Each move is followed once, as soon as its row is listed: one that leaves the list and comes back is no move.
    val movedAt = remember(moved, resultKeys) { moved?.let { resultKeys.indexOf(it.key) } ?: -1 }
    LaunchedEffect(moved, movedAt >= 0) {
        val move = moved
        if (move == null || movedAt < 0 || move.followed) return@LaunchedEffect
        move.followed = true
        showRow(movedAt, move.clicked)
    }
    // **Another list starts at its top**, or at the row the user selected in it: asked anew by its configuration, or with none
    // of the rows there were (another element's actions). What is typed has its own rule ([ScrollsToTopWhenTyped]), and a
    // row taken off by its own button ([SearchDomain.Filters.excludedElements]) asks nothing anew.
    val listRead = remember { arrayOfNulls<ListRead>(1) }
    LaunchedEffect(kinds, query, filters, sorts, resultKeys) {
        val asked = listOf(
            kinds, filters.copy(excludedElements = emptySet()), sorts,
            config.treeRoot, config.navigationTree, config.categoryTree, config.categoryOrder, config.extraQueries, config.queryFormula,
        )
        val before = listRead[0]
        listRead[0] = ListRead(query, asked, resultKeys)
        if (before == null || before.query != query || before.keys.isEmpty() || before.keys == resultKeys) return@LaunchedEffect
        val were = before.keys.toHashSet()
        if (before.asked == asked && resultKeys.any { it in were }) {
            if (stayAtTop && before.keys.first() != resultKeys.first()) listState.scrollToItem(0)
            return@LaunchedEffect
        }
        val at = if (userSelected && !deselected) resultKeys.indexOf(selectedKey) else -1
        if (at >= 0) showRow(at, clicked = false) else listState.scrollToItem(0)
    }

    val latestConfig by rememberUpdatedState(config)
    /** A drop-down's option clicked ([options]): ticked or picked, or "Select all" over the options listed. */
    fun actOnOption(id: String) {
        val given = options ?: return
        if (id in given.disabled) return
        if (id == SearchDomain.CREATE_OPTION) {
            given.onCreate?.invoke(query.trim())
            return
        }
        if (id == SearchDomain.SELECT_ALL_OPTION) {
            given.onSelectAll(
                results.mapNotNull { (it as? SearchDomain.ItemResult)?.id?.takeIf { row -> row != SearchDomain.SELECT_ALL_OPTION && row != SearchDomain.CREATE_OPTION } },
            )
        } else {
            given.onClick(id)
        }
    }
    fun openSelected() {
        val row = results.getOrNull(selected) ?: return
        if (menuList != null && row.kind == SearchDomain.Kind.MenuItem) {
            if (!arranging) (row as? SearchDomain.ItemResult)?.let { menuList.onActivate(it.id) }
            return
        }
        if (arranging) return
        if (options != null && filters.optionsOf != null) {
            (row as? SearchDomain.ItemResult)?.let { actOnOption(it.id) }
            return
        }
        if (actionRows != null) {
            (row as? SearchDomain.ItemResult)?.let { actionRows.byKey[it.id] }?.let { actionRows.onToggle(it.id) }
            return
        }
        if (row.kind == SearchDomain.Kind.Type) toggleElement(RESULT_SURFACE + resultKey(row))
        else if (picker == null) openers.open(state, row)
        else if (picker.canPick && row is SearchDomain.TaskResult) picker.onPick(row.taskId)
        else if (row.kind == SearchDomain.Kind.Creation) picker.onNewTask?.invoke()
    }
    /** PRD §4 Edit Mode, stuck to Rename: [initial] is the draft to start from (a typed letter, or the title). */
    fun beginEdit(result: SearchDomain.TaskResult, initial: String) {
        if (picker != null) return
        editingTaskId = result.taskId
        editDraft = initial
    }
    /**
     * Leaving Edit Mode: the rename is committed (a blank one is refused by the reducer) unless [cancel], and the
     * selection takes [step] — Enter's step down, Shift+Enter's up, as in the tree.
     */
    fun endEdit(result: SearchDomain.TaskResult, cancel: Boolean, step: Int = 0, refocusList: Boolean = true) {
        if (!cancel && editDraft != result.title) onIntent(SchedulerIntent.RenameTask(result.taskId, editDraft))
        editingTaskId = null
        if (count > 0) select((selected + step).coerceIn(0, count - 1))
        if (refocusList) runCatching { listFocus.requestFocus() }
    }
    /** The row being renamed, if any — what a press elsewhere commits first, as leaving a tree cell does. */
    fun commitOpenEdit(refocusList: Boolean) {
        val id = editingTaskId ?: return
        val row = results.firstOrNull { it is SearchDomain.TaskResult && it.taskId == id } as SearchDomain.TaskResult?
        if (row == null) editingTaskId = null else endEdit(row, cancel = false, refocusList = refocusList)
    }
    /** Whether [row] is a task row showing its sub-tree under it ([SearchTaskRow]'s own test). */
    fun subtreeShown(row: SearchDomain.TaskResult): Boolean =
        picker == null && taskTreesShown && row.taskId in expandedTasks &&
            state.tasks[row.taskId]?.childListId?.let { state.lists[it]?.cellIds?.isNotEmpty() } == true
    // The walks into the trees an open row's CONTENT draws (the actions section's "Children"), by the row's key.
    val contentWalks = remember { HashMap<String, RowContentWalk>() }
    /** A press on a row: it becomes the selection, and the list — not the bar — holds the keyboard. */
    fun selectRow(index: Int) {
        if (editingTaskId != null && (results.getOrNull(index) as? SearchDomain.TaskResult)?.taskId != editingTaskId) {
            commitOpenEdit(refocusList = false)
        }
        select(index)
        section.took = true
        subtreeFocusOwner = null
        runCatching { listFocus.requestFocus() }
    }
    /**
     * The walk leaving what is drawn under the row at [index] (its sub-tree, its content's trees): up (-1) to the row itself,
     * its parent; down (+1) to the row drawn under it (anomaly 2026-11-19).
     */
    fun walkOutOf(index: Int, step: Int) {
        if (step < 0) {
            // Out of a tree an open action draws in its child row: to the action's row, right above it.
            val body = (results.getOrNull(index) as? SearchDomain.ItemResult)?.let { actionRows?.byKey?.get(it.id) }?.sub?.body == true
            selectRow(if (body && index > 0) index - 1 else index)
            return
        }
        val order = shownRowOrder(state, results, visibleExpandedElements, windows, schedulerRuns, claudeLogs, typeRows)
        val at = order.indexOfFirst { it.child == null && it.index == index }
        val target = order.getOrNull(at + 1)
        when {
            target == null -> Unit
            target.child != null -> {
                childSelection.selectRow(target.child)
                runCatching { listFocus.requestFocus() }
            }
            else -> selectRow(target.index)
        }
    }
    // Back in the search bar: a rename left open is committed, as it is when a tree cell is left.
    LaunchedEffect(fieldFocused) { if (fieldFocused) commitOpenEdit(refocusList = false) }
    // The live tree's figures, read as the tree reads them: the absolute priorities and the task colours.
    val priorities = remember(state.cells, state.lists, state.tasks) { SchedulerDomain.absoluteTaskPriorities(state) }
    val taskColors = TaskPalette.sheetColors(rememberTaskHues(state))

    // Ctrl and Shift as held on the last press in the list, for the rows whose own gesture does not say (a tree cell's
    // does: [TaskRow] passes them).
    val pressModifiers = remember { PressModifiers() }
    // Anomaly 2026-11-15 (*""root" is selected in the search section of the focused window, and "Task: root" is selected
    // in the action section"*, neither selected by the user): a Search window shows no row selected until the user selects
    // one in it. The row a new question starts at is where its keys start, not a selection. The lists a key picks from
    // show it: a pop-up's (a menu, a drop-down), a picker's and the left-side menu's while they have the keyboard.
    val keysStartShown = !fieldFocused && subtreeFocusOwner == null &&
        ((picker != null && listFocused) || (options != null && summoned && popupChrome != null) || (menuList != null && listSelfFocused))
    val currentListed = resultKeys.getOrNull(selected).let { it != null && it == selectedKey }
    val chosenListed = userSelected && (multiSelection != null || currentListed)
    // docs/general/window_row.md § Row selection: a row the user selected is so until a click of the section ends it ([sectionArea]) —
    // not where the focus is. A tree's cells hold the section's selection: none of its rows does.
    val hasSelection = count > 0 && !infoBubble && !deselected && cellsSelected == null && (chosenListed || (!userSelected && keysStartShown))
    // The rows' keys start at the first one: nothing was chosen, or what was is not listed.
    val startsAtFirst = childSelection.main == null && !(if (userSelected) currentListed else hasSelection)
    // User rule 2026-11-03: the rows are added from the row menu's "add" alone, on the SELECTED rows — Ctrl+A selects them
    // all. The check boxes, "Select all" and "Add" were the same thing a second way.
    // The selected rows, in the list's order: the Ctrl/Shift multi-selection, else the selected row.
    val selectedShown =
        if (!hasSelection) {
            emptyList()
        } else {
            multiSelection?.let { picked -> resultKeys.filter { it in picked } } ?: listOfNotNull(resultKeys.getOrNull(selected))
        }
    val latestSelectedShown by rememberUpdatedState(selectedShown)
    /** The rows the menu of the row [key] acts on: the selected ones where it is one of them, else that row alone — its right-click selected nothing. */
    fun rowsActedOn(key: String): List<String> = latestSelectedShown.takeIf { key in it } ?: listOf(key)
    /** The row at [index] the only one selected: a click on it (its arrow, a button of it) with others selected beside it. */
    fun leaveAlone(index: Int) { if ((multiSelection?.size ?: 1) > 1) select(index) }
    /**
     * docs/general/window_row.md § *Added elements list section*: *"When a row in the search result section of the window W gets selected,
     * it gets added in the added elements list section of W, in "transparent" mode if it was not already added manually
     * (e.g. via the right-click menu option "add")."* The added elements shown — the list and the actions over it — are those
     * added ([addedRows]), then the selected rows, each once; one no longer selected leaves (user rule 2026-11-15), "add"
     * keeps it. In every window that has the section: not the left-side menu nor the system tray, which have none.
     */
    val selectionShowsAdded = menuList == null && options?.rowsAlone != true
    // User 2026-12-05, "A click adds the row" ([SearchDomain.Config.clickAdds]): the click writes the added elements, so a
    // selected row is not shown added beside them — a second click takes a row out, selected or not.
    val clickAddsRows = config.clickAdds && addedList == null && actionRows == null && options == null && menuList == null && picker == null
    // The left-side menu's own items are no elements of the account: never added ([SearchDomain.Kind.MenuItem]).
    val menuItemKeys = remember(results) { results.filter { it.kind == SearchDomain.Kind.MenuItem }.mapTo(HashSet<String>()) { SearchDomain.keyOf(it) } }
    // Anomaly 2026-11-19 (*"I select a task element, but nothing happens in the action section and 'added elements' list
    // section"*): **every row of the list the user selected is one**, not the result rows alone — a cell of an open row's
    // sub-tree (every task under the root, in the Task trees window) and a child row under an open element too.
    val subtreeSelected =
        // The default sub-tree's cells are the template's, no element of the account.
        cellsSelected?.takeIf { it.list != org.example.project.scheduler.state.DEFAULT_SUBTREE_ROWS }?.selection
            ?.let { sel -> (listOfNotNull(sel.main) + sel.selected).distinct() }.orEmpty()
            .mapNotNull { state.cells[it]?.taskId }.map(SearchDomain::taskKey)
    val childSelected = childSelection.selected.mapNotNull { childSelection.elements[it] }
    // A type node of a tree to navigate opens and closes; a left-side menu's item is no element: neither is added by a click.
    // Nor the global root, which stands for "Task trees" in a tree to navigate: a click there is a way in.
    fun clickAddable(key: String) = key !in menuItemKeys && !key.startsWith(SearchDomain.Kind.Type.name + "/") &&
        key != SearchDomain.taskKey(org.example.project.scheduler.model.WellKnownIds.ROOT_TASK)
    // A "New …" row selected is shown added as any other: docs/general/window_row.md § Added elements list section names no exception.
    fun shownAsAdded(key: String) = key !in config.added && key !in menuItemKeys && !key.startsWith(SearchDomain.Kind.Type.name + "/")
    /**
     * User rule 2026-11-25: an element's key as the window keeps it — a menu's entry by its NAME ([SearchDomain.optionKey]),
     * its row's id being its place in the menu; any other row's own.
     */
    fun elementKeyOf(rowKey: String): String {
        val given = options ?: return rowKey
        if (!rowKey.startsWith(SearchDomain.Kind.Option.name + "/")) return rowKey
        val id = rowKey.substringAfter('/')
        given.elementIds[id]?.let { return SearchDomain.optionKey(it) }
        return given.options.firstOrNull { it.first == id }?.second?.let(SearchDomain::optionKey) ?: rowKey
    }
    val selectedOnly =
        if (!selectionShowsAdded || clickAddsRows) emptyList()
        else (selectedShown.map(::elementKeyOf) + subtreeSelected + childSelected).distinct().filter(::shownAsAdded)
    val notAdded = remember(selectedOnly) { selectedOnly.toSet() }
    if (onSelectedAdded != null) {
        val latestOnSelectedAdded by rememberUpdatedState(onSelectedAdded)
        LaunchedEffect(selectedOnly) { latestOnSelectedAdded(selectedOnly) }
    }
    val shownAddedRows =
        remember(addedRows, selectedOnly, results, options?.options, state.tasks, state.cells) {
            if (selectedOnly.isEmpty()) {
                addedRows
            } else {
                // Read off the rows listed, as they are drawn there (a menu's entries, as they are once added); a row of no
                // list of results (a sub-tree's cell, an element's child) as the added elements read it.
                val byKey = options?.givenRows()?.associateBy(SearchDomain::keyOf) ?: results.associateBy(::resultKey)
                val missing = selectedOnly.filter { it !in byKey }
                val resolved = if (missing.isEmpty()) emptyMap() else SearchDomain.resolve(state, missing, { emptyMap() }, windows, schedulerRuns, claudeLogs).associateBy(SearchDomain::keyOf)
                addedRows + selectedOnly.mapNotNull { byKey[it] ?: resolved[it] }
            }
        }
    /** User 2026-12-05, "A click adds the row" ([SearchDomain.Config.clickAdds]): [keys] clicked, into or out of the added. */
    fun clickAdd(keys: List<String>) {
        val elements = keys.filter(::clickAddable)
        if (elements.isEmpty()) return
        val was = latestConfig
        val added = SearchDomain.withClicked(was.added, elements)
        if (added != was.added) onConfigChange(was.copy(added = added))
    }
    childSelection.onClicked = { keys -> if (clickAddsRows) clickAdd(keys) }
    childSelection.clickOpensNodes = clickAddsRows
    /**
     * A press on the row at [index]: [ClickSelection]'s rule over the result list — Ctrl adds or takes it, Shift takes
     * the range from the anchor, a plain press selects it alone. [keepIfSelected]: a press that must not collapse the
     * selection it lands in — the first press of a tree cell's plain click, which the cell resolves a moment later, or of
     * a drag of the selected rows. The row becomes the selected row either way.
     */
    fun clickRow(index: Int, ctrl: Boolean, shift: Boolean, keepIfSelected: Boolean) {
        val key = resultKeys.getOrNull(index) ?: return
        val current = latestSelectedShown.toSet()
        val kept = multiSelection
        val anchor = selectionAnchor
        selectRow(index)
        moved = RowMove(key, clicked = true)
        if (keepIfSelected && !ctrl && !shift && key in current) {
            multiSelection = kept
            selectionAnchor = anchor
            return
        }
        val next = ClickSelection.click(resultKeys, current, anchor, key, shift = shift, ctrl = ctrl)
        multiSelection = next.selected
        selectionAnchor = next.anchor
        // User 2026-12-05, "A click adds the row" ([SearchDomain.Config.clickAdds]): the click itself adds (a second takes
        // out) — not a tree cell's first press, which its resolution follows ([keepIfSelected]).
        // User 2026-12-05: a node of a tree to navigate is a way in, not an element: a click opens it, as a folder's — a
        // new user clicks once ([PressDomain.TYPE_NODE_OPENS]). Its double-click and Enter still toggle it.
        if (!keepIfSelected && !ctrl && !shift && results.getOrNull(index)?.kind == SearchDomain.Kind.Type) {
            toggleElement(RESULT_SURFACE + key)
            return
        }
        if (clickAddsRows && (!keepIfSelected || ctrl || shift)) {
            clickAdd((if (shift) resultKeys.filter { it in next.selected } else listOf(key)).map(::elementKeyOf))
        }
    }
    /**
     * [keys] into the added elements, each once ([SearchDomain.withAdded]); [replacing]: every element added before
     * leaves the list first, so it holds exactly these.
     */
    fun addKeys(keys: List<String>, replacing: Boolean = false) {
        if (addedList != null) {
            addedList.onAdd(keys, replacing)
            return
        }
        val current = latestConfig
        val next = SearchDomain.withAdded(if (replacing) emptyList() else current.added, keys.map(::elementKeyOf).distinct())
        if (next != current.added) onConfigChange(current.copy(added = next))
    }
    /**
     * The menu of the row [key], "add": the rows it acts on ([rowsActedOn]) into the added elements, in the list's order;
     * [replacing] is its "add and remove the others" (user rule 2026-10-01).
     */
    fun addFrom(key: String, replacing: Boolean = false) = addKeys(rowsActedOn(key), replacing)
    // A child selected: the section's one selection, no row of the list nor cell of a tree in it holds it any more.
    childSelection.onTake = { _ ->
        section.took = true
        deselected = true
        multiSelection = null
        section.endCells()
        // It holds the list's keyboard, as a row does: the arrows go on from it.
        subtreeFocusOwner = null
        runCatching { listFocus.requestFocus() }
    }
    /**
     * User rule 2026-11-25: *"Rows in the search section that appear in the added elements list section must be
     * outlined."* — the added elements' keys, in the search section alone (not the added list, the actions, a menu).
     */
    val addedOutlined: Set<String> =
        remember(config.added, addedList == null, actionRows == null, menuList == null) {
            if (addedList == null && actionRows == null && menuList == null) config.added.toHashSet() else emptySet()
        }
    childSelection.onAdd = { keys, replacing -> addKeys(keys, replacing) }
    // User 2026-12-16 ([SearchDomain.Config.checkBoxes]): the key a row's check box adds; null where it has none (no such mode, a
    // command row, the added elements list itself).
    // An element whose own display mode is "check box" ([org.example.project.scheduler.domain.ElementDisplayModes]) has its box in
    // every list, the window's "Check boxes" off.
    fun checkBoxKey(result: SearchDomain.Result): String? {
        if (addedList != null || actionRows != null || result.kind == SearchDomain.Kind.Creation) return null
        val key = elementKeyOf(resultKey(result))
        val own = org.example.project.scheduler.domain.ElementDisplayModes.modeOf(state, key) == org.example.project.scheduler.domain.DisplayMode.CheckBox
        return key.takeIf { config.checkBoxes || own }
    }
    fun toggleAdded(key: String) {
        val current = latestConfig
        if (key in current.added) onConfigChange(current.copy(added = current.added - key)) else addKeys(listOf(key))
    }
    // The window's right-click menu ([WindowMenu]): the frame's where it draws this one's header, the left-side menu's own.
    val ownMenu = remember { WindowMenu() }
    val windowMenu = frameMenu ?: menuList?.menu ?: ownMenu
    // The window this one is a section of, in whose menu its options stand too ([SectionWindows]).
    val enclosingSections = LocalSectionWindows.current
    childSelection.addedKeys = addedOutlined
    /**
     * User rule 2026-10-07: the menu of a CHILD cell — one of an expanded row's sub-tree, in the result list or in the
     * added elements — offers "add" and "add and remove the others" too: those cells' tasks (a placeholder holds none).
     */
    val addTasks = { taskIds: List<TaskId>, replacing: Boolean ->
        addKeys(taskIds.filter { currentState.tasks[it]?.title?.isNotBlank() == true }.map { SearchDomain.taskKey(it) }.distinct(), replacing)
    }
    /**
     * A task row's menu — the TREE CELL's own ([TaskCellMenuActions], drawn by [TaskCellMenuItems]), so the two
     * offer the same entries. [path] is the one the right-click landed on (the row's shown path, or a line of its
     * list of paths): "go to task tree" goes to THAT occurrence, and the entries that act on a cell (deep copy,
     * collapse, add the default sub-tree) act on it. Built on demand, so it never closes over a stale state.
     */
    /** User rule 2026-11-25: Ctrl+C and the row menu's "copy id" — each element's id ([SearchDomain.copiedId]), a line each. */
    fun copyIds(keys: List<String>) {
        val text = keys.map(::elementKeyOf).distinct().joinToString("\n", transform = SearchDomain::copiedId)
        if (text.isNotEmpty()) writeSystemClipboardText(text)
    }
    /**
     * The row menu's "copy path" of an element: the names of the elements above it — the ones its row is drawn under
     * ([ancestors]), else its first parent's, and theirs ([ElementTree.parentsOf]). Nothing above it: nothing copied.
     */
    fun copyElementPath(key: String?, ancestors: List<String>?, selfName: String? = null) {
        val state = currentState
        val above = ancestors ?: if (key == null) emptyList() else buildList {
            val seen = hashSetOf(key)
            var at: String = key
            while (true) {
                val parent = ElementTree.parentsOf(state, at).firstOrNull { it !in seen } ?: break
                seen += parent
                add(0, parent)
                at = parent
            }
        }
        // User rule 2026-11-25: the path includes the row clicked; each segment its title, its id where it has none.
        val keys = above + listOfNotNull(key)
        if (keys.isEmpty()) return
        val names = SearchDomain.resolve(state, keys, { emptyMap() }, windows, schedulerRuns, claudeLogs).associate { resultKey(it) to it.name }
        val segments = keys.map { k -> SearchDomain.pathSegment(if (k == key && selfName != null) selfName else names[k], k.substringAfter('/')) }
        writeSystemClipboardText(SearchDomain.pathLabel(segments))
    }
    /** A path already named, segment by segment. */
    fun copyPathOf(segments: List<String>) = writeSystemClipboardText(SearchDomain.pathLabel(segments))
    /** The cells under the list [listId] closed in this window's sub-trees ([SchedulerState.searchExpanded]). */
    fun closeSubtreeCells(listId: CellListId, keepLevels: Int = 1) {
        val key = subtreeCellsKey
        val open = currentState.searchExpanded[key].orEmpty()
        val under = SchedulerDomain.cellsUnder(currentState, listId, fromLevel = keepLevels)
        if (open.any { it in under }) onIntent(SchedulerIntent.SetSearchExpanded(key, open - under))
    }
    /**
     * User rule 2026-11-13: what a row's menu holds in the added elements list, where a result row's holds "add": the
     * selected elements off the list, the list down to them, and the actions of the row under the pointer alone.
     */
    fun addedMenu(row: SearchDomain.Result): List<MenuAction>? {
        // User rule 2026-11-29: what a row offers is the configuration's word — "Added elements list" on, the added rows' own.
        if (!config.addedListMode) return null
        val picked = rowsActedOn(resultKey(row)).toSet()
        val given = addedList
        val own =
            if (given != null) {
                listOfNotNull(
                    MenuAction(if (picked.size == 1) "remove" else "remove ${picked.size}", id = "remove") { given.onRemove(picked) },
                    // Nothing to offer once the selection is all the list holds.
                    MenuAction(REMOVE_OTHERS_LABEL) { given.onKeepOnly(picked) }.takeIf { given.rows.size > picked.size },
                    // About the row under the pointer alone, whatever is selected: a group is ONE element's.
                    MenuAction(SHOW_ONLY_ACTIONS_LABEL) { given.onShowOnlyActions(row) },
                )
            } else {
                // A window listing its own added elements by its search: they leave its own list.
                val mine = picked.filterTo(HashSet()) { it in config.added }
                listOfNotNull(
                    MenuAction(if (mine.size == 1) "remove" else "remove ${mine.size}", id = "remove") {
                        onConfigChange(config.copy(added = SearchDomain.removing(config.added, mine)))
                    }.takeIf { mine.isNotEmpty() },
                )
            }
        // User request 2026-11-29 (walked: *"the rows that are in any added elements list right now, and decide which one to
        // remove them from"*): each OTHER Search window whose added elements hold some of them — a pop-up's as a frame's —
        // by name; the choice is the user's, and the change that window's own.
        val host = given?.hostWindowId ?: ownWindowId
        val lists = addedListsNow()
        val elsewhere =
            lists.filter { it.id != host && it.remove != null && it.added.any { key -> key in picked } }.map { list ->
                val there = picked.filterTo(HashSet()) { it in list.added }
                MenuAction("remove from " + SearchDomain.addedInLabel(list.id, lists, windows) + if (there.size == 1) "" else " (${there.size})", id = "remove from") {
                    list.remove?.invoke(there)
                }
            }
        return (own + elsewhere).takeIf { it.isNotEmpty() || given != null }
    }
    fun taskActions(result: SearchDomain.TaskResult, path: List<String>?): TaskCellMenuActions {
        val state = currentState
        val taskId = result.taskId
        val live = state.tasks[taskId]
        val atPath = path?.let { SearchDomain.occurrenceAtPath(state, taskId, it) }
        val occurrence = atPath ?: SchedulerDomain.firstTaskOccurrence(state, taskId)
        val childListId = live?.childListId?.takeIf { state.lists[it]?.cellIds?.isNotEmpty() == true }
        val shownPath = path ?: result.shownPath
        return TaskCellMenuActions(
            onStartNow =
                if (live != null && SchedulerDomain.isPlaceableTask(state, taskId)) {
                    { onStartTaskNow(taskId) }
                } else {
                    null
                },
            // User rule 2026-10-01: a result row's menu ADDS the task to this window's added elements instead of
            // opening its edit window — the window that edits it is this one.
            onEdit = null,
            // User rule 2026-10-01: the menu's "add" adds every SELECTED row where this one is among them ([rowsActedOn]).
            // A picker's rows add once its added elements are shown (user rule 2026-11-11).
            // User rule 2026-11-25: in an Edit Mode's pop-up too — into ITS added elements (its background menu shows them).
            onAdd = if (addedList == null || !config.addedListMode) { { addFrom(resultKey(result)) } } else null,
            onAddReplacing = if (addedList == null || !config.addedListMode) { { addFrom(resultKey(result), replacing = true) } } else null,
            extra = addedMenu(result).orEmpty(),
            onCopyId = { copyIds(listOf(resultKey(result))) },
            // User rule 2026-11-25: the path includes the row clicked — its title, its id where it has none.
            onCopyPath = { writeSystemClipboardText(SearchDomain.pathLabel(shownPath + SearchDomain.pathSegment(live?.title ?: result.title, taskId.value))) },
            onDeepCopy = occurrence?.let { { onDeepCopyCell(it.cellId) } },
            // User 2026-11-27: a task no live cell holds copies itself.
            self = { SubRowSpec(taskId.value, live?.title ?: result.title, ids = listOf(SearchDomain.taskKey(taskId))) },
            // The row's sub-tree is this window's ([SchedulerState.searchExpanded]), never the tree's: closed here.
            onCollapse = childListId?.let { listId ->
                { level ->
                    closeSubtreeCells(listId, level)
                    if (SearchDomain.collapses(0, level)) expandedTasks = expandedTasks - taskId
                }
            },
        )
    }

    /** User rule 2026-11-25: the row menu's entries every element row has, for the element [key] drawn as [rowKey]. */
    fun elementMenu(key: String, rowKey: String, ancestors: List<String>?, selfName: String? = null): RowMenuCommon =
        RowMenuCommon(
            onCopyId = { copyIds(listOf(key)) },
            onCopyPath = { copyElementPath(key, ancestors, selfName) },
            // The rows open under it: drawn on surfaces whose keys start with its own ([childSurface]), a level a ">"
            // further ([elementLevelUnder]). Greyed with none open.
            onCollapse = if (expandedElements.none { it == rowKey || it.startsWith("$rowKey>") }) null else {
                { level ->
                    expandedElements = expandedElements.filterNot { k ->
                        (k == rowKey && SearchDomain.collapses(0, level)) ||
                            (k.startsWith("$rowKey>") && SearchDomain.collapses(elementLevelUnder(rowKey, k), level))
                    }.toSet()
                }
            },
            // User 2026-11-26: every element has its deep copy — a Search window on it, its "Deep copy" group pinned.
            onDeepCopy = ElementTree.kindOf(key)?.takeIf(SearchDomain::deepCopyable)?.let {
                {
                    val rows = SearchDomain.resolve(currentState, listOf(key), { emptyMap() }, windows, schedulerRuns, claudeLogs)
                    actionHandlers.onOpenSearch(
                        SearchDomain.pinnedElementConfig(listOf(key), rows.mapTo(HashSet()) { it.kind }, SearchDomain.deepCopyGroupId(rows)),
                    )
                }
            },
            // User 2026-11-27 (*"'deep copy' must work on any row in the app"*): an element holding no sub-tree (an option, an
            // action, the calendar, a window) copies itself.
            self = { SubRowSpec(key, selfName ?: SearchDomain.resolve(currentState, listOf(key), { emptyMap() }, windows, schedulerRuns, claudeLogs).firstOrNull()?.name ?: key.substringAfter('/'), ids = listOf(key)) },
        )

    childSelection.menuOf = { key, rowKey, ancestors -> elementMenu(key, rowKey, ancestors) }

    /**
     * The drop button of [row] while [SearchDomain.Config.dropButtons] is on — [onDrop], else the row leaves the list as an
     * excluded element. A creation row is a command, not an element of the list: it has none.
     */
    fun dropOf(row: SearchDomain.Result): (() -> Unit)? {
        if (!config.dropButtons || row.kind == SearchDomain.Kind.Creation || !canDrop(row)) return null
        val drop = onDrop
        return if (drop != null) {
            { drop(row) }
        } else {
            {
                val current = latestConfig
                onConfigChange(current.copy(filters = current.filters.copy(excludedElements = current.filters.excludedElements + resultKey(row))))
            }
        }
    }


    // Everything the window shows ([SearchSplits]), read when its head's drag makes a window of it: set as its body draws.
    val shownParts = remember { arrayOfNulls<() -> SearchSplits>(1) }
    // Its header's entries in its right-click menu, where it is drawn in no frame ([PopupHeadState.entries]); set below.
    val headEntries = remember { arrayOfNulls<() -> List<MenuAction>>(1) }
    val windowBody: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
      // Three sections: the search on the left; on the right, the actions on the added elements above the list
      // of the added elements. Both separators are dragged to share the room (Compose-only, like the zoom):
      // each split starts at half and neither section shrinks below its minimum. Their joint moves both at once.
      val density = LocalDensity.current
      val separatorPx = with(density) { SECTION_SEPARATOR_THICKNESS.toPx() }
      var leftShare by remember { mutableStateOf(splits?.left ?: 0.5f) }
      var topRightShare by remember { mutableStateOf(splits?.topRight ?: 0.5f) }
      // Given from outside (a menu button putting its window back, user rule 2026-10-07): taken; a drag tells it back.
      // User rule 2026-10-04: each of the three sections is retracted to its head and expanded again by the little
      // arrow in it ([SectionArrow]). Compose-only, like the splits: a way of looking at the window. A retracted
      // section gives its room to its neighbour, and the separator between the two is gone with it.
      var searchCollapsed by remember { mutableStateOf(splits?.searchHidden ?: false) }
      var actionsCollapsed by remember { mutableStateOf(splits?.actionsHidden ?: false) }
      // The group of actions the added elements' "show only its actions" last asked for, and the count of the asks.
      var actionReveal by remember { mutableStateOf<Pair<String, Int>?>(null) }
      // …or `App` did, for a new element that joined this window: the section opens to show its group.
      LaunchedEffect(actionRevealAsked) {
          if (actionRevealAsked != null) {
              actionsCollapsed = false
              actionReveal = actionRevealAsked to ((actionReveal?.second ?: 0) + 1)
              onActionRevealTaken()
          }
      }
      var addedCollapsed by remember { mutableStateOf(splits?.addedHidden ?: false) }
      // User rule 2026-11-11: the background's menu takes the header and each section off the window, and puts it back
      // expanded ([SearchSplits.headerRemoved]). A picker too: it is the Search window with those parts taken off.
      LaunchedEffect(splits) {
          splits?.let {
              leftShare = it.left
              topRightShare = it.topRight
              searchCollapsed = it.searchHidden
              actionsCollapsed = it.actionsHidden
              addedCollapsed = it.addedHidden
              headerRemoved = it.headerRemoved
              barRemoved = it.barRemoved
              searchRemoved = it.searchRemoved
              actionsRemoved = it.actionsRemoved
              addedRemoved = it.addedRemoved
              it.sectionHeadsRemoved?.let { heads -> sectionHeadsRemoved = heads }
              it.marginsRemoved?.let { margins -> marginsRemoved = margins }
          }
      }
      // The added elements' scroll, told by their list ([AddedSearchRows]).
      var addedScroll by remember { mutableStateOf((splits?.scrolls?.getOrNull(2) ?: 0) to (splits?.scrolls?.getOrNull(3) ?: 0)) }
      // The cells open in this window's sub-trees (anomaly 2026-11-19): the window's own, mirrored into its open rows. None
      // in the state yet (a window come back at a restart): its kept ones, which it gives the state — never the other way.
      val cellsKey = subtreeWindowKey()
      val stateCells = state.searchExpanded[cellsKey]
      val ownCells = stateCells ?: splits?.expandedCells.orEmpty().mapTo(HashSet()) { CellId(it) }
      LaunchedEffect(cellsKey, stateCells == null) {
          if (stateCells == null && ownCells.isNotEmpty()) onIntent(SchedulerIntent.SetSearchExpanded(cellsKey, ownCells))
      }
      fun splitsNow() =
          SearchSplits(
              leftShare, topRightShare, searchCollapsed, actionsCollapsed, addedCollapsed,
              expandedTasks.mapTo(HashSet()) { it.value }, expandedAdded.mapTo(HashSet()) { it.value }, expandedElements,
              expandedCells = ownCells.mapTo(HashSet()) { it.value },
              scrolls = listOf(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset, addedScroll.first, addedScroll.second),
              headerRemoved = headerRemoved, searchRemoved = searchRemoved, actionsRemoved = actionsRemoved, addedRemoved = addedRemoved,
              barRemoved = !barShown,
              sectionHeadsRemoved = sectionHeadsRemoved, marginsRemoved = marginsRemoved,
          )
      // A section retracted or brought back, a row opened or closed, a list come to rest after a scroll, is told as a
      // dragged line is (user rule 2026-11-05: the scrolls are the window's state too). Event-driven: on the scroll's end.
      LaunchedEffect(
          searchCollapsed, actionsCollapsed, addedCollapsed, expandedTasks, expandedAdded, expandedElements, addedScroll,
          headerRemoved, searchRemoved, actionsRemoved, addedRemoved, barRemoved, ownCells, sectionHeadsRemoved, marginsRemoved,
      ) { onSplitsChange(splitsNow()) }
      LaunchedEffect(listState) {
          androidx.compose.runtime.snapshotFlow {
              if (listState.isScrollInProgress) null else listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
          }
              .filterNotNull()
              .distinctUntilChanged()
              .drop(1)
              .collect { onSplitsChange(splitsNow()) }
      }
      // Where its lines stand as laid out ([SectionsLayout]), which a drag starts from where the share does not say it: beside
      // a retracted section, and in a pop-up, whose lists have their word on it. Read by the drags, never while composing.
      val sectionsPlaced = remember { mutableStateOf<SectionsPlaced?>(null) }
      val lineMoves by remember { derivedStateOf { sectionsPlaced.value?.lineMoves ?: true } }
      // User rule 2026-10-07: each section is resized up to the edges of the window — no least width or height.
      // Anomaly 2026-10-21 (*"the line must be draggable even if its section got minimized"*): a drag of the line beside
      // a retracted section brings the section back at the size the drag gives it, from where the line stands.
      val dragLeftShare = { delta: Float ->
          val placed = sectionsPlaced.value
          val room = (placed?.width ?: 0) - separatorPx
          if (searchCollapsed && placed != null && room > 0f) {
              leftShare = (placed.leftWidth / room).coerceIn(0f, 1f)
              searchCollapsed = false
          }
          leftShare = draggedSplit(leftShare, delta, room, minPx = 0f)
      }
      // The line stands under the actions as laid out: their head, or all the room the added elements' head leaves; in a
      // pop-up, where its lists let it stand.
      val topRightFromLine = {
          val placed = sectionsPlaced.value
          val room = (placed?.height ?: 0) - separatorPx
          if (placed != null && room > 0f) topRightShare = (placed.topRightHeight / room).coerceIn(0f, 1f)
      }
      val dragTopRightShare = { delta: Float ->
          val room = (sectionsPlaced.value?.height ?: 0) - separatorPx
          if ((actionsCollapsed || addedCollapsed) && room > 0f) {
              topRightFromLine()
              actionsCollapsed = false
              addedCollapsed = false
          }
          topRightShare = draggedSplit(topRightShare, delta, room, minPx = 0f)
      }
      val takeTopRightLine = { if (fitsList) topRightFromLine() }
      val tellSplits = { onSplitsChange(splitsNow()) }
      // What the window shows now, for the window a drag of its head makes of it (user 2026-12-20).
      shownParts[0] = { splitsNow() }
      // User rule 2026-10-13: a row's right-click menu opens at the pointer in this window ([LocalRowMenusAtPointer]).
      // User rule 2026-10-18: the right-click this window came from, for every time field of its actions ([RightClickTimeButton]).
      androidx.compose.runtime.CompositionLocalProvider(
          LocalElementRowsHost provides remember(openers, onIntent) { ElementRowsHost(openers, onIntent) },
          LocalRowMenusAtPointer provides true,
          LocalCalendarClickMillis provides config.calendarClickMillis,
      ) {
      // What is left on screen: the left section, and the right side while one of its two is there.
      val searchShown = !searchRemoved
      val rightShown = !(actionsRemoved && addedRemoved)
      // What the window's menu says of its parts, and a part it toggled applied.
      fun removedNow() =
          SearchSplits(
              headerRemoved = headerRemoved, searchRemoved = searchRemoved, actionsRemoved = actionsRemoved, addedRemoved = addedRemoved,
              barRemoved = !barShown, sectionHeadsRemoved = sectionHeadsRemoved,
          )
      fun applyToggled(part: SearchPart) {
          val next = part.toggled(splitsNow())
          headerRemoved = next.headerRemoved
          if (next.barRemoved == barShown) setBarShown(!next.barRemoved)
          searchRemoved = next.searchRemoved
          actionsRemoved = next.actionsRemoved
          addedRemoved = next.addedRemoved
          searchCollapsed = next.searchHidden
          actionsCollapsed = next.actionsHidden
          addedCollapsed = next.addedHidden
          next.sectionHeadsRemoved?.let { sectionHeadsRemoved = it }
      }
      // User 2026-12-20: *"the option to show the search configuration (useful when there is no search bar row)"* — its ▾
      // window, whether its bar is shown or not. A window whose bar is a field outside it (a picker's cell, a field's
      // pop-up) has its ▾ there.
      val ownsItsBar = picker == null && !barOutside
      fun configurationEntry(): List<MenuAction> =
          if (!ownsItsBar) emptyList()
          else listOf(MenuAction(SHOW_SEARCH_CONFIGURATION, id = SHOW_SEARCH_CONFIGURATION_ID) { configurationAsked++ })
      val partsNow: () -> List<MenuAction> = {
          partsMenuActions(
              removed = removedNow(),
              more = menuList?.backgroundActions.orEmpty(),
              // docs/general/window_row.md: the left-side menu and the system tray *"has no header, no sections, and its background right-click menu
              // doesn't have the options to show them"*. User rule 2026-11-15: *"when the search bar is the element (the
              // caller), then the search configuration of the right-click menu must remove the 'hide the search bar'"* — a
              // field's pop-up, a cell's picker: the bar is what opened it.
              parts = (if (menuList != null || options?.rowsAlone == true) listOf(SearchPart.Bar) else SearchPart.entries)
                  .let { if (barOutside || picker != null) it - SearchPart.Bar else it },
              after = configurationEntry(),
          ) { part -> applyToggled(part) }
      }
      androidx.compose.runtime.SideEffect { windowMenu.parts = partsNow }
      // A section: its options stand in the tree of the menu of the window it is a section of, while it is drawn.
      if (enclosingSections != null && isSearchSection(actionRows, addedList)) {
          androidx.compose.runtime.DisposableEffect(enclosingSections, actionRows != null) {
              val place = if (actionRows != null) ACTIONS_SECTION_PLACE else ADDED_SECTION_PLACE
              val section = SectionWindows.Section(
                  title = if (actionRows != null) "Actions on the added elements" else "Added elements",
                  entries = { windowMenu.parts() },
                  sections = windowMenu.sections,
              )
              enclosingSections.put(place, section)
              onDispose { enclosingSections.remove(place, section) }
          }
      }
      Box(
          Modifier.fillMaxWidth().weight(1f, fill = !fitsList)
              // A right-click no row, field or control answered (they consume theirs): the window's own menu.
              // User rule 2026-11-21: *"The right-click menu of the background of the three sections of the search window
              // must be only for the whole search window, even if the three sections are search windows themselves."* A
              // section — the actions section, the added elements list — has no background menu of its own: its right-click
              // goes on to the window it is a section of ([isSearchSection]), whose menu has its options in its tree.
              .then(contextMenuModifier(enabled = !isSearchSection(actionRows, addedList), key = "search-background") { windowMenu.open = true })
              // What is in neither of its right sections nor on a line is its search results section's (docs/general/window_row.md § Row
              // selection); a section's own area is told by the window it is a section of.
              .then(if (isSection) Modifier else Modifier.sectionArea(section)),
      ) {
      // In a frame, the frame draws it ([AppWindowFrameContent]).
      if (frame == null && frameMenu == null) {
          if (menuList != null) WindowMenuDrawn(windowMenu, org.example.project.scheduler.domain.ContextDomain.LEFT_MENU) { emptyList() }
          else WindowMenuDrawn(windowMenu) { headEntries[0]?.invoke().orEmpty() }
      }
      val searchList = rememberCallerList()
      val searchFolded = searchCollapsed && picker == null
      fun shownAs(removed: Boolean, folded: Boolean) =
          if (removed) SectionShown.Removed else if (folded) SectionShown.Folded else SectionShown.Open
      // One layout for every Search window, a pop-up as tall as its rows. Its shares are read as it is laid out: a dragged
      // line re-lays the window out, it does not recompose it.
      SectionsLayout(
          fitted = fitsList,
          left = shownAs(!searchShown, searchFolded),
          topRight = shownAs(actionsRemoved, actionsCollapsed),
          bottomRight = shownAs(addedRemoved, addedCollapsed),
          leftShare = { leftShare },
          topRightShare = { topRightShare },
          onPlaced = { sectionsPlaced.value = it },
      ) {
        if (!searchShown) {
            // Taken off: nothing of it, not even its arrow.
        } else if (searchFolded && sectionHeadsRemoved) {
            // User 2026-12-20: folded, its head hidden — nothing of it; the drag of its line opens it.
            androidx.compose.foundation.layout.Spacer(Modifier.layoutId(SectionPlace.Left).width(0.dp))
        } else if (searchFolded) {
            // Retracted: a strip as wide as its arrow, the whole height.
            Column(Modifier.layoutId(SectionPlace.Left).padding(horizontal = 6.dp, vertical = 10.dp)) {
                SectionArrow(collapsed = true, onToggle = { searchCollapsed = false })
            }
        } else
        Column(
            modifier = Modifier
                .layoutId(SectionPlace.Left)
                // docs/general/window_row.md § caller: the window's list of rows — its bar and its results ([CallerList]).
                .callerList(searchList)
                // A section squeezed to an edge shows nothing: cut, never spilled over its neighbour.
                .clipToBounds()
                .scrollsFromAround(listState)
                .padding(horizontal = if (marginsRemoved) 0.dp else 10.dp, vertical = if (marginsRemoved) 0.dp else 6.dp),
            verticalArrangement = Arrangement.spacedBy(if (infoBubble || options?.rowsAlone == true) 0.dp else 4.dp),
        ) { ProvideCallerList(searchList) {
            if (!sectionHeadsRemoved && (frame != null || isPopupWindow)) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { this[GeneralMdMarks.Head] = Unit }) {
                SectionArrow(collapsed = false, onToggle = { searchCollapsed = true })
                // One line, never wrapped: a section narrowed to an edge cuts its title, it does not squeeze it.
                // User rule 2026-11-26: how many elements it lists, as the added elements' title says theirs — its creation
                // rows ("New task") are no element; a tree draws what it finds itself, uncounted.
                val listedCount = if (treeList != null) 0 else results.count { it.kind != SearchDomain.Kind.Creation }
                Text(
                    "Search" + if (listedCount == 0) "" else "  ·  $listedCount",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.togglesSection { searchCollapsed = true },
                )
            }
            // User rule 2026-10-07: the search header is as compact as the actions section ([CompactFields]: the bar
            // one task cell tall). Since 2026-11-04 it is the bar and the configurations arrow alone, and it takes the
            // section's own width: laid out wider and cut at the edge (`keepsWidthAbove`), the arrow at its right was
            // cut off in a window of usual size — the bar narrows instead, and the arrow stays in view.
            CompactFields {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(COMPACT_ROW_GAP),
            ) {
            // --- The configuration ------------------------------------------------------------------
            // Leaves the bar on a press outside it ([leaveFocusOnOutsidePress]): the completion list is part of it.
            val barEditor = rememberFocusOutsidePressEditor(fieldFocused)
            // User rule 2026-11-04: a picker's bar IS the task cell being edited (its cross included, the same
            // `SearchBarCross`): no second bar here, so the completion list comes first, under the cell's switch.
            // User 2026-12-20 (*"the option to show the search configuration (useful when there is no search bar row)"*): no
            // bar, the ▾ its background menu asked for stands where the bar's would, unseen — the bar's row, of no height.
            if (picker == null && !barOutside && !barShown && configurationAsked > 0)
            Row(
                modifier = Modifier.fillMaxWidth().height(0.dp).callerRow(0, org.example.project.scheduler.domain.SearchDomain.PINNED_SEARCH_BAR),
                horizontalArrangement = if (LocalPopupFarSide.current == FarSide.Left) Arrangement.Start else Arrangement.End,
            ) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalInCallerRow provides true,
                    LocalArrowOwner provides if (embedded && treeList == null) embeddedId else LocalArrowOwner.current,
                ) {
                    Box(Modifier.size(0.dp).clipToBounds()) {
                        ConfigurationTreeArrow(
                            state, config, openedConfig, onConfigChange, nowMillis, windows, claudeLogs, onPickOnCalendar,
                            depth = treeList?.arrowDepth ?: 0,
                            relevant = relevantSettings,
                            openAsked = configurationAsked,
                        )
                    }
                }
            }
            if (picker == null && !barOutside && barShown)
            Row(
                // docs/general/window_row.md: the search bar is an input field in a row — the first of its window's list.
                modifier = Modifier.fillMaxWidth().callerRow(0, org.example.project.scheduler.domain.SearchDomain.PINNED_SEARCH_BAR),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
    androidx.compose.runtime.CompositionLocalProvider(LocalInCallerRow provides true) {
                // User rule 2026-11-19: in a window that appears, the ▾ stands on its side furthest from its caller.
                val barArrow: @Composable () -> Unit = {
                // User rule 2026-11-04: the header is the bar alone, and at its right the arrow that opens the tree of
                // every configuration (the types, Reset, the filters, the sorting — what the header's buttons were).
                // A window drawn inside another names its ▾ after its own id where it has one (user 2026-12-05,
                // [EmbeddedSearchRequest.id]), else its ▾ window keeps its own state ([ArrowSearches]).
                // A ▾ pop-up's arrow opens the configurations of the pop-up's own search, one level down, named after it
                // ([SearchTreeList.arrowDepth]) — at every depth: docs/general/window_row.md, *"Every window is associated to another
                // search window called its search configuration window"*, a ▾ window included. Nothing deeper is built
                // until that ▾ is opened.
                androidx.compose.runtime.CompositionLocalProvider(LocalArrowOwner provides if (embedded && treeList == null) embeddedId else LocalArrowOwner.current) {
                    ConfigurationTreeArrow(
                        state, config, openedConfig, onConfigChange, nowMillis, windows, claudeLogs, onPickOnCalendar,
                        depth = treeList?.arrowDepth ?: 0,
                        relevant = relevantSettings,
                        openAsked = configurationAsked,
                    )
                }
                }
                if (LocalPopupFarSide.current == FarSide.Left) barArrow()
                // User rule 2026-11-06: the bar's right-click menu is the field's own (match case and whole word, which it
                // held from 2026-11-04, are in the configurations tree alone).
                Box(Modifier.weight(1f)) {
                run {
                // The one search bar of the app ([SearchBar]).
                SearchBar(
                    query,
                    { onConfigChange(SearchDomain.withChanged(config, config.copy(query = it), listOf(SearchDomain.Setting.SearchText), nowMillis())) },
                    "Search",
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(fieldFocus)
                        .onFocusChanged {
                            // Leaving the bar is something else than typing in it (user rule 2026-11-20).
                            if (fieldFocused && !it.isFocused) barPin?.runEnded()
                            fieldFocused = it.isFocused
                        }
                        .outsidePressPart(barEditor)
                        // ↓ or Enter leave the bar for the list, onto its first row; every other key types.
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            // User rule 2026-11-20: ↑ / ↓ walk the bar's pin ([SearchBarPin]) while it has a text to go
                            // to; at its end ↓ goes to the row below, as Enter does, and ↑ is the field's own. Any key
                            // that does not change the text ends the run of keystrokes.
                            if (barPin != null) {
                                if (!typesInBar(event)) barPin.runEnded()
                                val plain = !event.isCtrlPressed && !event.isMetaPressed && !event.isAltPressed && !event.isShiftPressed
                                if (plain && (event.key == Key.DirectionUp || event.key == Key.DirectionDown) &&
                                    barPin.step(event.key == Key.DirectionUp, query)
                                ) {
                                    return@onPreviewKeyEvent true
                                }
                            }
                            val intoList =
                                event.key == Key.DirectionDown || event.key == Key.Enter || event.key == Key.NumPadEnter
                            if (!intoList || count == 0) return@onPreviewKeyEvent false
                            selectRow(0)
                            true
                        },
                )
                }
                }
                if (LocalPopupFarSide.current != FarSide.Left) barArrow()
    }
            }
            val completionOptions =
                remember(config.completion, query, state.titleToTaskIds) { SearchDomain.completionOptions(state, config.completion, query) }
            CompletionList(completionOptions, Modifier.outsidePressPart(barEditor)) { onConfigChange(config.copy(query = it)) }
            }
            }

            // --- The result list --------------------------------------------------------------------
            // Narrowed, the list is cut — laid out at the sections' least width, never squeezed row by row.
            // The left-side menu's list is the menu's own items, at the menu's width ([MenuSearchRows]).
            // User rule 2026-11-16: a pop-up opened from one of its rows stands off it ([LocalCallerList]), as shown.
            val resultListBounds = remember { arrayOfNulls<androidx.compose.ui.geometry.Rect>(1) }
            // The task rows' one sideways scroll ("Row layout", user rule 2026-11-22), its bar drawn under the list.
            val sharedRowScroll = rememberScrollState()
            run {
            Box(
                Modifier.fillMaxWidth().weight(1f, fill = !fitsList)
                    .then(if (menuList != null) Modifier else Modifier.keepsWidthAbove(popupChrome?.rowsFrom ?: COMPACT_SECTION_MIN_WIDTH, listCut))
                    .onGloballyPositioned {
                        resultListTop = it.positionInWindow().y
                        resultListBounds[0] = it.boundsInWindow()
                    },
            ) {
                if (treeList != null) {
                    // User 2026-11-27 (*"I right-click a row, and I get only 'add'"*): the tree's rows are this window's
                    // result rows — the one row, the one row menu, the one double-click — with what the tree adds to them.
                    treeList.content(
                        TreeRows(add = { keys -> addKeys(keys) }) { spec ->
                            val key = resultKey(spec.item)
                            ItemResultRow(
                                kindWidth = spec.kindWidth,
                                outlined = elementKeyOf(key) in addedOutlined,
                                item = spec.item,
                                categories = elementCategories[key].orEmpty(),
                                // A category opens its children in a pop-up of its own, on hover: no arrow under it.
                                expanded = false,
                                onToggleExpand = {},
                                query = query,
                                selected = spec.revealing,
                                inSelection = false,
                                onSelect = {},
                                onOpen = { openers.open(state, spec.item) },
                                onDoubleClick = {
                                    if (SearchRowOpeners.doubleClickOpens(spec.item.kind)) openers.open(state, spec.item)
                                    else addKeys(listOf(key))
                                },
                                onAdd = { addKeys(listOf(key)) },
                                onAddReplacing = { addKeys(listOf(key), replacing = true) },
                                rowMenu = elementMenu(key, TREE_SURFACE + key, null),
                                onPrimaryRelease = spec.onClick,
                                leading = spec.leading,
                                trailing = spec.trailing,
                                showArrow = false,
                                nameWidth = spec.nameWidth,
                                namePath = spec.namePath,
                                kindShown = spec.kindShown,
                            )
                        },
                    )
                } else if (count == 0) {
                    Text(
                        text =
                            when {
                                menuList != null -> menuList.noneListed
                                actionRows != null -> actionRows.noneListed
                                kinds.isEmpty() -> "Tick a kind to look for."
                                filters.activeCount > 0 -> "Nothing passes the filters."
                                query.isBlank() -> "Nothing of these kinds yet."
                                else -> "Nothing matches."
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        // The list's one row while it lists nothing (docs/general/window_row.md § *UI components*).
                        modifier = Modifier.callerRow(0, "nothing listed"),
                    )
                } else {
                    // The list holds the keyboard once the user leaves the bar: the tree's keys, for its rows.
                    val isSelected = { index: Int -> resultKeys.getOrNull(index)?.let { it in selectedShown } == true }
                    val rowSelected = { index: Int -> index == selected && isSelected(index) }
                    // A row of the multi-selection other than the selected one: the tree's lighter selection grey.
                    val rowInSelection = { index: Int -> index != selected && isSelected(index) }
                    // The pinned parent row ([pinnedListRow], the task tree's one rule): which item, and the sub-tree that
                    // pins a deeper one. ONE row (anomaly 2026-11-19: "Calendar: Calendar" and "Calendar" were stacked —
                    // a chain of every open row above, a second rule beside the tree's): the direct parent of what shows
                    // right below the band — an action's group over its actions, an open row over its own content.
                    val pinned by remember(listState, bandPx, results, actionRows, visibleExpandedElements, taskTreesShown) {
                        derivedStateOf {
                            val info = listState.layoutInfo
                            listOfNotNull(pinnedListRow(
                                info.visibleItemsInfo.map { PinItem(it.index, it.offset, it.size) }, info.viewportStartOffset, bandPx.toFloat(),
                                // An action under its group, a menu item in its folder (anomaly 2026-11-19: folders were never pinned).
                                depthOf = ::depthOf,
                                // docs/general/window_row.md: rows shown beneath an expanded row count as rows; an open action's
                                // controls are a row one level under it ([SearchDomain.SubRow.body]), pinned by depth.
                                holdsRows = { i -> holdsRows(i) && (results.getOrNull(i) as? SearchDomain.TaskResult)?.let { it.taskId == resultNestedPin } != true },
                            ))
                        }
                    }
                    val pinScope = rememberCoroutineScope()
                    /** A press on the title kept over the list: one on its row, which the list scrolls back to. */
                    fun clickPinned(index: Int, ctrl: Boolean, shift: Boolean, keep: Boolean = false) {
                        clickRow(index, ctrl, shift, keepIfSelected = keep)
                        moved = resultKeys.getOrNull(index)?.let { RowMove(it, clicked = false) }
                    }
                    /** That title's row closed: what it hid goes, and the row stands under the title of what it hangs from itself. */
                    fun backToPinned(index: Int) { pinScope.launch { listState.scrollToItem(index, -titleOver(index)) } }
                    val resultKindWidth = rememberKindSectionWidth(results)
                    // User rule 2026-11-22, "Row layout": the task rows show the parts it lists, a title whole, and scroll
                    // sideways TOGETHER (one scroll state) where one is wider than the list — every row as wide as the
                    // widest, so the bands line up and the bar under the list is the scroll of them all.
                    val rowLayout = config.rowLayout.takeIf { it.isNotEmpty() }
                    val rowScroll = sharedRowScroll
                    val partWidths = remember(rowLayout) { androidx.compose.runtime.mutableStateMapOf<TaskId, Int>() }
                    var listWidthPx by remember { mutableStateOf(0) }
                    val widestRowPx by remember(partWidths) {
                        derivedStateOf { maxOf(listWidthPx, partWidths.values.maxOrNull() ?: 0) }
                    }
                    val widestRow = with(LocalDensity.current) { widestRowPx.toDp() }
                    // A task row, for the list and for its pinned copy ([headOnly]): one drawing, so the two cannot
                    // look different. The copy is never in Edit Mode or in the min-time input — one field a session.
                    val taskRow: @Composable (Int, SearchDomain.TaskResult, Boolean) -> Unit = { index, result, headOnly ->
                        val pick = picker?.let { p -> Modifier.pickOnClick { if (p.canPick) p.onPick(result.taskId) } } ?: Modifier
                        val under = expandedPopup(state, config, SearchDomain.taskKey(result.taskId), SearchDomain.nodeKeyOf(result), typeRows, windows, claudeLogs, onIntent)
                        Box(pick) { androidx.compose.runtime.CompositionLocalProvider(LocalExpandedPopup provides under) {
                        SearchTaskRow(
                            state = state,
                            result = result,
                            outlined = elementKeyOf(resultKey(result)) in addedOutlined,
                            picking = picker != null,
                            query = query,
                            selected = rowSelected(index),
                            inSelection = rowInSelection(index),
                            editing = !headOnly && editingTaskId == result.taskId,
                            editDraft = editDraft,
                            expanded = result.taskId in expandedTasks && !config.expandInPopup,
                            showExpandedChildren = config.showExpandedChildren,
                            opens = !byCategory,
                            priorities = priorities,
                            taskColor = taskColors[result.taskId],
                            minTimeEditing = !headOnly && minTimeEditTaskId == result.taskId,
                            actions = { path -> taskActions(result, path) },
                            onSelect = { selectRow(index) },
                            onAlone = { leaveAlone(index) },
                            onClickRow = { ctrl, shift, keep ->
                                // Selecting the pinned copy brings its real row into view, as the tree's does.
                                if (headOnly) clickPinned(index, ctrl, shift, keep) else clickRow(index, ctrl, shift, keep)
                            },
                            onBeginEdit = { beginEdit(result, result.title) },
                            onDraftChange = { editDraft = it },
                            onEndEdit = { step -> endEdit(result, cancel = false, step = step) },
                            onCancelEdit = { endEdit(result, cancel = true) },
                            onToggleExpand = {
                                expandedTasks =
                                    if (result.taskId in expandedTasks) expandedTasks - result.taskId
                                    else expandedTasks + result.taskId
                            },
                            onActivateMinTime = {
                                selectRow(index)
                                minTimeEditTaskId = result.taskId
                            },
                            onIntent = onIntent,
                            onSetWeightWindow = onSetWeightWindow,
                            onSetRelativeWindow = onSetRelativeWindow,
                            onOpenTaskEdit = openers.onOpenTaskEdit,
                            onDeepCopyCell = onDeepCopyCell,
                            onGoToTaskTree = { taskId -> onGoToTaskTree(taskId, null) },
                            subtreeFocused = subtreeFocusOwner == result.taskId,
                            onSubtreeFocus = { focused ->
                                if (focused) subtreeFocusOwner = result.taskId
                                else if (subtreeFocusOwner == result.taskId) subtreeFocusOwner = null
                            },
                            headOnly = headOnly,
                            kindWidth = resultKindWidth,
                            onAddTasks = addTasks,
                            clipTop = { resultListTop },
                            scrollListBy = { px -> listState.animateScrollBy(px) },
                            onNestedPin = { on ->
                                if (on) resultNestedPin = result.taskId
                                else if (resultNestedPin == result.taskId) resultNestedPin = null
                            },
                            subtreeEnter = subtreeEnter?.takeIf { it.first == result.taskId }?.second,
                            // Up on its first cell is this row; down on its last, the row drawn under it (anomaly 2026-11-19).
                            onSubtreeWalkOut = { step -> walkOutOf(index, step) },
                            layout = rowLayout?.let { parts ->
                                RowLayout(parts, rowScroll, widestRow) { width ->
                                    if (partWidths[result.taskId] != width) partWidths[result.taskId] = width
                                }
                            },
                        )
                        } }
                    }
                    val arrange = remember(listState) { ArrangeState(listState) }
                    run {
                        val given = { key: String -> menuList?.byKey?.get(menuItemOf(key)) }
                        arrange.depthOf = { given(it)?.depth ?: 0 }
                        arrange.parentOf = { key -> given(key)?.parent?.let(::menuListKey) }
                        arrange.movable = { given(it)?.movable ?: true }
                        arrange.canGroup = menuList?.onGroup != null
                    }
                    LaunchedEffect(arranging) { if (!arranging) arrange.cancel() }
                    // The release of a drag: the menu moves its items itself; any other list keeps the order it was given.
                    fun endArrange() = arrange.end(
                        inOrder = { keys -> resultKeys.filter { it in keys } },
                        onGroup = { keys, onto -> menuList?.onGroup?.invoke(keys.map(::menuItemOf), menuItemOf(onto)) },
                        onArrange = { keys, before, parent ->
                            if (menuList != null) menuList.onArrange(keys.map(::menuItemOf), before?.let(::menuItemOf), parent?.let(::menuItemOf))
                            // User request 2026-11-29: with its sort, so the order stays once dragging is off.
                            else onConfigChange(SearchDomain.withArrangedDrop(config, resultKeys, keys, before))
                        },
                    )
                    LaunchedEffect(menuList?.scrollToEnd) {
                        if ((menuList?.scrollToEnd ?: 0) == 0) return@LaunchedEffect
                        withFrameNanos { }
                        if (count > 0) listState.animateScrollToItem(count - 1)
                    }
                    val dropColor = CalColors.accent
                    LazyColumn(
                        state = listState,
                        verticalArrangement = Arrangement.spacedBy(menuList?.rowGap ?: 0.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            bottom = (menuList?.bottomPadding ?: 0.dp) + with(LocalDensity.current) { revealRoomPx.toDp() } +
                                (if (rowLayout != null) ROW_SCROLLBAR_ROOM else 0.dp),
                        ),
                        modifier = Modifier
                            .then(if (fitsList) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
                            // (the tray's one row always fits: no scrollbar to leave room for)
                            .padding(end = if (infoBubble || options?.rowsAlone == true) 0.dp else SCROLLBAR_ROOM)
                            .onSizeChanged { listWidthPx = it.width }
                            .then(with(arrange) { Modifier.dropIndicator(dropColor, menuList?.levelStep ?: 0.dp) })
                            .shiftWheelScrolls(listState, listCut)
                            .focusRequester(listFocus)
                            .onFocusChanged {
                                listFocused = it.hasFocus
                                listSelfFocused = it.isFocused
                            }
                            .focusable()
                            .recordPressModifiers(pressModifiers)
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                // A row's sub-tree reads its own keys (it is the tree's own view).
                                if (subtreeFocusOwner != null) return@onPreviewKeyEvent false
                                // So does a tree or a field inside a row's content (an open action's "Children", its
                                // fields): their arrows are theirs, never a move of this list (anomaly 2026-11-19).
                                if (!listSelfFocused && editingTaskId == null) return@onPreviewKeyEvent false
                                // In Edit Mode the row's field owns the keys; Escape abandons the rename.
                                if (editingTaskId != null) {
                                    val edited = results.firstOrNull { it is SearchDomain.TaskResult && it.taskId == editingTaskId }
                                    if (event.key == Key.Escape && edited is SearchDomain.TaskResult) {
                                        endEdit(edited, cancel = true)
                                        return@onPreviewKeyEvent true
                                    }
                                    return@onPreviewKeyEvent false
                                }
                                // What Enter, typing and Ctrl+C act on: a row selected, never the one the keys start at.
                                val current = results.getOrNull(selected)?.takeIf { hasSelection }
                                val ctrl = event.isCtrlPressed || event.isMetaPressed
                                when {
                                    // The rows as drawn, the open elements' children included ([shownRowOrder]).
                                    // ← and → walk as ↑ and ↓, the tree's keys (anomaly 2026-11-19: the tree's sub-tree
                                    // walked on them, the list holding it did nothing).
                                    event.key == Key.DirectionDown || event.key == Key.DirectionUp ||
                                        event.key == Key.DirectionRight || event.key == Key.DirectionLeft -> {
                                        val down = event.key == Key.DirectionDown || event.key == Key.DirectionRight
                                        if (count == 0) return@onPreviewKeyEvent true
                                        val order = shownRowOrder(state, results, visibleExpandedElements, windows, schedulerRuns, claudeLogs, typeRows)
                                        val at = childSelection.main?.let { main -> order.indexOfFirst { it.child?.rowKey == main } }?.takeIf { it >= 0 }
                                            ?: order.indexOfFirst { it.child == null && it.index == selected }
                                        // User rule 2026-11-24: ← on a row an expansion shows goes to its direct parent — the
                                        // child row it hangs under, or the result row; a result row walks up as ↑.
                                        val shownFrom = order.getOrNull(at)?.takeIf { event.key == Key.DirectionLeft && it.child != null }
                                        if (shownFrom != null) {
                                            val parent = shownFrom.parentChild
                                            if (parent != null) childSelection.selectOnly(parent.rowKey, parent.key) else select(shownFrom.index)
                                            return@onPreviewKeyEvent true
                                        }
                                        // Nothing selected yet ([startsAtFirst]): the first ↓ is the first row.
                                        val next = if (startsAtFirst && down) 0 else at + if (down) 1 else -1
                                        val target = order.getOrNull(next)
                                        // The tree's walk through an expanded task row's sub-tree (anomaly 2026-11-19):
                                        // down goes from the row to its first cell, up from the row under it to its last.
                                        val into =
                                            if (down) order.getOrNull(at)?.takeIf { it.child == null && !startsAtFirst }
                                            else target?.takeIf { it.child == null }
                                        val intoTask = (into?.let { results.getOrNull(it.index) } as? SearchDomain.TaskResult)
                                            ?.takeIf { subtreeShown(it) }
                                        if (intoTask != null) {
                                            subtreeEnter = intoTask.taskId to SubtreeEnter(
                                                step = if (down) 1 else -1,
                                                tick = (subtreeEnter?.second?.tick ?: 0) + 1,
                                            )
                                            return@onPreviewKeyEvent true
                                        }
                                        // The same walk into the trees an open action's content draws (its "Children").
                                        // The trees stand in the action's child row ([SearchDomain.SubRow.body]): ↓ onto that
                                        // row goes into them at once.
                                        val intoContent = into?.let { contentWalks[resultKeys.getOrNull(it.index)] }
                                            ?: target?.takeIf { down && it.child == null }?.let { contentWalks[resultKeys.getOrNull(it.index)] }
                                        if (intoContent != null && intoContent.enterAt(if (down) 1 else -1)) {
                                            // The tree's cell is the section's one selection now: this list's rows have none,
                                            // as after a press on that cell, until the walk comes back to one.
                                            section.endRows()
                                            return@onPreviewKeyEvent true
                                        }
                                        when {
                                            // Onto the bar, the row above the first one: that one is selected no more.
                                            next < 0 -> if (runCatching { fieldFocus.requestFocus() }.isSuccess) section.end()
                                            target == null -> Unit
                                            target.child != null -> childSelection.selectRow(target.child)
                                            else -> select(target.index)
                                        }
                                        true
                                    }
                                    // User rule 2026-11-03: Ctrl+A selects every row, which the menu's "add" then adds.
                                    ctrl && event.key == Key.A && picker == null -> {
                                        if (count > 0) {
                                            childSelection.clear()
                                            section.endCells()
                                            deselected = false
                                            userSelected = true
                                            multiSelection = resultKeys.toSet()
                                        }
                                        true
                                    }
                                    event.key == Key.Enter || event.key == Key.NumPadEnter -> {
                                        val child = childSelection.main?.let { main ->
                                            shownRowOrder(state, results, visibleExpandedElements, windows, schedulerRuns, claudeLogs, typeRows)
                                                .firstOrNull { it.child?.rowKey == main }?.child
                                        }
                                        val childRow = child?.row
                                        when {
                                            child == null -> if (current != null) openSelected()
                                            childRow != null -> openers.open(state, childRow)
                                            // The blank row ending a list of children: its pop-up (user rule 2026-11-25).
                                            else -> childSelection.openPopup(child.rowKey)
                                        }
                                        true
                                    }
                                    // User rule 2026-11-25: Ctrl+C copies the id of ANY row — the selected children, else
                                    // the selected rows ([copyIds]); a blank row has none.
                                    ctrl && event.key == Key.C -> {
                                        val children = childSelection.selected.mapNotNull { childSelection.elements[it] }
                                        copyIds(children.ifEmpty { latestSelectedShown })
                                        true
                                    }
                                    // PRD §4: typing on a selected task row enters Edit Mode — renaming, always. What
                                    // counts as typing is the tree's own rule ([printableChar]): a bare Shift (held
                                    // for a shift-click) is no text, though desktop reports it as U+FFFF.
                                    current is SearchDomain.TaskResult && picker == null && !ctrl && !event.isAltPressed -> {
                                        val typed = event.printableChar() ?: return@onPreviewKeyEvent false
                                        beginEdit(current, typed)
                                        true
                                    }
                                    else -> false
                                }
                            },
                    ) {
                        picker?.leading?.let { lead -> item(key = "picker/leading") { lead() } }
                        itemsIndexed(results, key = { _, r -> resultKey(r) }) { index, result ->
    androidx.compose.runtime.CompositionLocalProvider(LocalInCallerRow provides true) {
                            val rowKey = resultKey(result)
                            // "Arrange by dragging": the row's press is the list's — selecting, dragging, never acting.
                            val arranged =
                                if (!arranging) Modifier
                                else with(arrange) {
                                    Modifier.followsDrag(rowKey).arrangePress(
                                        rowKey,
                                        onPress = { ctrl, shift ->
                                            clickRow(index, ctrl, shift, keepIfSelected = true)
                                            // The selection as that press left it (the shown one is a frame behind).
                                            val picked = multiSelection
                                            val moving = picked?.takeIf { rowKey in it }?.let { p -> resultKeys.filter { it in p } } ?: listOf(rowKey)
                                            if (menuList?.byKey?.get(menuItemOf(rowKey))?.movable != false) arrange.start(moving, rowKey)
                                        },
                                        onDrag = { dy -> arrange.by(dy) },
                                        onEnd = { endArrange() },
                                        // A click that did not drag, on a row of a multi-selection: that row alone, as anywhere.
                                        onClick = { ctrl, shift -> if (!ctrl && !shift) clickRow(index, false, false, keepIfSelected = false) },
                                    )
                                }
                            // User rule 2026-11-15: an element listed only because it is selected in the results,
                            // never added by its menu — and an action on such elements alone — is drawn greyer.
                            val notAddedRow = notAddedAbove.isNotEmpty() && when {
                                addedList != null -> resultKey(result) in notAddedAbove
                                actionRows != null -> (result as? SearchDomain.ItemResult)?.let { actionRows.byKey[it.id] }?.group?.members
                                    ?.let { members -> members.isNotEmpty() && members.all { SearchDomain.keyOf(it) in notAddedAbove } } == true
                                else -> false
                            }
                            // Anomaly 2026-11-25 (*"The outline must not be around all its children. It must be around only
                            // the rows that appear there"*): the row itself is outlined ([rowOutlined]), never the box that
                            // also holds what it opens.
                            val rowOutlined = elementKeyOf(rowKey) in addedOutlined
                            Box(Modifier.listPart(ListPart.Item).then(arranged).then(if (notAddedRow) Modifier.transparentRow() else Modifier)) {
                            // The left-side menu's items: drawn by the menu, selected and arranged by the list.
                            val given = (result as? SearchDomain.ItemResult)?.takeIf { it.kind == SearchDomain.Kind.MenuItem }?.let { menuList?.byKey?.get(it.id) }
                            if (menuList != null && given != null) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .callerRow(0, rowKey, isSelected(index)) { leaveAlone(index) }
                                        .then(selectionLook(rowSelected(index), rowInSelection(index)))
                                        .then(
                                            if (arranging) Modifier
                                            else Modifier.modifiedPressSelects(rowKey) { ctrl, shift -> clickRow(index, ctrl, shift, keepIfSelected = false) },
                                        ),
                                ) { menuList.row(given.key, arranging) }
                                return@CompositionLocalProvider
                            }
                            // User rule 2026-11-12: a row of the actions section — a result row like any other, its arrow
                            // opening it, an open action's controls under it.
                            val actionRow = actionRows?.let { given -> (result as? SearchDomain.ItemResult)?.let { given.byKey[it.id] } }
                            if (actionRows != null && actionRow != null && result is SearchDomain.ItemResult) {
                                val inlineRow = actionRow.sub?.inline == true
                                val bodyRow = actionRow.sub?.body == true
                                actionRows.wrap(actionRow) {
                                    Column(Modifier.fillMaxWidth()) {
                                        ItemResultRow(
                                            outlined = rowOutlined,
                                            kindWidth = resultKindWidth,
                                            item = result,
                                            categories = emptyList(),
                                            expanded = actionRow.open,
                                            onToggleExpand = { actionRows.onToggle(actionRow.id) },
                                            query = query,
                                            selected = rowSelected(index),
                                            inSelection = rowInSelection(index),
                                            // Anomaly 2026-11-14 (*"I do shift+click to select several rows, but it
                                            // doesn't work. ctrl+click doesn't work either"*): it selected the row alone.
                                            onSelect = { clickRow(index, pressModifiers.ctrl, pressModifiers.shift, keepIfSelected = false) },
                                            onAlone = { leaveAlone(index) },
                                            onOpen = {},
                                            onDoubleClick = { actionRows.onToggle(actionRow.id) },
                                            // User rule 2026-11-13: a row of the section is added to the section's own
                                            // list, whose actions are about it ([SearchDomain.AddedAction.ActionContexts]).
                                            onAdd = { addFrom(rowKey) },
                                            onAddReplacing = { addFrom(rowKey, replacing = true) },
                                            hasMenu = true,
                                            // An action is open on its controls, not on children: retracting closes it.
                                            // Anomaly 2026-11-26: "copy path" and "collapse sub-trees" act on the section's
                                            // rows; anomaly 2026-11-27: "deep copy" copies the rows under one ([deepCopyOf]).
                                            rowMenu = RowMenuCommon(
                                                onCopyId = { copyIds(listOf(resultKey(result))) },
                                                onCopyPath = { copyPathOf(actionRows.pathOf(actionRow)) },
                                                onCollapse = actionRows.openUnder(actionRow, 0).takeIf { it.isNotEmpty() }?.let {
                                                    { level ->
                                                        val under = actionRows.openUnder(actionRow, level)
                                                        actionRows.onClose?.invoke(under) ?: under.forEach(actionRows.onToggle)
                                                    }
                                                },
                                                // User rule 2026-11-25: a row of an actions section can be pinned.
                                                extra = listOfNotNull(
                                                    actionRows.onPin?.let { pin ->
                                                        if (actionRows.pinned == actionRow.id) MenuAction(UNPIN_ROW_LABEL, id = PIN_ROW_ID) { pin(null) }
                                                        else MenuAction(PIN_ROW_LABEL, id = PIN_ROW_ID) { pin(actionRow.id) }
                                                    },
                                                ) + actionRows.menuOf(actionRow),
                                                deepCopyPopup = actionRows.deepCopyOf(actionRow),
                                            ),
                                            depth = actionRow.depth,
                                            problem = actionRow.problem,
                                            fittedNames = actionRow.names,
                                            // User 2026-11-26: a row that is its field ("context", "states") draws it on itself.
                                            // User 2026-12-10 (*"I don't see the button to show all the pairs at the right end of each of
                                            // the three rows"*): its own end (the pairs' button, a bin) after the field it draws.
                                            trailing = if (inlineRow) {
                                                val end = actionRows.trailingOf(actionRow)
                                                if (end == null) { { actionRows.content(actionRow) } }
                                                else { {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        Box(Modifier.weight(1f)) { actionRows.content(actionRow) }
                                                        end()
                                                    }
                                                } }
                                            } else actionRows.trailingOf(actionRow),
                                            trailingFills = inlineRow,
                                            showArrow = !inlineRow,
                                            showLine = !bodyRow,
                                            leading = actionRows.leadingOf(actionRow),
                                            // An open row's controls are a child row of it, which draws them alone (user
                                            // 2026-12-13, [SearchDomain.SubRow.body]): a press between them is that row's.
                                            under = if (bodyRow) { {
                                                val walk = remember { RowContentWalk() }
                                                walk.out = { step -> walkOutOf(index, step) }
                                                val walkKey = resultKeys.getOrNull(index)
                                                if (walkKey != null) {
                                                    androidx.compose.runtime.DisposableEffect(walkKey, walk) {
                                                        contentWalks[walkKey] = walk
                                                        onDispose { if (contentWalks[walkKey] === walk) contentWalks.remove(walkKey) }
                                                    }
                                                }
                                                androidx.compose.runtime.CompositionLocalProvider(LocalRowContentWalk provides walk) {
                                                    actionRows.content(actionRow)
                                                }
                                            } } else null,
                                        )
                                    }
                                }
                                return@CompositionLocalProvider
                            }
                            // User rule 2026-11-25: a separator row is a line, nothing to select or act on.
                            if (result is SearchDomain.ItemResult && options != null && result.id in options.separators) {
                                HorizontalDivider(Modifier.fillMaxWidth().padding(vertical = 4.dp))
                                return@Box
                            }
                            // User rule 2026-11-12: with the drop buttons on, each element has one at its right.
                            // User rule 2026-11-29: the button the element's own "Clicks and keys" put on its row.
                            // User 2026-12-01: "Text at the left of a row" stands at the left of the row at its place.
                            RowPressButton(state, result, openers, onIntent, shown = !arranging, leftText = config.rowText?.takeIf { it.row == index + 1 }?.text) {
                            DropButtonRow(id = rowKey, drop = dropOf(result), selected = isSelected(index), onAlone = { leaveAlone(index) }) {
                            when (result) {
                                is SearchDomain.TaskResult -> taskRow(index, result, false)
                                // A picker's creation row makes the cell's new task at one click, as a task row picks.
                                // User rule 2026-11-21: an option with a pop-up of its own shows it while hovered.
                                is SearchDomain.ItemResult -> {
                                // calendar requirements.md § drag in the calendar: P's rows wear their check box and their arrow
                                // while its configuration has the display mode "user drag on calendar option" on.
                                val dragRowsBare = options?.dragOnCalendar == true && !config.userDragOnCalendarOption
                                val hoverPopup = options?.hoverPopup?.takeIf { !dragRowsBare }?.invoke(result.id)
                                // User 2026-12-05: its pop-up has an id — the menu's, then the entry's ([HoverPopupRow.keptId]).
                                val hoverId = if (hoverPopup == null) null else LocalArrowOwner.current?.let { "$it/" + (options.elementIds[result.id] ?: result.id) }
                                WithHoverPopup(hoverPopup, hoverId) { Column(
                                    Modifier.fillMaxWidth()
                                        .then(picker?.onNewTask?.let { make -> Modifier.pickOnClick(make) } ?: Modifier),
                                ) {
                                    val elementKey = RESULT_SURFACE + resultKey(result)
                                    // User rule 2026-11-12: a drop-down's option — ticked or picked at a click.
                                    val option = options
                                    val selectAll = result.id == SearchDomain.SELECT_ALL_OPTION
                                    val under = if (option != null) null else expandedPopup(state, config, resultKey(result), SearchDomain.nodeKeyOf(result), typeRows, windows, claudeLogs, onIntent)
                                    androidx.compose.runtime.CompositionLocalProvider(LocalExpandedPopup provides under) { ItemResultRow(
                                        outlined = rowOutlined,
                                        kindWidth = resultKindWidth,
                                        item = result,
                                        categories = elementCategories[resultKey(result)].orEmpty(),
                                        expanded = elementKey in expandedElements && !config.expandInPopup,
                                        onToggleExpand = { toggleElement(elementKey) },
                                        showArrow = typeRows[SearchDomain.nodeKeyOf(result)]?.isEmpty() != true,
                                        query = query,
                                        selected = rowSelected(index),
                                        inSelection = rowInSelection(index),
                                        onSelect = { clickRow(index, pressModifiers.ctrl, pressModifiers.shift, keepIfSelected = false) },
                                        onAlone = { leaveAlone(index) },
                                        // An option acts on the RELEASE of its click ([pickOnRelease]). Its right-click opens the
                                        // one row menu, as every row's (user rule 2026-11-25); "check only this" is in it.
                                        onPrimaryRelease = option?.let {
                                            {
                                                select(index)
                                                section.took = true
                                                actOnOption(result.id)
                                            }
                                        },
                                        // User rule 2026-11-27, "Right-click checks it alone": a check box's row checked alone at the
                                        // release, every other unchecked; Shift + right-click still opens its menu.
                                        onSecondaryRelease = option?.takeIf {
                                            config.rightClickChecksAlone && it.checked != null && !selectAll && result.id != SearchDomain.CREATE_OPTION
                                        }?.let { o -> { o.onSolo(result.id) } },
                                        onOpen = {
                                            if (result.kind == SearchDomain.Kind.Type) toggleElement(elementKey) else openers.open(state, result)
                                        },
                                        // User rule 2026-10-01: a double-click ADDS the element (a task row's enters
                                        // Edit Mode, the tree's rule) — never opens another window on it. A "creation"
                                        // row and a workplace setup are the exceptions: commands, not elements to add.
                                        onDoubleClick = {
                                            if (option != null) Unit
                                            // User rule 2026-12-01: a type node of a tree to navigate opens and closes.
                                            else if (result.kind == SearchDomain.Kind.Type) toggleElement(elementKey)
                                            // An added element is added already: its double-click opens it.
                                            else if (addedList != null || SearchRowOpeners.doubleClickOpens(result.kind)) openers.open(state, result)
                                            else addKeys(listOf(resultKey(result)))
                                        },
                                        checkBox = option?.checked?.takeIf { !selectAll && !dragRowsBare && result.id != SearchDomain.CREATE_OPTION }?.let { result.id in it }
                                            // User 2026-12-16: "Check boxes" — checked while the row is an added element; pressed, added or taken out.
                                            ?: checkBoxKey(result)?.let { it in config.added },
                                        onCheckBox = if (option != null) null else checkBoxKey(result)?.let { key -> { toggleAdded(key) } },
                                        // User rule 2026-11-21: a row that shows a window when hovered says so by its arrow,
                                        // before its name: at the row's far end it stood past the menu's edge, out of view.
                                        trailing = option?.trailing?.takeIf { !selectAll }?.invoke(result.id),
                                        trailingFills = false,
                                        under = option?.under?.takeIf { !selectAll }?.invoke(result.id),
                                        problem = option?.problem?.takeIf { !selectAll }?.invoke(result.id),
                                        leading = run {
                                            val mark = option?.leading?.takeIf { !selectAll }
                                            if (hoverPopup == null) mark?.let { draw -> { draw(result.id) } }
                                            else { { HoverPopupArrow(); mark?.invoke(result.id) } }
                                        },
                                        // User rule 2026-11-25: an option's right-click opens the one row menu — "add" putting it
                                        // in THIS list's added elements, by its name ([SearchDomain.optionKey]).
                                        hasMenu = !selectAll && result.id != SearchDomain.CREATE_OPTION,
                                        enabled = option == null || result.id !in option.disabled,
                                        onAdd = { addFrom(rowKey) },
                                        onAddReplacing = { addFrom(rowKey, replacing = true) },
                                        menuActions = addedMenu(result)
                                            ?: option?.checked?.let { listOf(MenuAction(CHECK_ONLY_LABEL) { option.onSolo(result.id) }) },
                                        rowMenu = if (option != null) {
                                            RowMenuCommon(
                                                onCopyId = { copyIds(listOf(resultKey(result))) },
                                                onCopyPath = { copyPathOf(listOfNotNull(option.listName) + result.name) },
                                                onCollapse = null,
                                                self = { SubRowSpec(result.id, result.name, ids = listOf(resultKey(result))) },
                                            )
                                        } else elementMenu(resultKey(result), elementKey, null),
                                        timerRun = if (result.kind == SearchDomain.Kind.Timer) {
                                            {
                                                actionHandlers.timerRun(
                                                    setOf(AlarmWindowSubject(result.id, AlarmWindowSubject.Kind.Timer)),
                                                    true,
                                                )
                                            }
                                        } else null,
                                    ) }
                                    if (elementKey in visibleExpandedElements) {
                                        ElementChildren(
                                            SearchDomain.nodeKeyOf(result), RESULT_SURFACE, 1, setOf(resultKey(result)), state, windows, schedulerRuns, claudeLogs,
                                            expandedElements, toggleElement, openers, onIntent, resultKindWidth, childSelection, typeRows,
                                        )
                                    }
                                } }
                                }
                            }
                            }
                            }
                            }
    }
                        }
                    }
                    // Drawn after the list so they cover the rows scrolled under them; opaque, one row tall each, the
                    // outermost first. User rule 2026-11-12, the actions section: **the title of what is shown stays in
                    // view**. Pressed, a pinned row keeps its place: what it hid goes, and the list scrolls back to it.
                    for ((slot, index) in pinned.withIndex()) {
                        val row = results.getOrNull(index) ?: continue
                        // A menu's folder: drawn by the menu, as its row is; pressed, the list scrolls back to it.
                        val folder = (row as? SearchDomain.ItemResult)?.takeIf { it.kind == SearchDomain.Kind.MenuItem }?.let { menuList?.byKey?.get(it.id) }
                        if (menuList != null && folder != null) {
                            Box(
                                Modifier
                                    .align(Alignment.TopStart)
                                    .offset(y = RESULT_ROW_HEIGHT * slot)
                                    .fillMaxWidth()
                                    .padding(end = 12.dp)
                                    .height(RESULT_ROW_HEIGHT)
                                    .clipToBounds()
                                    .background(MaterialTheme.colorScheme.surface)
                                    .rowOfSection(isSelected(index)) { leaveAlone(index) }
                                    .then(selectionLook(rowSelected(index), rowInSelection(index)))
                                    .modifiedPressSelects(resultKeys.getOrNull(index) ?: "") { ctrl, shift -> clickPinned(index, ctrl, shift) },
                                contentAlignment = Alignment.CenterStart,
                            ) { menuList.row(folder.key, false) }
                            continue
                        }
                        val action = (row as? SearchDomain.ItemResult)?.let { actionRows?.byKey?.get(it.id) }
                        val openElement = (row as? SearchDomain.ItemResult)?.takeIf { action == null }
                        if (row !is SearchDomain.TaskResult && action == null && openElement == null) continue
                        Box(
                            Modifier
                                .align(Alignment.TopStart)
                                .offset(y = RESULT_ROW_HEIGHT * slot)
                                .fillMaxWidth()
                                .padding(end = 12.dp)
                                .height(RESULT_ROW_HEIGHT)
                                .clipToBounds()
                                .background(MaterialTheme.colorScheme.surface),
                        ) {
                            if (row is SearchDomain.TaskResult) {
                                taskRow(index, row, true)
                            } else if (action != null && actionRows != null && row is SearchDomain.ItemResult) {
                                ItemResultRow(
                                    kindWidth = resultKindWidth,
                                    item = row,
                                    categories = emptyList(),
                                    expanded = true,
                                    onToggleExpand = {
                                        actionRows.onToggle(action.id)
                                        backToPinned(index)
                                    },
                                    query = query,
                                    selected = rowSelected(index),
                                    inSelection = rowInSelection(index),
                                    onSelect = { clickPinned(index, pressModifiers.ctrl, pressModifiers.shift) },
                                    onAlone = { leaveAlone(index) },
                                    onOpen = {},
                                    onDoubleClick = {
                                        actionRows.onToggle(action.id)
                                        backToPinned(index)
                                    },
                                    onAdd = {},
                                    onAddReplacing = {},
                                    hasMenu = false,
                                    depth = action.depth,
                                )
                            } else if (openElement != null) {
                                val elementKey = RESULT_SURFACE + resultKey(openElement)
                                ItemResultRow(
                                    kindWidth = resultKindWidth,
                                    item = openElement,
                                    categories = elementCategories[resultKey(openElement)].orEmpty(),
                                    expanded = true,
                                    onToggleExpand = {
                                        toggleElement(elementKey)
                                        backToPinned(index)
                                    },
                                    query = query,
                                    selected = rowSelected(index),
                                    inSelection = rowInSelection(index),
                                    onSelect = { clickPinned(index, pressModifiers.ctrl, pressModifiers.shift) },
                                    onAlone = { leaveAlone(index) },
                                    onOpen = { openers.open(state, openElement) },
                                    onDoubleClick = {
                                        toggleElement(elementKey)
                                        backToPinned(index)
                                    },
                                    onAdd = {},
                                    onAddReplacing = {},
                                    hasMenu = false,
                                )
                            }
                        }
                    }
                }
                // A list of integers has no end: its thumb is sized by the highest one that means something.
                // User 2026-11-26 (*"The vertical scrollbar on the right of a list must not be hidden when the list is too
                // wide for its window"*): a list cut by a narrow section ([listCut]) has its bar at the SHOWN right edge,
                // not at the edge of the width it was laid out at.
                // As tall as the list is, never a reason for it to be taller ([fitsList]).
                if (count > 0 && !infoBubble) Box(Modifier.matchParentSize()) {
                    ListScrollbar(
                        listState,
                        Modifier.align(Alignment.CenterEnd).offset { androidx.compose.ui.unit.IntOffset(-(listCut.max - listCut.offset), 0) },
                        openEnd = options?.integers?.let { it.highest + 1 },
                    )
                }
                // User rule 2026-11-22, "Row layout": the rows' sideways scroll, under the list.
                if (count > 0 && config.rowLayout.isNotEmpty() && treeList == null) {
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(end = SCROLLBAR_ROOM)) {
                        org.example.project.scheduler.ui.HorizontalScrollThumb(sharedRowScroll)
                    }
                }
            }
            }
        } }

        if (searchShown && rightShown) SectionSeparator(
            vertical = true, onDrag = dragLeftShare, onDragEnd = tellSplits, modifier = Modifier.layoutId(SectionPlace.VerticalLine).betweenSections(section),
        )

        if (rightShown) {
            // --- The actions on every added element (top right) ------------------------------------
            // User rule 2026-11-12: the "Children" action draws a task's children as an expanded row does — tree cells, with
            // their own keyboard; the cells selected are the actions section's ([SectionSelection]).
            val taskChildren: @Composable (TaskId, CellListId) -> Unit = { taskId, listId ->
                // The walk of the action row this tree is drawn under (anomaly 2026-11-19: up on its first child is that
                // row, its parent; down on its last, the next tree or the row under it).
                val walk = LocalRowContentWalk.current
                if (walk != null) {
                    androidx.compose.runtime.DisposableEffect(walk, taskId) {
                        walk.trees += taskId
                        onDispose { walk.trees -= taskId }
                    }
                }
                SearchSubtree(
                    onWalkPastEdge = walk?.let { w -> { step -> w.outOf(taskId, step) } },
                    // ← on a first-level child: the action row every tree of its content hangs under (user rule 2026-11-24).
                    onWalkToHolder = walk?.let { w -> { w.out(-1) } },
                    enter = walk?.enter?.takeIf { it.first == taskId }?.second,
                    state = state,
                    listId = listId,
                    readOnly = remember(taskId, state.cells, state.lists, state.tasks) { !SchedulerDomain.hasLiveSubtree(state, taskId) },
                    priorities = priorities,
                    focused = actionsSubtreeFocus == taskId,
                    onFocus = { focused ->
                        if (focused) actionsSubtreeFocus = taskId
                        else if (actionsSubtreeFocus == taskId) actionsSubtreeFocus = null
                    },
                    onIntent = onIntent,
                    onSetWeightWindow = onSetWeightWindow,
                    onSetRelativeWindow = onSetRelativeWindow,
                    onOpenTaskEdit = openers.onOpenTaskEdit,
                    onDeepCopyCell = onDeepCopyCell,
                    onGoToTaskTree = { id -> onGoToTaskTree(id, null) },
                    onAddTasks = addTasks,
                )
            }
            if (!actionsRemoved) androidx.compose.runtime.CompositionLocalProvider(
                LocalTaskChildren provides taskChildren,
                LocalNotAdded provides notAdded,
                LocalSectionSelection provides section.actions,
                // User rule 2026-11-12: the calendar element's lock on the notifications among these rows.
                LocalSearchResults provides results,
                LocalFitsItsList provides fitsList,
            ) {
            AddedActionsSection(
                state = state,
                added = shownAddedRows,
                config = config,
                onConfigChange = onConfigChange,
                // User rule 2026-11-06: the section's bar has the arrow to every search configuration, as the search's has.
                configurationArrow = {
                    // User rule 2026-11-13: the section is a Search window with an id of its own — this window's and
                    // "/actions" — so its ▾ window is its own, not this window's bar's.
                    val sectionId = embeddedSearchId(ACTIONS_SECTION_PART)
                    RegisterEmbeddedSearch(sectionId, "actions", config, open = true, saved = true, set = onConfigChange)
                    androidx.compose.runtime.CompositionLocalProvider(LocalArrowOwner provides sectionId) {
                        ConfigurationTreeArrow(
                            state, config, openedConfig, onConfigChange, nowMillis, windows, claudeLogs, onPickOnCalendar,
                        )
                    }
                },
                handlers = actionHandlers,
                onIntent = onIntent,
                nowMillis = nowMillis,
                onOpenEach = { elements -> elements.forEach { openers.open(state, it) } },
                // The elements of the group the button is in: all of them, or the ones of a kind.
                onClear = { elements ->
                    val gone = elements.mapTo(HashSet(), SearchDomain::keyOf)
                    onConfigChange(config.copy(added = config.added.filterNot { it in gone }))
                },
                collapsed = actionsCollapsed,
                onToggleCollapsed = { actionsCollapsed = !actionsCollapsed },
                headShown = !sectionHeadsRemoved,
                reveal = actionReveal,
                section = section.actions,
                modifier = Modifier
                    .layoutId(SectionPlace.TopRight)
                    .clipToBounds()
                    .sectionArea(section.actions)
                    .scrollsFromAround(section.actions.listAround),
                // Inside the section, so a scroll over that gap scrolls it too (user rule 2026-11-12).
                contentPadding = if (marginsRemoved) androidx.compose.foundation.layout.PaddingValues() else androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            )
            }
            // One of the two taken off: no line between them.
            if (actionsRemoved || addedRemoved) Unit
            else if (!(actionsCollapsed && addedCollapsed) || sectionHeadsRemoved) SectionSeparator(
                vertical = false, onDrag = dragTopRightShare, onDragStart = takeTopRightLine, onDragEnd = tellSplits, movable = lineMoves,
                modifier = Modifier.layoutId(SectionPlace.HorizontalLine).betweenSections(section),
            )
            else HorizontalDivider(Modifier.layoutId(SectionPlace.HorizontalLine).betweenSections(section))
            // --- The added elements (bottom right) ---------------------------------------------------
            if (!addedRemoved) androidx.compose.runtime.CompositionLocalProvider(LocalSectionSelection provides section.added) { Column(
                modifier = Modifier
                    .layoutId(SectionPlace.BottomRight)
                    .clipToBounds()
                    .sectionArea(section.added)
                    .scrollsFromAround(section.added.listAround)
                    .padding(horizontal = if (marginsRemoved) 0.dp else 14.dp, vertical = if (marginsRemoved) 0.dp else 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!sectionHeadsRemoved) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { this[GeneralMdMarks.Head] = Unit }) {
                    SectionArrow(addedCollapsed) { addedCollapsed = !addedCollapsed }
                    Text(
                        text = "Added elements" + if (shownAddedRows.isEmpty()) "" else "  ·  ${shownAddedRows.size}",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.togglesSection { addedCollapsed = !addedCollapsed },
                    )
                }
                if (!addedCollapsed && shownAddedRows.isEmpty()) {
                    LoneRow("no added rows") { asRow -> Text(
                        text = "Right-click selected rows of the results and choose add (Ctrl+A selects them all).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        // A row of the section, as every text of a window is (docs/general/window_row.md § *UI components*).
                        modifier = asRow,
                    ) }
                } else if (!addedCollapsed) {
                    // User rule 2026-11-13: *"Make the 'added elements' list also a Search window."* The very
                    // [SearchWindow], its search section alone: its rows the added elements ([AddedSearchRows]), drawn as
                    // result rows are, its own bar, its own ▾ and configuration (kept with this window, under its id).
                    val addedId = embeddedSearchId("added")
                    var addedConfig by rememberInsideConfig(addedId, ADDED_LIST_SEARCH)
                    RegisterEmbeddedSearch(addedId, "added elements", addedConfig, open = true, saved = addedConfig != ADDED_LIST_SEARCH, set = { addedConfig = it })
                    // The rows open and the scroll are this window's ([SearchSplits]): given at first, told back since.
                    var addedSplits by remember {
                        mutableStateOf(
                            EMBEDDED_SEARCH_SPLITS.copy(
                                expandedResults = expandedAdded.mapTo(HashSet()) { it.value },
                                expandedElements = addedListElements(expandedElements),
                                scrolls = listOf(addedScroll.first, addedScroll.second),
                            ),
                        )
                    }
                    androidx.compose.runtime.CompositionLocalProvider(
                        LocalArrowOwner provides addedId, LocalNotAdded provides notAdded, LocalFitsItsList provides fitsList,
                    ) {
                        SearchWindow(
                            state = state,
                            openers = openers,
                            onStartTaskNow = onStartTaskNow,
                            onGoToTaskTree = onGoToTaskTree,
                            onDeepCopyCell = onDeepCopyCell,
                            actionHandlers = actionHandlers,
                            calendarLayerKindsAt = calendarLayerKindsAt,
                            onIntent = onIntent,
                            onSetWeightWindow = onSetWeightWindow,
                            onSetRelativeWindow = onSetRelativeWindow,
                            windows = windows,
                            schedulerRuns = schedulerRuns,
                            nowMillis = nowMillis,
                            claudeLogs = claudeLogs,
                            onDismiss = {},
                            config = addedConfig,
                            onConfigChange = { addedConfig = it },
                            openedConfig = ADDED_LIST_SEARCH,
                            splits = addedSplits,
                            onSplitsChange = { next ->
                                addedSplits = next
                                expandedAdded = next.expandedResults.mapTo(HashSet()) { TaskId(it) }
                                expandedElements = withAddedListElements(expandedElements, next.expandedElements)
                                addedScroll = (next.scrolls.getOrNull(0) ?: 0) to (next.scrolls.getOrNull(1) ?: 0)
                            },
                            embedded = true,
                            // Its drop button takes the element off the list, never off the account.
                            onDrop = { row -> onConfigChange(latestConfig.copy(added = latestConfig.added - resultKey(row))) },
                            addedList = AddedSearchRows(
                                rows = shownAddedRows,
                                hostWindowId = ownWindowId,
                                onAdd = { keys, replacing -> addKeys(keys, replacing) },
                                onRemove = { keys -> onConfigChange(latestConfig.copy(added = SearchDomain.removing(latestConfig.added, keys))) },
                                onKeepOnly = { keys -> onConfigChange(latestConfig.copy(added = SearchDomain.keepingOnly(latestConfig.added, keys))) },
                                // User rule 2026-11-02: only the groups of actions that can apply to this element open.
                                onShowOnlyActions = { row ->
                                    SearchDomain.withOnlyGroupsOf(latestConfig, shownAddedRows, row)?.let { (next, groupId) ->
                                        onConfigChange(next)
                                        actionsCollapsed = false
                                        actionReveal = groupId to ((actionReveal?.second ?: 0) + 1)
                                    }
                                },
                            ),
                            section = section.added,
                            modifier = Modifier.fillMaxWidth().weight(1f, fill = !fitsList),
                        )
                    }
                }
            } }
        }
        // Where the two lines cross ([SectionsLayout] puts it there): drawn over both strips, it drags the three sections at once.
        if (!searchCollapsed && !actionsCollapsed && !addedCollapsed && !searchRemoved && !actionsRemoved && !addedRemoved && lineMoves) {
            SectionJoint(
                onDrag = { delta ->
                    dragLeftShare(delta.x)
                    dragTopRightShare(delta.y)
                },
                onDragStart = takeTopRightLine,
                onDragEnd = tellSplits,
                modifier = Modifier.layoutId(SectionPlace.Joint).betweenSections(section),
            )
        }
      }
      }
      }
    }
    // User 2026-11-29 (*"Why only tasks?"*): the "Row layout" is every row's; the parts that are a text are said here, once
    // for the task rows and the others, read only for the parts the layout holds.
    val rowLayoutParts = config.rowLayout.takeIf { it.isNotEmpty() }
    val addedLists = if (rowLayoutParts?.contains(SearchDomain.RowPart.AddedIn) == true) addedListsNow() else emptyList()
    val addedHolders = SearchDomain.addedHolders(addedLists)
    val categoryParents =
        if (rowLayoutParts?.contains(SearchDomain.RowPart.CategoryGiven) != true) emptyMap()
        else remember(state.tasks, state.elementLinks, state.cells, state.lists, state.mdElements) { ElementTree.parentIndex(state) }
    val quotaProgress: (@Composable (String) -> Unit)? =
        if (rowLayoutParts?.contains(SearchDomain.RowPart.Progression) != true) null
        else { id ->
            state.quotas.firstOrNull { it.id == id }?.let {
                QuotaPercentText(state, it, nowMillis, MaterialTheme.typography.bodyMedium)
            }
        }
    val rowPartText: ((String, SearchDomain.RowPart) -> String?)? =
        if (rowLayoutParts == null) null
        else { key, part ->
            when (part) {
                SearchDomain.RowPart.Id -> key.substringAfter('/')
                // A task's: every other row says its own where it is drawn.
                SearchDomain.RowPart.Categories ->
                    state.tasks[TaskId(key.substringAfter('/'))]?.categoryIds.orEmpty().mapNotNull { state.categoryById(it)?.title }.joinToString(", ").ifEmpty { null }
                SearchDomain.RowPart.CategoryGiven ->
                    SearchDomain.categoryGivenLabel(state, SearchDomain.categoryGivenOrder(state, key, categoryParents[key].orEmpty()))
                SearchDomain.RowPart.AddedIn ->
                    addedHolders[key]?.takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "added in ") { SearchDomain.addedInLabel(it.id, addedLists, windows) }
                else -> null
            }
        }
    // User rule 2026-11-04: with the bar's match case or whole word on, only what matches with them is highlighted.
    androidx.compose.runtime.CompositionLocalProvider(
        LocalSearchMatch provides filters.queryOptions,
        LocalRowLayout provides rowLayoutParts,
        LocalRowPartText provides rowPartText,
        LocalQuotaProgress provides quotaProgress,
    ) {
    // User rule 2026-11-25: what this window draws outlines the added elements' rows — its sub-trees' cells included. A
    // section that is a Search window of its own (the actions, the added elements) provides its own, empty.
    val windowContent: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
        androidx.compose.runtime.CompositionLocalProvider(
            LocalAddedOutlined provides addedOutlined,
            LocalSectionSelection provides section,
            LocalSectionWindows provides windowMenu.sections,
            // A list drawn in one of its rows is not the pop-up's own.
            LocalFitsItsList provides false,
        ) { windowBody() }
    }
    // Anomaly 2026-11-25 (*"the header doesn't have the buttons to maximize or save the window … and when I drag it it
    // disappear. This means that the app is not unified enough"*): **every Search window drawn in no frame wears a window's
    // head** — dragged, or asked by one of its buttons, it becomes a Search window of the app where it stood — whatever
    // draws it: a field's pop-up and the ▾ tree give theirs; a menu, a drop-down, a cell's picker, a Search window inside
    // another's actions get this one. A section of a window (its actions, its added elements) is that window, never one.
    val detacher = LocalPopupDetacher.current
    val popupControl = LocalPopupWindowControl.current
    val shownBounds = remember { arrayOfNulls<androidx.compose.ui.geometry.Rect>(1) }
    var detachDrag by remember { mutableStateOf<DetachedDrag?>(null) }
    val latestClose by rememberUpdatedState(picker?.onCancel ?: onDismiss)
    val latestOptions by rememberUpdatedState(options)
    // Anomaly 2026-11-26: an actions section's head drags a COPY of it ([ActionSearchRows.copyOf]); the section stays.
    val sectionCopy by rememberUpdatedState(actionRows?.copyOf)
    val copies = actionRows?.copyOf != null
    val ownPopupHead: PopupWindowHead? =
        if (frame != null || (isSearchSection(actionRows, addedList) && !copies)) null
        // docs/general/window_row.md (*"Every window is resizable and movable"*): where no window of the app can take its place, its head
        // moves it (the task picker over the other applications, a menu opened from it).
        else if (detacher == null) popupControl?.takeIf { !copies }?.let { control ->
            remember(control) {
                PopupWindowHead(
                    windowId = "Search",
                    onDragStart = { _, travelled -> control.startMove(travelled) },
                    onDrag = { control.drag() },
                    onDragEnd = { control.drag(ends = true) },
                    detach = { _, _ -> },
                    becomesWindow = false,
                )
            }
        }
        else remember(detacher, popupControl, copies) {
            // What it becomes: a Search window of the app on this one's configuration, listing what it was given.
            fun becomes(at: androidx.compose.ui.geometry.Rect, how: DetachedAs, name: String?): DetachedDrag {
                // An actions section: the window it is the section of, that section alone shown, with a head.
                sectionCopy?.let { copyOf ->
                    val parts = SearchSplits(
                        headerRemoved = false, barRemoved = !barShown, searchRemoved = true, actionsRemoved = false, addedRemoved = true,
                        sectionHeadsRemoved = sectionHeadsRemoved, marginsRemoved = marginsRemoved,
                    )
                    return detacher.detachSearch(copyOf(), at, how, name, parts)
                }
                val given = latestOptions
                val kept = latestConfig
                // Anomaly 2026-11-25 (*"the action section and the added elements section are open in B, but I didn't
                // select to show them"*): the window shows what the pop-up showed — and its head, which a window has.
                // User 2026-12-20 (*"the only difference is that it is now associated with a tab"*): ALL of what it showed,
                // its sections' heads and its margins included, read as they stand ([SearchSplits.detached]).
                val parts = SearchSplits.detached(
                    shownParts[0]?.invoke() ?: SearchSplits(
                        barRemoved = !barShown, searchRemoved = searchRemoved, actionsRemoved = actionsRemoved, addedRemoved = addedRemoved,
                        sectionHeadsRemoved = sectionHeadsRemoved, marginsRemoved = marginsRemoved,
                    ),
                )
                // Anomaly 2026-11-25 (*"Left clicking on other rows open the right-click menu"*): its entries as the caller
                // gave them, never through the menu that held them ([SearchOptions.asGiven]) — that one kept itself open.
                return if (given != null) detacher.detachGiven(kept, given.asGiven ?: mutableStateOf(given), at, how, name, parts)
                else detacher.detachSearch(kept, at, how, name, parts)
            }
            // Where it stands in the app: a pop-up in an OS window of its own is that window; a section copied is where it is
            // drawn in the window it stands in, never that window's own place ([PopupWindowControl] moves the pop-up it is in).
            fun shownAt(): androidx.compose.ui.geometry.Rect? =
                if (!copies) popupControl?.boundsInApp() ?: shownBounds[0]
                else shownBounds[0]?.let { shown -> popupControl?.boundsInApp()?.let { shown.translate(it.topLeft) } ?: shown }
            PopupWindowHead(
                windowId = "Search",
                onDragStart = { name, travelled ->
                    val made = shownAt()?.let { becomes(it, DetachedAs.Moved, name) }?.also { it.moveBy(travelled) }
                    detachDrag = made
                    if (!copies) popupControl?.startDrag()
                },
                // Its own window is carried by the screen's pointer ([PopupWindowControl.pointerMoved]); one drawn in the
                // app's window by the drag's own move — a copy too, the pop-up it stands in staying where it is.
                onDrag = { delta -> detachDrag?.moveBy?.invoke((if (copies) null else popupControl?.pointerMoved()) ?: delta) },
                onDragEnd = {
                    detachDrag?.done?.invoke()
                    detachDrag = null
                    // A copy was dragged: what it is a copy of stays.
                    if (!copies) latestClose()
                },
                detach = { how, name ->
                    val at = shownAt()
                    if (!copies) latestClose()
                    if (at != null) becomes(at, how, name)
                },
                // As its head's drag: its window at once, the pop-up unseen until the drag ends, then gone.
                resizeDetach = if (copies) null else { _ ->
                    shownAt()?.let { becomes(it, DetachedAs.Moved, null) }?.let { made ->
                        detachDrag = made
                        popupControl?.startDrag()
                        DetachedDrag(
                            moveBy = made.moveBy,
                            done = {
                                made.done()
                                detachDrag = null
                                latestClose()
                            },
                            resizeBy = made.resizeBy,
                        )
                    }
                },
            )
        }
    val popupWindow = givenPopupWindow ?: ownPopupHead
    val popupHead = remember(popupWindow, windowMenu) { PopupHeadState(popupWindow, windowMenu) }
    headEntries[0] = { popupHead.entries(SearchDomain.windowTitle(config), headShown = !headerRemoved, onClose = latestClose) }
    // docs/general/window_row.md (*"Every window is resizable"*): a pop-up's edges, where what hosts it can resize it.
    val popupResizer = LocalPopupResizer.current
    val resizeEdges: (@Composable androidx.compose.foundation.layout.BoxScope.() -> Unit)? =
        if (frame != null || popupResizer == null || isSearchSection(actionRows, addedList)) null
        else {
            {
                PopupResizeEdges(
                    popupResizer,
                    popupControl?.let { c -> { c.pointerMoved() } },
                    onStuckEdge = { edge -> popupWindow?.resizeDetach?.invoke(edge) },
                    onMenu = { windowMenu.open = true },
                )
            }
        }
    // Where it stands, for the window it becomes; hidden while its head's drag carries that window.
    val windowTitle = SearchDomain.windowTitle(config)
    // docs/general/window_row.md: a Search window, said for a check of the drawn scene ([GeneralMdMarks]).
    val marked = Modifier.semantics { this[GeneralMdMarks.SearchWindow] = windowTitle }
    val placed = Modifier.recordsPresses().then(marked)
        .onGloballyPositioned { shownBounds[0] = it.boundsInWindow() }
        .then(if (detachDrag != null && popupControl == null && !copies) Modifier.alpha(0f) else Modifier)
    if (frame == null && popupChrome != null) {
        // A pop-up: the window's surface, its head at the top edge (anomaly 2026-11-15, 5). What is inside is not it.
        androidx.compose.runtime.CompositionLocalProvider(LocalSearchPopupWindow provides null, LocalPopupChrome provides null, LocalPopupResizer provides null) {
            WindowSurface(
                modifier = modifier.then(placed),
                head = if (headerRemoved) null else { { PopupWindowHeadBar(SearchDomain.windowTitle(config), popupHead, onClose = picker?.onCancel ?: onDismiss) } },
                fitted = true,
                over = resizeEdges,
            ) {
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false)
                        // Anomaly 2026-11-26: the click that opened it is not one of its own ([deafToTheOpeningClick]).
                        .deafToTheOpeningClick()
                        // Anomaly 2026-11-25 (*"some parts of the background of B doesn't open a window at right-click"*):
                        // the pop-up's padding is its background too.
                        .then(
                            contextMenuModifier(enabled = !isSearchSection(actionRows, addedList), key = "search-surface") { windowMenu.open = true },
                        )
                        .padding(if (marginsRemoved) 0.dp else POPUP_CONTENT_PADDING),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    popupChrome.top?.invoke()
                    windowContent()
                }
            }
        }
    } else if (frame == null) {
        Column(modifier.then(placed)) {
            // User rule 2026-11-11: shown by its background menu, the head of a Search window drawn in no frame.
            if (!headerRemoved && frameMenu == null) PopupWindowHeadBar(SearchDomain.windowTitle(config), popupHead, onClose = picker?.onCancel ?: onDismiss)
            // The Search windows inside it (its sections, a field's) are not this pop-up.
            androidx.compose.runtime.CompositionLocalProvider(LocalSearchPopupWindow provides null) { windowContent() }
        }
    } else {
        AppWindowFrameContent(
            title = SearchDomain.windowTitle(config),
            // The notifications window is a default window of its own: its colours are not the Search windows'.
            colorKind = org.example.project.scheduler.domain.WindowColorSpace.UNFOCUSED_NOTIF.takeIf { SearchDomain.isNotificationsWindow(config) },
            state = frame,
            onClose = onDismiss,
            sizeContext = config.context ?: org.example.project.scheduler.domain.ContextDomain.SEARCH_WINDOW,
            modifier = modifier.recordsPresses().then(marked),
            onRaise = onRaise,
            onGeometryChange = onGeometryChange,
            claimsKeyboard = true,
            showHead = !headerRemoved,
            menu = windowMenu,
            content = windowContent,
        )
    }
    }
}

/**
 * User rule 2026-11-12: **what a drop-down gives the Search window that is its list** ([OptionSearchMenu]): its [options]
 * (id and name, in order), which are ticked ([checked]; null: a one-choice list, no check boxes), what a click on one does
 * ([onClick]), "Select all" over those listed ([onSelectAll]), a right-click ([onSolo]: that one alone, the list closed),
 * a mark drawn before a name ([leading]) and, for a list with no end, [onNearEnd].
 */
class SearchOptions(
    val options: List<Pair<String, String>>,
    val checked: Set<String>?,
    val onClick: (String) -> Unit,
    val onSelectAll: (List<String>) -> Unit = {},
    val onSolo: (String) -> Unit = onClick,
    val leading: (@Composable (String) -> Unit)? = null,
    val onNearEnd: (() -> Unit)? = null,
    /** Each option's drop button ([SearchDomain.Config.dropButtons]): what it does; null, none. */
    val onDrop: ((String) -> Unit)? = null,
    /** Whether [onDrop] can drop the option: a command among them ("+ New tab") has no button. */
    val canDrop: (String) -> Boolean = { true },
    /** The options that can do nothing now: greyed, and a click on one does nothing (user rule 2026-10-08). */
    val disabled: Set<String> = emptySet(),
    /** A name the bar holds that no option has: the row that makes it, and what it does ([SearchDomain.CREATE_OPTION]). */
    val onCreate: ((String) -> Unit)? = null,
    /** User rule 2026-11-13: the list is one of integers ([IntegerRows]) and [options] is not read; [onNearEnd] gives more. */
    val integers: IntegerRows? = null,
    /** User rule 2026-11-21: the pop-up an option shows while hovered ([MenuAction.hoverPopup]); null for none. */
    val hoverPopup: ((String) -> (@Composable () -> Unit)?)? = null,
    /** The menu's name, a copied path's first segment ([OptionSearchMenu]'s own). */
    val listName: String? = null,
    /** User rule 2026-11-25: the ids of the separator rows ([MenuAction.separator]), drawn while the list shows them. */
    val separators: Set<String> = emptySet(),
    /** User rule 2026-11-25: what each option is ([MenuAction.id]), by its row id; absent: its name. */
    val elementIds: Map<String, String> = emptyMap(),
    /**
     * These options as their caller gives them NOW, where a menu wraps them ([OptionSearchMenu]: kept open after a pick) —
     * what a window made of the menu lists (anomaly 2026-11-25): live, its labels and greyed entries following the caller
     * as the menu's do ("Hide the search" turning to "Show the search"). Null: these are.
     */
    val asGiven: androidx.compose.runtime.State<SearchOptions>? = null,
    /** User 2026-11-26: a control drawn after an option's name, on its row (the menu's "collapse" level field). */
    val trailing: ((String) -> (@Composable () -> Unit)?)? = null,
    /** User 2026-12-12: what is wrong with an option's row, red then ([RowProblem]); null, nothing. */
    val problem: ((String) -> RowProblem?)? = null,
    /** The system tray (docs/general/window_row.md): *"a row in a window with no margin or header"*, which *"has no header, no sections, and its background right-click menu doesn't have the options to show them"*. */
    val rowsAlone: Boolean = false,
    /** A supplied entry's Search row kind; absent entries remain ordinary options. */
    val rowKinds: Map<String, SearchDomain.Kind> = emptyMap(),
    /**
     * docs/general/window_row.md (*"Everything must be in rows"*, 2026-12-10): what an option's row holds under its name, inside the
     * row ([ItemResultRow]'s `under`) — a window's part, its fields and buttons ([WindowRows]). Null: nothing under it.
     */
    val under: ((String) -> (@Composable () -> Unit)?)? = null,
    /**
     * `calendar requirements.md` § *drag in the calendar*: these are the rows of P, what a press on the calendar could drag —
     * their check boxes and arrows ([checked], [hoverPopup]) are drawn while the list's configuration has the display mode
     * "user drag on calendar option" on ([SearchDomain.Config.userDragOnCalendarOption]).
     */
    val dragOnCalendar: Boolean = false,
)

internal fun SearchOptions.givenRows(): List<SearchDomain.ItemResult> =
    options.map { (id, name) ->
        val kind = rowKinds[id] ?: SearchDomain.Kind.Option
        SearchDomain.ItemResult(kind, if (kind == SearchDomain.Kind.Option) name else id, name, "")
    }

/**
 * User rule 2026-11-13: **a list of integers** a [SearchOptions] gives ([SearchDomain.integerResults]): its first row
 * names the [highest] value that means something ([highestLabel]), then 1, 2, 3… — [count] of them now, the list having
 * no end. The scrollbar's thumb is sized as if the list stopped at [highest], and shrinks as the user scrolls past it.
 */
data class IntegerRows(val highestLabel: String, val highest: Int, val count: Int)

/**
 * User rule 2026-11-12: **an entry of a right-click menu** — the menu being a Search window ([ActionMenu]): its [label], what
 * a click on it does ([onClick]), whether it can ([enabled]: greyed, never hidden), and a mark drawn before it ([mark]: a
 * loading wheel). [keepsOpen] says nothing since 2026-11-15: every menu stays open after its entry ([OptionSearchMenu]).
 */
class MenuAction(
    val label: String,
    val enabled: Boolean = true,
    val keepsOpen: Boolean = false,
    val mark: (@Composable () -> Unit)? = null,
    /**
     * User rule 2026-11-21: a pop-up the entry shows while it is hovered, pinned by a click on it ([HoverPopupRow]) — the
     * calendar's "add…" and "edit…" showing the Search window of what to add or edit. Null: none.
     */
    val hoverPopup: (@Composable () -> Unit)? = null,
    /** User rule 2026-11-25: a horizontal line between groups of entries, no entry ([SearchDomain.Config.separators]). */
    val separator: Boolean = false,
    /**
     * User rule 2026-11-25: **what the entry is**, whatever its label says now ("remove 3" is "remove"): what a menu's
     * "Entries, in order" names it by ([SearchDomain.Config.entries]), and its key as an element.
     */
    val id: String = label,
    /** User 2026-11-26: a control on the entry's row, after its label (the "collapse" level field). */
    val trailing: (@Composable () -> Unit)? = null,
    /** User 2026-12-12: what is wrong with what the entry would do: its row is red ([RowProblem]). */
    val problem: RowProblem? = null,
    val onClick: () -> Unit,
) {
    companion object {
        /** A line between two groups of a menu's entries. */
        fun separator(): MenuAction = MenuAction(SEPARATOR_LABEL, enabled = false, separator = true, id = SEPARATOR_ID) {}
    }
}


/** A separator's entry id ([SearchDomain.Config.entries]). */
const val SEPARATOR_ID: String = "separator"

/** What a separator row is called, for the bar's finder. */
internal const val SEPARATOR_LABEL: String = "———"

/**
 * User rule 2026-11-25: **the row menu's entries every element row has** — "copy id", "copy path", "collapse sub-trees" and
 * "retract with every sub-child" — for a row that is no tree cell; [menu] makes them the one menu
 * ([org.example.project.scheduler.ui.taskCellMenuActions]). A null entry is greyed.
 */
/** A check-box option's row menu entry: that option checked alone (what its right-click did until 2026-11-25). */
internal const val CHECK_ONLY_LABEL: String = "check only this"

internal class RowMenuCommon(
    val onCopyId: (() -> Unit)?,
    val onCopyPath: (() -> Unit)?,
    /** The menu's "collapse" ([TaskCellMenuActions.onCollapse]): given how many levels stay as they are. */
    val onCollapse: ((Int) -> Unit)?,
    /** Entries only this row has, after "add" (user rule 2026-11-25: an action row's "pin this row"). */
    val extra: List<MenuAction> = emptyList(),
    /** User 2026-11-26: "deep copy" — every element's, not a task's alone. */
    val onDeepCopy: (() -> Unit)? = null,
    /** User 2026-11-27: "deep copy" showing its rows while hovered ([TaskCellMenuActions.deepCopyPopup]) — an action row's. */
    val deepCopyPopup: (@Composable () -> Unit)? = null,
    /** User 2026-11-27: the row itself, for its deep copy where it has none of its own ([TaskCellMenuActions.self]). */
    val self: (() -> SubRowSpec)? = null,
) {
    fun menu(onAdd: (() -> Unit)?, onAddReplacing: (() -> Unit)?, extra: List<MenuAction>): TaskCellMenuActions =
        TaskCellMenuActions(
            onStartNow = null,
            onEdit = null,
            onCopyId = onCopyId,
            onCopyPath = onCopyPath,
            onDeepCopy = onDeepCopy,
            onCollapse = onCollapse,
            onAdd = onAdd,
            onAddReplacing = onAddReplacing,
            extra = extra + this.extra,
            deepCopyPopup = deepCopyPopup,
            self = self,
        )

    companion object {
        val NONE = RowMenuCommon(null, null, null)
    }
}

/**
 * User rule 2026-11-12: *"All the drop-down menus of the app must be Search windows as well"* — right-click menus too, the
 * user's choice being that their bar takes typing. **A menu of [actions] as a Search window** ([OptionSearchMenu]): its
 * entries are its rows, a click runs one and closes the menu (but a [MenuAction.keepsOpen] one), the bar finds among them.
 */
@Composable
internal fun ActionMenu(name: String,
    open: Boolean,
    onDismiss: () -> Unit,
    actions: List<MenuAction>,
    modifier: Modifier = Modifier,
    atPointer: Boolean = false,
    offset: androidx.compose.ui.unit.DpOffset = androidx.compose.ui.unit.DpOffset(0.dp, 0.dp),
) {
    val latest by rememberUpdatedState(actions)
    OptionSearchMenu(name,
        open = open,
        onDismiss = onDismiss,
        modifier = modifier,
        atPointer = atPointer,
        offset = offset,
        rightClick = true,
        options = SearchOptions(
            options = actions.mapIndexed { i, action -> i.toString() to action.label },
            checked = null,
            onClick = { id ->
                val action = id.toIntOrNull()?.let(latest::getOrNull)
                // User rule 2026-11-15: every menu stays open after its entry is chosen ([OptionSearchMenu] holds it).
                if (action != null && action.enabled) action.onClick()
            },
            leading = if (actions.any { it.mark != null }) { id -> id.toIntOrNull()?.let(actions::getOrNull)?.mark?.invoke() } else null,
            disabled = actions.indices.filter { !actions[it].enabled }.mapTo(HashSet()) { it.toString() },
            hoverPopup = if (actions.any { it.hoverPopup != null }) { id -> id.toIntOrNull()?.let(latest::getOrNull)?.hoverPopup } else null,
            separators = actions.indices.filter { actions[it].separator }.mapTo(HashSet()) { it.toString() },
            elementIds = actions.withIndex().associate { (i, action) -> i.toString() to action.id },
            trailing = if (actions.any { it.trailing != null }) { id -> id.toIntOrNull()?.let(latest::getOrNull)?.trailing } else null,
            problem = { id -> id.toIntOrNull()?.let(latest::getOrNull)?.problem },
        ),
    )
}

/**
 * [options] as the rows of a one-choice drop-down ([OptionSearchMenu]): each by its place, named by [label]; a click picks it
 * ([onPick]) — the caller closes the list.
 */
internal fun <T> choiceOptions(options: List<T>, label: (T) -> String, onPick: (T) -> Unit): SearchOptions =
    SearchOptions(
        options = options.mapIndexed { i, option -> i.toString() to label(option) },
        checked = null,
        // By its place: an option may be null itself ("any", "every hidden row"), and is chosen as another.
        onClick = { id -> id.toIntOrNull()?.takeIf { it in options.indices }?.let { onPick(options[it]) } },
    )

/**
 * User rule 2026-11-12: **what the actions section gives the Search window that is it** ([AddedActionList]): its [rows]
 * ([SearchDomain.actionListRows]), what an arrow does ([onToggle], by the row's id), the controls an open action shows
 * under its row ([content]), what each row is drawn inside ([wrap]: the lateral menu's "add" while it is customized), the
 * group to scroll to ([reveal], with the count of the asks) and what is said where no row is listed.
 */
class ActionSearchRows(
    /**
     * User 2026-12-05: what "Actions of the elements added in window: this window" reads here ([SearchDomain.Filters.actionsOf])
     * — the window the section stands in. Its rows are what the section's search lists; the rest of this class draws them.
     */
    val source: SearchDomain.ActionsSource,
    val onToggle: (String) -> Unit,
    val content: @Composable (SearchDomain.ActionListRow) -> Unit,
    val wrap: @Composable (SearchDomain.ActionListRow, @Composable () -> Unit) -> Unit = { _, row -> row() },
    val reveal: Pair<String, Int>? = null,
    val noneListed: String = "No action matches.",
    /** User rule 2026-11-25: the row pinned in the section ([SearchDomain.Config.pinnedActionRow]), by its id. */
    val pinned: String? = null,
    /** Pins the row of that id (the one before unpinned), or unpins with null; null where rows cannot be pinned. */
    val onPin: ((String?) -> Unit)? = null,
    /**
     * Anomaly 2026-11-26 (*"Selecting 'show header' for a search window B embedded in a search window A as its action
     * section then dragging it away, must actually drag an exact copy of B, and the real B stays embedded in A"*): the
     * configuration of the window this is the actions section of, as it stands — what its head's drag makes a window of,
     * showing that section alone. Null: its head does not drag.
     */
    val copyOf: (() -> SearchDomain.Config)? = null,
    /**
     * Anomaly 2026-11-26 (*"'copy path', 'deep copy' and 'collapse sub-tree' are grayed, why?"*): closes the rows of these
     * ids at once — the row menu's "collapse sub-trees". Null: [onToggle] each.
     */
    val onClose: ((List<String>) -> Unit)? = null,
    /** Anomaly 2026-11-27: the entries only that row's menu has — a "Contexts and states" row's "create a context-state". */
    val menuOf: (SearchDomain.ActionListRow) -> List<MenuAction> = { emptyList() },
    /** Anomaly 2026-11-27: that row's "deep copy" — of a row with rows under it; null: greyed. */
    val deepCopyOf: (SearchDomain.ActionListRow) -> (@Composable () -> Unit)? = { null },
    /** User 2026-12-01: what that row draws before its name ([SubRowSpec.leading]); null: nothing. */
    val leadingOf: (SearchDomain.ActionListRow) -> (@Composable () -> Unit)? = { null },
    /**
     * User rule 2026-12-09: what that row draws after its name, its own width — an action row's "every value" button
     * ([SearchDomain.hasValuePairs]); null: nothing. A row that is its field draws its field there instead.
     */
    val trailingOf: (SearchDomain.ActionListRow) -> (@Composable () -> Unit)? = { null },
) {
    /** Every row the source has, whatever the section's own search keeps of them: what draws each one. */
    val rows: List<SearchDomain.ActionListRow> get() = source.rows
    val byKey: Map<String, SearchDomain.ActionListRow> = rows.associateBy { it.key }
    private val indexById: Map<String, Int> = rows.withIndex().associate { (i, row) -> row.id to i }

    /** The row menu's "copy path" of [row]: the titles of the rows it hangs from, then its own. */
    fun pathOf(row: SearchDomain.ActionListRow): List<String> = SearchDomain.actionRowPath(rows, indexById[row.id] ?: -1)

    /** The open rows under [row] ([SearchDomain.openActionRowsUnder]): what its "collapse sub-trees" closes. */
    fun openUnder(row: SearchDomain.ActionListRow, keepLevels: Int): List<String> =
        SearchDomain.openActionRowsUnder(rows, indexById[row.id] ?: -1, keepLevels)
}

/** User rule 2026-11-25: the right-click entries pinning an action row ([ActionSearchRows.onPin]). */
const val PIN_ROW_LABEL: String = "pin this row"
const val UNPIN_ROW_LABEL: String = "unpin this row"
const val PIN_ROW_ID: String = "pin"


/**
 * User rule 2026-11-15: *"Add a visual indication in the added elements list and the action section for elements that
 * are in the added elements list only because they are selected in the search result list but not added via the
 * right-click menu. The actions in the action section that are only associated with not added elements also have this
 * visual. It could be maybe a grayer color."* — the keys of those elements, given by a Search window to its two right
 * sections (each a Search window of its own), which draw such rows at [NOT_ADDED_ALPHA].
 */
internal val LocalNotAdded = androidx.compose.runtime.compositionLocalOf<Set<String>> { emptySet() }

/** How faint a row listed only because it is selected is drawn ([LocalNotAdded]). */
internal const val NOT_ADDED_ALPHA = 0.5f

/** docs/general/window_row.md § *Added elements list section*: *"in "transparent" mode if it was not already added manually"*. */
internal fun Modifier.transparentRow(): Modifier = this.semantics { this[TransparentRow] = true }.alpha(NOT_ADDED_ALPHA)

/** Said to the tests that read which rows are drawn so. */
internal val TransparentRow = androidx.compose.ui.semantics.SemanticsPropertyKey<Boolean>("TransparentRow")

/** The room between a pop-up's window surface and its search ([LocalPopupChrome]). */
internal val POPUP_CONTENT_PADDING = 8.dp

/**
 * Whether the Search window drawn here is one of the two right sections of a pop-up, given by that pop-up: as tall as its
 * rows then, as the pop-up is (docs/general/window_row.md § *Pop-up windows*). Any other one drawn inside a window takes its room.
 */
internal val LocalFitsItsList = androidx.compose.runtime.staticCompositionLocalOf { false }


/**
 * Where an [ItemResultRow]'s arrow has its middle, from the row's indent: the row's padding, its kind section and the gap
 * after it when it shows one, half the arrow. The guide-line of the rows hanging from it ([nestingGuideLines]).
 */
internal fun itemArrowCenter(kind: SearchDomain.Kind, kindWidth: Dp): Dp =
    RESULT_ROW_PADDING + (if (!SearchDomain.isPickedRow(kind) && kind != SearchDomain.Kind.Action) kindWidth + RESULT_ROW_GAP else 0.dp) + 10.dp

/** What a drop-down's Search window opens on nothing: it opens no element ([OptionSearchMenu]). */
internal val OPTION_OPENERS =
    SearchRowOpeners(onOpenTaskEdit = {}, onOpenCategory = {}, onOpenPeriodKind = {}, onEditAlarmOrTimer = {}, onEditReminder = {})

internal val OPTION_HANDLERS =
    AddedActionHandlers(
        onStartNow = {}, onEdit = {}, onGoToTaskTree = {}, onDeepCopyCell = {}, onOpenResilienceSearch = {}, onOpenKindSearch = {},
        timerRun = { _, _ -> }, reminderEditor = {}, onCreate = {}, onDuplicate = { _, _ -> emptyList() }, onPlaceOnCalendar = {},
    )

/** How wide a drop-down's Search window is, and the tallest: it is as tall as its rows below that. */
internal val OPTION_MENU_WIDTH = 290.dp
internal val OPTION_MENU_MAX_HEIGHT = 420.dp

/**
 * User rule 2026-11-12: *"All the drop-down menus of the app must be Search windows as well."* **The list a drop-down opens
 * is a Search window** — the very [SearchWindow], its search section alone ([EMBEDDED_SEARCH_SPLITS]: no head, no actions,
 * no added elements), its rows the drop-down's [options] ([SearchDomain.optionResults]), the bar finding among them, its
 * background menu showing its other parts. Supplied rows default to options; a picker may give them domain kinds. In the
 * drop-down's own pop-up, focusable so the bar takes typing, as the configurations tree's are; as tall as the rows it
 * lists now, at most [OPTION_MENU_MAX_HEIGHT] ([popupSize]).
 */
@Composable
internal fun OptionSearchMenu(
    /** What list this is, in a few words: its id ends with it, and its configuration is kept under it. */
    name: String,
    open: Boolean,
    onDismiss: () -> Unit,
    options: SearchOptions,
    /** A query supplied by the field this menu belongs to, kept in sync as that field changes. */
    syncedQuery: String? = null,
    /** Reports edits made in this menu's search bar to the field supplying [syncedQuery]. */
    onSyncedQueryChange: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** Its width; where its rows also say their kind ([SearchOptions.rowKinds]), that column comes on top of it. */
    width: Dp = OPTION_MENU_WIDTH,
    /**
     * False in an editor whose field must keep the caret while the list is open (the calendar's focus-gated editors): the
     * list is not typed in then, its rows clicked alone.
     */
    focusable: Boolean = true,
    /** A right-click menu: at the pointer ([AppDropdownMenu]'s own), or at [offset] from its anchor. */
    atPointer: Boolean = false,
    offset: androidx.compose.ui.unit.DpOffset = androidx.compose.ui.unit.DpOffset(0.dp, 0.dp),
    /** A right-click menu ([ActionMenu]): its context is its own ([ContextDomain.menuContextId]), else a drop-down's. */
    rightClick: Boolean = false,
) {
    // User rule 2026-11-25: what it opens with is its context's default — the user's where changed ([ContextDomain]).
    val contextDefaults = LocalContextDefaults.current
    // User rule 2026-11-15: *"Every menu stay open after you choose an entry"* — a pick acts and the menu stays, whatever
    // its caller does on the pick (most close their own menu in it): it is held open until a press outside it, Escape, or
    // its anchor leaving the screen. A menu the caller closes otherwise closes.
    var held by remember { mutableStateOf(false) }
    val shown = open || held
    val latestDismiss by rememberUpdatedState(onDismiss)
    // Each time it is closed: a menu closed and opened again by one press (a right-click elsewhere on the calendar) is
    // registered again, though no frame saw it closed ([transientMenuDismissal] below).
    var closings by remember { mutableStateOf(0) }
    val close = {
        held = false
        closings++
        latestDismiss()
    }
    fun holding(act: (String) -> Unit): (String) -> Unit = { id ->
        held = true
        act(id)
    }
    // What the caller gives now — every recomposition of the caller, the menu open or not: a window made of this menu lists
    // it live (anomaly 2026-11-25).
    val givenNow = remember { mutableStateOf(options) }
    val callerOptions = options
    androidx.compose.runtime.SideEffect { givenNow.value = callerOptions }
    val options = SearchOptions(
        options = options.options, checked = options.checked, onClick = holding(options.onClick),
        onSelectAll = { ids -> held = true; options.onSelectAll(ids) }, onSolo = holding(options.onSolo),
        leading = options.leading, onNearEnd = options.onNearEnd, onDrop = options.onDrop, canDrop = options.canDrop,
        disabled = options.disabled, onCreate = options.onCreate?.let(::holding), integers = options.integers,
        hoverPopup = options.hoverPopup, listName = name, separators = options.separators, elementIds = options.elementIds,
        asGiven = givenNow, trailing = options.trailing, problem = options.problem, rowKinds = options.rowKinds, under = options.under,
        dragOnCalendar = options.dragOnCalendar,
    )
    // Anomaly 2026-11-21 (*"The right-click doesn't work..."*): the ONE registration of this menu with the host that closes
    // menus on a press outside them. A caller registering the same menu again was closed by this one opening — the host
    // closes every other menu as one opens — and took the menu with it: the calendar's right-click menu was gone in the
    // frame it opened, the left-side menu's background menu too. Keyed on [closings], so a press that closes the menu and
    // opens it again registers it again.
    val menuKey = androidx.compose.runtime.key(closings) { transientMenuDismissal(shown, close) }
    val enclosingMenus = LocalEnclosingMenus.current
    // Drop-down lists belong to their button or field, not the result list containing it.
    CallerMustBeInARow(shown && !rightClick, "a menu")
    val kindsWidth = if (options.rowKinds.isEmpty()) 0.dp else KIND_SECTION_WIDTH + RESULT_ROW_GAP
    val leastWidth = minOf(width, POPUP_LEAST_WIDTH) + kindsWidth
    FieldDropdownMenuContext(rightClick = rightClick) {
    // It is a Search window: its menu window shows it bare, and it wears a window's surface ([LocalPopupChrome]).
    androidx.compose.runtime.CompositionLocalProvider(LocalBareMenu provides true, LocalPopupLeastWidth provides leastWidth) {
    AppDropdownMenu(
        expanded = shown,
        onDismissRequest = close,
        properties = PopupProperties(focusable = focusable),
        modifier = modifier,
        offset = offset,
        atPointer = atPointer,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            LocalPopupChrome provides PopupChrome(rowsFrom = leastWidth), LocalEnclosingMenus provides enclosingMenus + menuKey,
            LocalPopupLeastWidth provides POPUP_LEAST_WIDTH,
        ) {
        OptionSearchList(
            name = name,
            contextId = if (options.integers != null) "integers" else org.example.project.scheduler.domain.ContextDomain.menuContextId(name, rightClick),
            options = options,
            onDismiss = close,
            syncedQuery = syncedQuery,
            onSyncedQueryChange = onSyncedQueryChange,
            // One that does not take the focus leaves the caret in its field ([focusable]).
            summoned = focusable,
            checkHidden = rightClick && shown,
            modifier = Modifier.popupSize(width + kindsWidth, OPTION_MENU_MAX_HEIGHT).dismissesMenusOnPress(),
        )
        }
    }
    }
    }
}

/**
 * **The list a drop-down or a window shows: a Search window drawn inside it** (user rule 2026-11-12 for a drop-down,
 * docs/general/window_row.md for a window, [WindowRows]) — its rows the [options] given, its configuration its context's
 * ([contextId]) as the user left it, kept by its [name] under the window it is drawn in. The ONE body of both.
 */
@Composable
internal fun OptionSearchList(
    name: String,
    contextId: String,
    options: SearchOptions,
    onDismiss: () -> Unit,
    syncedQuery: String? = null,
    onSyncedQueryChange: ((String) -> Unit)? = null,
    /** Made to appear by a caller ([SearchWindow]'s `summoned`). */
    summoned: Boolean = true,
    /** A right-click menu shown: tell ([UiContract]) where its code's entries hide some the caller gives. */
    checkHidden: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val contextDefaults = LocalContextDefaults.current
        val opened = remember(contextDefaults, contextId) {
            org.example.project.scheduler.domain.ContextDomain.configOf(contextDefaults, contextId)
        }
        // User rule 2026-11-13: a drop-down's list has an id — the window's it opens over, and its [name], which says
        // what list it is (written where it is called: a place in the code would change from one build to the next).
        val listId = embeddedSearchId("list:$name" + if (options.rowKinds.isEmpty()) "" else ":domain-rows")
        androidx.compose.runtime.CompositionLocalProvider(LocalArrowOwner provides listId) {
        // Its configuration is kept with that window ([rememberInsideConfig]) — but what is typed in its bar, which
        // finds an entry for this opening and starts empty at the next.
        val keptOpened = opened.copy(dropButtons = options.onDrop != null)
        var kept by rememberInsideConfig(listId, keptOpened)
        var typed by remember(syncedQuery) { mutableStateOf(syncedQuery.orEmpty()) }
        // User 2026-12-09: its entries are its configuration's "Entries of its field" answer — one an older build kept under
        // "Types: option" is read so ([SearchDomain.Config.decode]). A build of 2026-11-21 kept it on no type: healed.
        // A menu's entries as an older build gave them, kept with it: the ones it gained since are shown ([ContextDomain.healedMenuEntries]).
        val config = kept.let { it.copy(entries = org.example.project.scheduler.domain.ContextDomain.healedMenuEntries(name, it.entries)) }.let { if (it.kinds.isEmpty()) it.copy(kinds = keptOpened.kinds, filters = it.filters.copy(optionsOf = keptOpened.filters.optionsOf)) else it }.copy(query = typed)
        // Anomaly 2026-12-10 (*"the right-click menu in a field of the countdown of a timer is empty"*): the code's own
        // "Entries, in order" of a menu named none of the entries its caller gave, and hid them all. The user may hide an
        // entry; the code never does it silently — told ([UiContract]) wherever the code's list misses a given entry.
        if (checkHidden) {
            val codeEntries = org.example.project.scheduler.domain.ContextDomain.MENU_ENTRIES[name]
            if (codeEntries != null && config.entries == codeEntries) {
                val hidden = options.options.map { (id, label) -> options.elementIds[id] ?: label }
                    .filter { it != SEPARATOR_ID && it !in codeEntries }.distinct()
                if (hidden.isNotEmpty()) UiContract.report("menu \"$name\" hides entries its caller gives, its code's \"Entries, in order\" naming none of them: $hidden")
            }
        }
        val setConfig = { next: SearchDomain.Config ->
            val queryChanged = next.query != typed
            typed = next.query
            kept = next.copy(query = "")
            if (queryChanged) onSyncedQueryChange?.invoke(next.query)
        }
        // User rule 2026-11-27: what it shows of itself (its sections, their lines) comes back as it was left while its
        // caller is the same — this drop-down of the window it opens over, kept by its id ([rememberKeptParts]); that window
        // closed, they are forgotten with it (`App`'s close of a window, a field's window opened again).
        // Not where it was scrolled: a menu opens on its first entries, whatever it lists this time.
        // docs/general/window_row.md (*"Every window has a header top, shown or hidden"*): the rows of a framed window ([AppWindowFrame])
        // are that window: its "Header" shows or hides the frame's header, shown at first. A drop-down has none.
        val frameHead = LocalFrameHead.current
        var splits by rememberKeptParts(listId, if (frameHead != null) EMBEDDED_SEARCH_SPLITS.copy(headerRemoved = false) else EMBEDDED_SEARCH_SPLITS) { it.copy(scrolls = emptyList()).let { s -> if (options.rowsAlone) rowsAloneParts(s).copy(marginsRemoved = true) else s } }
        val headRemoved = splits.headerRemoved
        if (frameHead != null) androidx.compose.runtime.SideEffect { frameHead.removed.value = headRemoved }
        // No account is searched: the options are the rows.
        val nothing = remember { SchedulerState.empty() }
        RegisterEmbeddedSearch(listId, name, config, open = true, saved = false, set = setConfig, parts = splits)
        // Its rows hold no frame of theirs: a list in a row is no window's rows ([LocalFrameHead]).
        androidx.compose.runtime.CompositionLocalProvider(LocalFrameHead provides null) { SearchWindow(
            frameMenu = frameHead?.menu,
            state = nothing,
            openers = OPTION_OPENERS,
            onStartTaskNow = {},
            onGoToTaskTree = { _, _ -> },
            onDeepCopyCell = {},
            actionHandlers = OPTION_HANDLERS,
            onIntent = {},
            onDismiss = onDismiss,
            config = config,
            onConfigChange = setConfig,
            splits = splits,
            onSplitsChange = { splits = it },
            embedded = true,
            summoned = summoned,
            openedConfig = keptOpened,
            options = options,
            onDrop = options.onDrop?.let { drop -> { row -> (row as? SearchDomain.ItemResult)?.id?.let(drop) } },
            canDrop = { row -> (row as? SearchDomain.ItemResult)?.id?.let { it != SearchDomain.SELECT_ALL_OPTION && options.canDrop(it) } == true },
            modifier = modifier,
        ) }
        }
}

/**
 * User rule 2026-11-12: **what a Search window drawn inside another asks of `App`** ([LocalEmbeddedSearch]): its
 * configuration, held by the caller, and what its drop buttons do.
 */
class EmbeddedSearchRequest(
    val config: SearchDomain.Config,
    val onConfigChange: (SearchDomain.Config) -> Unit,
    val onDrop: ((SearchDomain.Result) -> Unit)?,
    val canDrop: (SearchDomain.Result) -> Boolean = { true },
    /** Rows picked at a click, as a cell's Edit Mode picks ([SearchPicker]); null: rows as a Search window has them. */
    val picker: SearchPicker? = null,
    /** Its bar is a field outside it ([PopupSearchField]). */
    val barOutside: Boolean = false,
    /** The rows selected, not added, that its added elements show ([SearchWindow]'s `onSelectedAdded`). */
    val onSelectedAdded: ((List<String>) -> Unit)? = null,
    /** The configurations tree in place of its list (a ▾ pop-up, [SearchTreeList]). */
    val treeList: SearchTreeList? = null,
    /** What it shows of itself, and where that is told; null: [EMBEDDED_SEARCH_SPLITS], kept by the window itself. */
    val splits: SearchSplits? = null,
    val onSplitsChange: (SearchSplits) -> Unit = {},
    /** What its configurations' Reset goes back to. */
    val openedConfig: SearchDomain.Config? = null,
    /** Its head's ✕. */
    val onDismiss: () -> Unit = {},
    /** Made to appear by a caller's press ([SearchWindow]'s `summoned`): a ▾'s pop-up. */
    val summoned: Boolean = false,
    /** The left-side menu's items, its list's first rows ([MenuSearchRows]); null for any other window. */
    val menuList: MenuSearchRows? = null,
    /** What its ▾'s "Relevant here" leads with. */
    val relevantSettings: List<SearchDomain.Setting> = emptyList(),
    /**
     * User 2026-12-05 (*"Any window has an id"*): its own id ([embeddedSearchId]) — what its ▾ window is named after, so
     * that one left pinned comes back after a restart ([PopupMemory]). Null: its ▾ keeps its own state, named nowhere.
     */
    val id: String? = null,
)

/**
 * User rule 2026-11-15: **the configurations tree drawn as a Search window's list** ([SearchWindow]'s `treeList`): the ▾
 * pop-ups. [content] draws it with the window's own rows ([TreeRows]); [arrowDepth] is the level of the ▾ in the window's
 * bar — the configurations of this pop-up's own search.
 */
class SearchTreeList(
    val arrowDepth: Int,
    val content: @Composable (rows: TreeRows) -> Unit,
)

/**
 * User 2026-11-27 (*"Isn't it easy to just call existing code instead of having duplicate codes in the app?"*): **what a
 * Search window gives the tree it lists** — [row] draws a row of it as the window draws a result row ([ItemResultRow]: its
 * look, its one row menu, its double-click), [add] adds elements to the window's added elements.
 */
class TreeRows(val add: (List<String>) -> Unit, val row: @Composable (TreeRowSpec) -> Unit) {
    companion object {
        /** No Search window around it (a test drawing a row alone): the row drawn the same, its menu doing nothing. */
        val ALONE = TreeRows(add = {}) { spec ->
            ItemResultRow(
                kindWidth = spec.kindWidth, item = spec.item, categories = emptyList(), expanded = false, onToggleExpand = {},
                query = "", selected = spec.revealing, inSelection = false, onSelect = {}, onOpen = {},
                onDoubleClick = {}, onAdd = {}, onAddReplacing = {}, onPrimaryRelease = spec.onClick, leading = spec.leading,
                trailing = spec.trailing, showArrow = false, nameWidth = spec.nameWidth, namePath = spec.namePath,
                kindShown = spec.kindShown,
            )
        }
    }
}

/** A row of the ▾ tree: its element, and what only the tree adds to a result row. */
class TreeRowSpec(
    val item: SearchDomain.ItemResult,
    /** The kind section's width, the widest kind its column lists ([rememberKindSectionWidth]). */
    val kindWidth: Dp,
    /** False where its column lists search configurations alone ([ItemResultRow]'s `kindShown`). */
    val kindShown: Boolean = true,
    /** Its click, taken on the release (a category pins the pop-up it opens); null: none. */
    val onClick: (() -> Unit)? = null,
    /** A category's pop-up is the one shown: drawn as the selected row. */
    val revealing: Boolean = false,
    val leading: (@Composable () -> Unit)? = null,
    /** A configuration's control. */
    val trailing: (@Composable () -> Unit)? = null,
    val nameWidth: Dp? = null,
    val namePath: String? = null,
)

/** The surface of the ▾ tree's rows: what their keys are drawn under ([SearchWindow]'s `elementMenu`). */
private const val TREE_SURFACE: String = "tree:"

/**
 * User rule 2026-11-12: **a Search window inside the actions section** (the "List of parents"), drawn by `App` with the
 * handlers of the window it stands in ([SearchWindow]'s `embedded`), its search section alone ([EMBEDDED_SEARCH_SPLITS]).
 * Null where no `App` provides one (a test): nothing is drawn.
 */
val LocalEmbeddedSearch = androidx.compose.runtime.compositionLocalOf<(@Composable (EmbeddedSearchRequest, Modifier) -> Unit)?> { null }

/**
 * User rule 2026-11-21: **whether a Search window is a section of another** — the actions section ([ActionSearchRows]) or
 * the added elements list ([AddedSearchRows]): the background right-click menu is the whole window's, never a section's.
 */
internal fun isSearchSection(actionRows: ActionSearchRows?, addedList: AddedSearchRows?): Boolean =
    actionRows != null || addedList != null

/** An embedded Search window's parts: no head, no actions, no added elements — the search section alone. */
val EMBEDDED_SEARCH_SPLITS: SearchSplits = SearchSplits(headerRemoved = true, actionsRemoved = true, addedRemoved = true)

/**
 * User rule 2026-11-29: **a row with the button its element's own "Clicks and keys" put on it** ([content] the row), at its
 * right — "open" opening the element, "▾ window" its pop-up window ([ButtonSearchPopup]); none drawn while it has none, nor
 * while "Arrange by dragging" is on ([shown]), when a press on a row does nothing.
 */
@Composable
internal fun RowPressButton(
    state: SchedulerState,
    row: SearchDomain.Result,
    openers: SearchRowOpeners,
    onIntent: (SchedulerIntent) -> Unit,
    shown: Boolean,
    /** User 2026-12-01: a text drawn at the row's left ([SearchDomain.Config.rowText]); null, none. */
    leftText: String? = null,
    content: @Composable () -> Unit,
) {
    if (leftText != null) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(leftText, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(end = 6.dp))
            Box(Modifier.weight(1f)) { RowPressButton(state, row, openers, onIntent, shown, null, content) }
        }
        return
    }
    val presses = org.example.project.scheduler.domain.PressDomain
    val key = SearchDomain.keyOf(row)
    val does = if (shown && row.kind != SearchDomain.Kind.Creation) presses.buttonOf(state.pressBindings, key) else org.example.project.scheduler.domain.PressDomain.ButtonDoes.None
    if (does == org.example.project.scheduler.domain.PressDomain.ButtonDoes.None) {
        content()
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.weight(1f)) { content() }
        when (does) {
            org.example.project.scheduler.domain.PressDomain.ButtonDoes.Open -> FrameButton(does.buttonText) { openers.open(state, row) }
            // Shown at its click, stuck to the button (the blank child row's pop-up, `popups.md`).
            org.example.project.scheduler.domain.PressDomain.ButtonDoes.PopUp ->
                HoverPopupRow(popup = { ButtonSearchPopup(key, state, onIntent) }, opensOnHover = false) { FrameButton(does.buttonText) {} }
            org.example.project.scheduler.domain.PressDomain.ButtonDoes.None -> Unit
        }
    }
}

/** A pop-up window as its caller defines it: what it is set to and shows, and what sets them ([rememberCallerWindow]). */
internal class CallerWindow(
    val config: SearchDomain.Config,
    val set: (SearchDomain.Config) -> Unit,
    val parts: SearchSplits,
    val setParts: (SearchSplits) -> Unit,
)

/** The parts the pop-up of [press] shows until the user changes them ([org.example.project.scheduler.domain.CallerWindows]). */
internal fun openedCallerParts(press: org.example.project.scheduler.domain.PressDomain.Press): SearchSplits = when (press) {
    org.example.project.scheduler.domain.PressDomain.Press.ArrowClick -> EMBEDDED_SEARCH_SPLITS
    org.example.project.scheduler.domain.PressDomain.Press.PercentClick -> WEIGHTS_POPUP_PARTS
    else -> SearchSplits(headerRemoved = true)
}

/**
 * `docs/general/window_row.md` § *Caller*: **the pop-up [press] opens on [key]'s row, as its caller defines it** — [opened], with what
 * the user changed of it in the row's "Windows its row opens" action or in the window itself
 * ([org.example.project.scheduler.domain.CallerWindows]). What is typed, added or opened in it lasts as long as it is shown; how its
 * sections are sized and scrolled stays this device's, by [id]. [onIntent] null (a tree that is not the account's): nothing is kept.
 */
@Composable
internal fun rememberCallerWindow(
    id: String?, key: String, press: org.example.project.scheduler.domain.PressDomain.Press, opened: SearchDomain.Config,
    state: SchedulerState, onIntent: ((SchedulerIntent) -> Unit)?,
): CallerWindow {
    val windows = org.example.project.scheduler.domain.CallerWindows
    val bindings by rememberUpdatedState(state.pressBindings)
    val latestIntent by rememberUpdatedState(onIntent)
    val base = remember(state.pressBindings, key, press, opened) { windows.configOf(state.pressBindings, key, press, opened) }
    var live by remember(key, press, opened) { mutableStateOf(base) }
    val config = when {
        onIntent == null -> live
        // The button's own keeps what was added in it, as it always did.
        press == org.example.project.scheduler.domain.PressDomain.Press.ButtonClick -> base.copy(query = live.query)
        else -> windows.passing(base, live)
    }
    fun write(next: List<org.example.project.scheduler.domain.PressBinding>) {
        if (next != bindings) latestIntent?.invoke(SchedulerIntent.SetPressBindings(next))
    }
    val openedParts = openedCallerParts(press)
    var kept by rememberKeptParts(id, openedParts)
    val parts = if (onIntent == null) kept else kept.withFlags(windows.bindingOf(state.pressBindings, key, press)?.parts ?: openedParts.flagsText)
    return CallerWindow(
        config,
        set = { next -> live = next; write(windows.with(bindings, key, press, opened, next)) },
        parts = parts,
        setParts = { next ->
            kept = next
            if (next.flagsText != parts.flagsText) write(windows.withParts(bindings, key, press, next.flagsText.takeIf { it != openedParts.flagsText }))
        },
    )
}

/**
 * User rule 2026-11-29: **the pop-up window a row's button opens** — a Search window like any, as it opens nothing in its
 * search section and nothing added ([org.example.project.scheduler.domain.PressDomain.EMPTY_POPUP]); what the user sets in
 * it is the button's, kept with it ([org.example.project.scheduler.domain.PressBinding.config]), one History Unit each.
 */
@Composable
internal fun ButtonSearchPopup(key: String, state: SchedulerState, onIntent: (SchedulerIntent) -> Unit) {
    val search = LocalEmbeddedSearch.current ?: return
    val presses = org.example.project.scheduler.domain.PressDomain
    val id = embeddedSearchId("button of:$key")
    val window = rememberCallerWindow(id, key, org.example.project.scheduler.domain.PressDomain.Press.ButtonClick, presses.EMPTY_POPUP, state, onIntent)
    RegisterEmbeddedSearch(id, "button", window.config, open = true, saved = false, set = window.set, parts = window.parts)
    search(
        EmbeddedSearchRequest(
            config = window.config,
            onConfigChange = window.set,
            onDrop = null,
            splits = window.parts,
            onSplitsChange = window.setParts,
            openedConfig = presses.EMPTY_POPUP,
        ),
        Modifier.popupSize(contextSize("Children search")),
    )
}

/**
 * User 2026-12-01: *"When the user clicks on the absolute priority on the task row, it opens the priority weights table in a
 * pop-up window that only shows the actions section"* — what a tree drawn in a Search window hands its rows' percentage
 * ([LocalWeightsPopup]): whether the cell's task is known here ([has]) and the pop-up itself ([WeightsPopup]).
 */
internal class WeightsPopups(val has: (CellId) -> Boolean, val draw: @Composable (CellId) -> Unit)

/** The pop-up a task row's percentage opens ([WeightsPopups]); null where none can be: the row opens its window instead. */
internal val LocalWeightsPopup = androidx.compose.runtime.compositionLocalOf<WeightsPopups?> { null }

/**
 * User 2026-12-01: **the "Priority weights" of the task of [cellId] in a pop-up window** — a Search window with its header,
 * its search and its added elements removed, its actions section alone, the task added and its "Priority weights" row
 * pinned. A pop-up window (`popups.md` § *Vocabulary*): no header, stuck to its caller (the percentage, [HoverPopupRow]),
 * no tab in the window bar (drawn inside another, [RegisterEmbeddedSearch]).
 */
@Composable
internal fun WeightsPopup(
    state: SchedulerState,
    cellId: CellId,
    /** The account's, which keeps what the user changes of it ([rememberCallerWindow]); null: a tree that is not its. */
    onIntent: ((SchedulerIntent) -> Unit)? = null,
    /** Draws the window over [state]: `App`'s, or the one of a tree that is not the account's ([rememberTemplateWeightsPopups]). */
    search: (@Composable (EmbeddedSearchRequest, Modifier) -> Unit)? = LocalEmbeddedSearch.current,
) {
    if (search == null) return
    val task = state.cells[cellId]?.taskId ?: return
    val opened = remember(cellId, task) { weightsPopupConfig(SearchDomain.taskKey(task)) }
    val id = embeddedSearchId("priority weights of:" + cellId.value)
    val window = rememberCallerWindow(id, SearchDomain.taskKey(task), org.example.project.scheduler.domain.PressDomain.Press.PercentClick, opened, state, onIntent)
    RegisterEmbeddedSearch(id, "Priority weights", window.config, open = true, saved = false, set = window.set, parts = window.parts)
    search(
        EmbeddedSearchRequest(
            config = window.config,
            onConfigChange = window.set,
            onDrop = null,
            splits = window.parts,
            onSplitsChange = window.setParts,
            openedConfig = opened,
        ),
        Modifier.popupSize(contextSize("Priority weights pop-up")),
    )
}

/** What the weights pop-up of the task [key] opens with. */
internal fun weightsPopupConfig(key: String): SearchDomain.Config =
    SearchDomain.pinnedElementConfig(listOf(key), setOf(SearchDomain.Kind.Task), SearchDomain.actionPin(SearchDomain.AddedAction.TaskPriorityWeights))

/** The account's weights pop-ups ([WeightsPopup]) over [state], kept across its changes. */
@Composable
internal fun rememberAccountWeightsPopups(state: SchedulerState, onIntent: (SchedulerIntent) -> Unit): WeightsPopups {
    val latest by rememberUpdatedState(state)
    val intent by rememberUpdatedState(onIntent)
    return remember { WeightsPopups(has = { latest.cells[it]?.taskId != null }, draw = { WeightsPopup(latest, it, onIntent = { i -> intent(i) }) }) }
}

/**
 * User 2026-12-01: **the default sub-tree's weights pop-ups** — the account's own ([WeightsPopup], the table in rows), over
 * [state], the template's, its edits sent by [onIntent]. It offers that one action ([SearchDomain.actionsOver]), so what the
 * others open or start is nothing here ([OPTION_OPENERS], [OPTION_HANDLERS]).
 */
@Composable
internal fun rememberTemplateWeightsPopups(
    state: SchedulerState,
    onIntent: (SchedulerIntent) -> Unit,
    nowMillis: () -> Long,
    windows: () -> List<SearchDomain.WindowEntry>,
    claudeLogs: () -> org.example.project.claudelogs.ClaudeLogCatalog,
    onPickOnCalendar: (() -> SearchDomain.Config, (SearchDomain.Config) -> Unit) -> (SearchDomain.BoxBound) -> Unit,
): WeightsPopups {
    val latest by rememberUpdatedState(state)
    val latestIntent by rememberUpdatedState(onIntent)
    val latestNowMillis by rememberUpdatedState(nowMillis)
    val latestWindows by rememberUpdatedState(windows)
    val latestClaudeLogs by rememberUpdatedState(claudeLogs)
    val latestPickOnCalendar by rememberUpdatedState(onPickOnCalendar)
    return remember {
        WeightsPopups(
            has = { cellId -> latest.cells[cellId]?.parentListId?.let { latest.lists[it] } != null },
            draw = { cellId ->
                // The template's own rows, without the account's they stand among ([projectDefaultSubtree]): a row naming one of
                // its tasks has the weights it has here, not those of every place the task has there.
                val template = latest.defaultSubtree.tree
                val shown = if (cellId !in template.cells) latest else remember(latest.tasks, template) { latest.copy(cells = template.cells, lists = template.lists) }
                WeightsPopup(shown, cellId, onIntent = null) { request, modifier ->
                    SearchWindow(
                        state = shown, openers = OPTION_OPENERS, onStartTaskNow = {}, onGoToTaskTree = { _, _ -> }, onDeepCopyCell = {},
                        actionHandlers = OPTION_HANDLERS, onIntent = { latestIntent(it) }, onDismiss = request.onDismiss,
                        windows = if (request.config.readsWindows) latestWindows() else emptyList(),
                        nowMillis = { latestNowMillis() }, claudeLogs = latestClaudeLogs(),
                        config = request.config, onConfigChange = request.onConfigChange, openedConfig = request.openedConfig,
                        onPickOnCalendar = latestPickOnCalendar({ request.config }, request.onConfigChange),
                        splits = request.splits, onSplitsChange = request.onSplitsChange, embedded = true, embeddedId = request.id,
                        modifier = modifier,
                    )
                }
            },
        )
    }
}

/** [row] hanging [popups]' pop-up for [cellId], opened by a click on it or by raising [ask]; [row] alone where [popups] is null. */
@Composable
internal fun WithWeightsPopup(popups: WeightsPopups?, cellId: CellId, ask: Int, row: @Composable () -> Unit) {
    if (popups == null) row() else HoverPopupRow(popup = { popups.draw(cellId) }, ask = ask, opensOnHover = false, row = row)
}

/** What the weights pop-up shows of itself as it opens: no header, its actions section alone. */
internal val WEIGHTS_POPUP_PARTS: SearchSplits = SearchSplits.actionsOnly(SearchSplits(headerRemoved = true))

/**
 * User rule 2026-11-12: **a row of a Search window's list with its drop button** at its right ([drop]; none drawn while it
 * is null), the app's cross ([CrossButton]) — the row keeps the rest of the width.
 */
@Composable
internal fun DropButtonRow(
    id: String,
    drop: (() -> Unit)?,
    /** Whether the row is selected, and what leaves it the only one ([rowOfSection]): the cross is in it. */
    selected: Boolean = false,
    onAlone: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    if (drop == null) {
        content()
        return
    }
    // Anomaly 2026-12-10 (*"Everything must be in rows"*): the cross is the row's own, so the two are one row ([ListPart]).
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().callerRow(0, id, selected, onAlone)) {
        Box(Modifier.weight(1f)) { content() }
        CrossButton(onClick = drop)
    }
}

/**
 * User rule 2026-10-04: **the little arrow that retracts a section of the Search window to its head and expands it
 * again** — the tree's own expansion arrow ([TaskSheetExpandArrow]: ▾ open, ▸ retracted), so it reads as the one the
 * user already knows.
 */
@Composable
internal fun SectionArrow(collapsed: Boolean, onToggle: () -> Unit) {
    TaskSheetExpandArrow(hasChildren = true, expanded = !collapsed, onToggle = onToggle, color = MaterialTheme.colorScheme.primary)
}

/**
 * User rule 2026-11-25: **a menu's entries in the order its "Entries, in order" names them** ([entries], by what each entry
 * is: [elementIdOf]) — each entry ONCE. Anomaly 2026-11-26 (*"It works first by scrolling a few pixel, then no right-click
 * menu works anymore"*): "separator" named three times took every separator row each time, the same row twice in the list
 * — two rows of one key, and the list stopped scrolling and the next presses were lost. A name matching several rows (the
 * separators) takes the next one not taken yet.
 */
internal fun orderedByEntries(
    kept: List<Pair<String, String>>,
    entries: List<String>,
    separators: Set<String>,
    elementIdOf: (Pair<String, String>) -> String,
): List<Pair<String, String>> {
    val taken = HashSet<String>()
    return entries.flatMap { entry ->
        val matching = kept.filter { it.first !in taken && elementIdOf(it) == entry }
        val picked = if (matching.any { it.first in separators }) matching.take(1) else matching
        picked.onEach { taken += it.first }
    }
}

/**
 * A Search window's background options: [more], then one per part — anomaly 2026-11-15 (*"the right-click menu of the
 * background of the search window disappears when selecting an option"*): each shows or hides a part, its label turning to
 * say the other, the menu staying for the next.
 */
internal fun partsMenuActions(
    removed: SearchSplits,
    more: List<MenuAction>,
    parts: List<SearchPart>,

    /** What stands after the parts: "Show the search configuration" ([SHOW_SEARCH_CONFIGURATION]). */
    after: List<MenuAction> = emptyList(),
    onToggle: (SearchPart) -> Unit,
): List<MenuAction> =
    more + parts.map { part ->
        MenuAction(part.menuLabel(removed = part.isRemoved(removed)), keepsOpen = true, id = part.entryId) { onToggle(part) }
    } + after

/** User 2026-12-20: the background menu's entry opening the window's search configuration window (its ▾'s). */
internal const val SHOW_SEARCH_CONFIGURATION: String = "Show the search configuration"

/** Its entry's id ([MenuAction.id]), named in the menu's "Entries, in order" ([ContextDomain.MENU_ENTRIES]). */
internal const val SHOW_SEARCH_CONFIGURATION_ID: String = org.example.project.scheduler.domain.ContextDomain.SEARCH_CONFIGURATION_ENTRY

/**
 * Anomaly 2026-11-26 (*"Right-clicking the row Action: Minimum time / Contexts and states opens two windows"*): **a pop-up
 * answers no press until the click that opened it is over** — until it has seen the pointer with no button down. A row's
 * menu is a pop-up Search window opening under the pointer while the right button is still held; on the desktop, Compose
 * turns that held button into a press in the new window (no press of AWT's: the trace showed none), and the pop-up's
 * background answered it with its own menu ("Show the header", …) beside the row's. Its presses are consumed on the
 * Initial pass, before anything inside sees them. Event-driven: no delay decides it. A mouse's only: a finger has no
 * hover, its first press is its own.
 */
internal fun Modifier.deafToTheOpeningClick(): Modifier = composed {
    val over = remember { BooleanArray(1) }
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (!over[0]) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                // A finger has no hover: its first event in the pop-up is a press of its own (docs/PLATFORMS.md).
                val mouse = event.changes.all { it.type == androidx.compose.ui.input.pointer.PointerType.Mouse }
                if (!mouse || event.changes.none { it.pressed }) over[0] = true
                else event.changes.forEach { it.consume() }
            }
        }
    }
}

/** User rule 2026-11-25: the contexts' defaults the user changed, which every menu and drop-down opens with; given by `App`. */
val LocalContextDefaults = androidx.compose.runtime.compositionLocalOf<List<org.example.project.scheduler.domain.ContextDefault>> { emptyList() }

/**
 * What a pop-up's head does as a window's ([PopupWindowHeadBar]): [onDragStart] closes the pop-ups it opened (and takes the
 * pop-up off its anchor), [onDrag] carries it by the pointer's move — its own OS window ([PopupWindowControl]) or its
 * place in the layer it is drawn in — and [detach] makes it a window ([PopupDetacher]) and closes it.
 */
class PopupWindowHead(
    /** The frame id of the window it becomes, or of its kind ("Search", "ConfigSearch"): the head's colour is that one's. */
    val windowId: String,
    /**
     * The head's drag starts: the pop-up hides, its children close, and it is its window at once (named as said), moved
     * by [travelled] — how far the pointer went before the press became a drag (anomaly 2026-11-25: the window opened
     * where the pop-up stood and stayed that far behind the hand for the whole drag).
     */
    val onDragStart: (name: String?, travelled: androidx.compose.ui.geometry.Offset) -> Unit,
    /** The pointer's move: the window follows it. */
    val onDrag: (androidx.compose.ui.geometry.Offset) -> Unit,
    /** Let go: the window kept where it is, the pop-up gone. */
    val onDragEnd: () -> Unit,
    /** A head button: made the window, then as asked; named as its head's "Rename" said, if it did. */
    val detach: (DetachedAs, String?) -> Unit,
    /**
     * `docs/general/window_row.md` (*"Every window is resizable"*): its edge stuck to its caller dragged ([PopupResizeEdges]) — it is
     * its window at once, the rest of that drag resizing it ([DetachedDrag.resizeBy]), the pop-up gone as the drag ends.
     * Null: it cannot become one.
     */
    val resizeDetach: ((PopupEdge) -> DetachedDrag?)? = null,
    /**
     * False: no window of the app can take its place (it stands over the other applications, [PopupWindowControl.startMove]) — its
     * drag moves it, a pop-up still, and its head has no window's buttons.
     */
    val becomesWindow: Boolean = true,
)

/**
 * User rule 2026-11-11: **what the Search window's background menu takes off the window and puts back** — the
 * window's header (its head: the title and the buttons to keep, reduce, resize and close it) and each of the three
 * sections. Taken off, nothing of it is drawn, not even its arrow; put back, a section is EXPANDED, never back as its
 * arrow alone.
 */
internal enum class SearchPart(private val label: String) {
    Header("the header"),
    /** User rule 2026-11-12: the search bar with its down arrow ([SearchSplits.barRemoved]). */
    Bar("the search bar"),
    Search("the search"),
    Actions("the actions"),
    Added("the added elements"),
    /**
     * User 2026-12-20: **the head of every section at once** — its title, its count and its fold arrow
     * ([SearchSplits.sectionHeadsRemoved]). One entry for all of them (user 2026-12-20: *"One entry."*).
     */
    SectionHeads("the section headers");

    fun isRemoved(splits: SearchSplits): Boolean =
        when (this) {
            Header -> splits.headerRemoved
            Bar -> splits.barRemoved
            Search -> splits.searchRemoved
            Actions -> splits.actionsRemoved
            Added -> splits.addedRemoved
            SectionHeads -> splits.sectionHeadsRemoved == true
        }

    /** "Hide …" while it is there, "Show …" once taken off. */
    fun menuLabel(removed: Boolean): String = (if (removed) "Show " else "Hide ") + label

    /** Its background menu entry's id, shown or hidden alike ([MenuAction.id]). */
    val entryId: String get() = label

    /** [splits] with this part taken off, or put back expanded. */
    fun toggled(splits: SearchSplits): SearchSplits {
        val show = isRemoved(splits)
        return when (this) {
            Header -> splits.copy(headerRemoved = !show)
            Bar -> splits.copy(barRemoved = !show)
            Search -> if (show) splits.copy(searchRemoved = false, searchHidden = false) else splits.copy(searchRemoved = true)
            Actions -> if (show) splits.copy(actionsRemoved = false, actionsHidden = false) else splits.copy(actionsRemoved = true)
            Added -> if (show) splits.copy(addedRemoved = false, addedHidden = false) else splits.copy(addedRemoved = true)
            // Hidden, a folded section stays folded: its line's drag opens it (user 2026-12-20).
            SectionHeads -> splits.copy(sectionHeadsRemoved = !show)
        }
    }
}

/**
 * User rule 2026-10-13: **a press on the TITLE of a section or of a group is a press on its arrow** ([SectionArrow]) —
 * *"Clicking in the title of a macro group in the action section must be the same as clicking its expansion arrow
 * button. Same thing for the title of the sections of the Search window and the calendar window."* Put on the title
 * beside every [SectionArrow], with the arrow's own handler: one answer to the press, never a second one.
 */
internal fun Modifier.togglesSection(onToggle: () -> Unit): Modifier = clickable(onClick = onToggle)

/** Where an open row stands, before its key ([SearchSplits.expandedElements]): in the result list, or in the added elements'. */
private const val RESULT_SURFACE: String = "result/"
private const val ADDED_SURFACE: String = "added/"

/** The added elements' row menu: every other element off the list (never off the account). */
private const val REMOVE_OTHERS_LABEL: String = "remove the others"

/**
 * The added elements' row menu (user rule 2026-11-02): every group of the actions section retracted but those holding this
 * element, the section starting at the first of them ([SearchDomain.withOnlyGroupsOf]).
 */
private const val SHOW_ONLY_ACTIONS_LABEL: String = "show only its actions"


/**
 * The left-side menu's Search window as it opens: nothing typed, its items what "In the left-side menu of" lists
 * ([SearchDomain.LATERAL_MENU_DEFAULT]).
 */
val LATERAL_MENU_SEARCH: SearchDomain.Config by lazy { SearchDomain.contextDefault(SearchDomain.LATERAL_MENU_CONTEXT) }

/** What the left-side menu is about, on or off: its ▾'s "Relevant here" leads with it (user rule 2026-11-14). */
val LATERAL_MENU_RELEVANT: List<SearchDomain.Setting> = listOf(SearchDomain.Setting.MenuCustomizing)

/**
 * The left-side menu's id as a Search window: what its ▾ windows, its kept configuration and its kept parts are named
 * after. **Never a row something else is kept on** (found 2026-11-14): it was "LateralMenu", the very row the Task
 * Scheduler page's menu items are written to (`CustomMenuButtons.PLACEMENT_ID`) — a letter typed in the menu's bar wrote
 * the search configuration over the items, which then read as never written (the page's default menu after a restart),
 * and a change of the items wrote them over the configuration. `LateralMenuSearchTest` holds the two apart.
 */
const val LATERAL_MENU_ID: String = "LateralMenuSearch"

/**
 * Anomaly 2026-11-14 (*"Which parts of the left-side menu and of the actions section are shown is not saved across a
 * restart"*): **where a Search window drawn inside the app keeps the parts it shows** ([SearchSplits]) — the left-side
 * menu, by [LATERAL_MENU_ID], and each actions section, by its id (`<window>/actions`). `App` keeps them where the
 * windows' own are kept (`WindowSections`); null where nothing provides it (a test): kept while drawn.
 */
class SearchPartsStore(
    val read: (id: String) -> SearchSplits?,
    val write: (id: String, SearchSplits) -> Unit,
    /** The parts of every Search window drawn inside [id] forgotten (what follows its id with "/" or "▾"). */
    val forgetInside: (id: String) -> Unit = {},
    /**
     * User rule 2026-11-27: the parts of the pop-ups that were open inside [id] alone forgotten ([SearchDomain.isPopupInside]
     * of what follows its id) — closed with it; its own sections' kept.
     */
    val forgetPopupsInside: (id: String) -> Unit = {},
)

val LocalSearchPartsStore = androidx.compose.runtime.staticCompositionLocalOf<SearchPartsStore?> { null }

/**
 * The parts of the Search window [id] drawn inside the app, kept by [LocalSearchPartsStore] where there is one and an id;
 * [opened] until something was kept. [fixed] is applied to whatever is read (a part the caller never shows).
 */
@Composable
internal fun rememberKeptParts(
    id: String?,
    opened: SearchSplits,
    fixed: (SearchSplits) -> SearchSplits = { it },
): androidx.compose.runtime.MutableState<SearchSplits> {
    val store = LocalSearchPartsStore.current
    val held = remember(id) { mutableStateOf(fixed(id?.let { store?.read(it) } ?: opened)) }
    if (store == null || id == null) return held
    return remember(held, store, id) {
        object : androidx.compose.runtime.MutableState<SearchSplits> {
            override var value: SearchSplits
                get() = held.value
                set(next) {
                    if (next == held.value) return
                    held.value = next
                    store.write(id, next)
                }
            override fun component1() = value
            override fun component2(): (SearchSplits) -> Unit = { value = it }
        }
    }
}

/** The part of its window's id the actions section's own ends with ([embeddedSearchId]). */
internal const val ACTIONS_SECTION_PART: String = SearchDomain.ACTIONS_SECTION_PART

/**
 * User rule 2026-11-13: **what the added elements list gives the Search window that is it** ([SearchWindow]'s
 * `addedList`): its [rows] — the elements added to the window it is drawn in, in the order they were added — and
 * what its menus do there: "add" from a sub-tree's cells ([onAdd]), "remove" ([onRemove]), "remove the others"
 * ([onKeepOnly]) and "show only its actions" ([onShowOnlyActions]).
 */
class AddedSearchRows(
    val rows: List<SearchDomain.Result>,
    val onAdd: (keys: List<String>, replacing: Boolean) -> Unit,
    val onRemove: (Set<String>) -> Unit,
    val onKeepOnly: (Set<String>) -> Unit,
    val onShowOnlyActions: (SearchDomain.Result) -> Unit,
    /** User 2026-11-29: the window the list stands in, by its frame id — its own list is "remove", never "remove from" it. */
    val hostWindowId: String? = null,
)

/**
 * The added elements list's Search window as it opens: every kind (its rows are given, not searched), a drop button on
 * each row. What the user makes of it since is kept with the window it is drawn in ([rememberInsideConfig]).
 */
internal val ADDED_LIST_SEARCH: SearchDomain.Config by lazy {
    SearchDomain.contextDefault(SearchDomain.ADDED_LIST_CONTEXT)
}

/** The open rows of the added elements list ([SearchSplits.expandedElements]'s [ADDED_SURFACE] ones) as its own window names them. */
internal fun addedListElements(expanded: Set<String>): Set<String> =
    expanded.filter { it.startsWith(ADDED_SURFACE) }.mapTo(HashSet()) { RESULT_SURFACE + it.removePrefix(ADDED_SURFACE) }

/** [expanded] with the added elements list's open rows being [ofList], as its own window names them. */
internal fun withAddedListElements(expanded: Set<String>, ofList: Set<String>): Set<String> =
    expanded.filterNotTo(HashSet()) { it.startsWith(ADDED_SURFACE) } + ofList.map { ADDED_SURFACE + it.removePrefix(RESULT_SURFACE) }

/**
 * A row's leftmost section: which kind of thing it is. One width for the whole list, so every row's name starts
 * alike — [width], the widest label among the kinds the list HOLDS ([rememberKindSectionWidth]).
 */
@Composable
private fun KindSection(kind: SearchDomain.Kind, width: Dp = KIND_SECTION_WIDTH) {
    Text(
        text = kind.label,
        style = MaterialTheme.typography.labelSmall,
        color = logEntryColor(kind) ?: onTaskCell(MaterialTheme.colorScheme.onSurfaceVariant),
        modifier = Modifier.width(width),
    )
}

/**
 * User rule 2026-10-07: **the kind section is as wide as the widest kind LISTED**, not as the widest there is — a list
 * of tasks alone wrote "task" and left a hundred pixels blank before the arrow, beside a path squeezed for lack of
 * room. Measured on the labels, when the kinds listed change; never above the old fixed width.
 */
@Composable
internal fun rememberKindSectionWidth(rows: List<SearchDomain.Result>): Dp {
    val kinds = rows.mapTo(LinkedHashSet()) { it.kind }
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall
    val density = LocalDensity.current
    return remember(kinds, style, density) {
        val widest = kinds.maxOfOrNull { measurer.measure(it.label, style).size.width } ?: 0
        (with(density) { widest.toDp() } + 8.dp).coerceAtMost(KIND_SECTION_WIDTH)
    }
}

/**
 * The configuration section's **Reset**. One button for the Search window (back to the configuration it opened
 * with, else the default one) and the configuration windows (their own search field and types cleared); greyed
 * while there is nothing to reset.
 */
@Composable
internal fun ResetButton(enabled: Boolean, onReset: () -> Unit) = OutlinedTextButton("Reset", enabled, onReset)

/** A word in a thin outline — [ResetButton]'s face, grey and inert while not [enabled]. */
@Composable
internal fun OutlinedTextButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    val color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = color,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .border(1.dp, color, RoundedCornerShape(6.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 10.dp, vertical = fieldFaceVerticalPadding()),
    )
}

/**
 * The kind drop-down of a search's configuration — a check box per kind; ticking one leaves the menu open, so
 * several can be ticked in turn. One drop-down for the Search window and the Configuration Search window.
 */
@Composable
internal fun KindsDropDown(name: String,
    kinds: Set<SearchDomain.Kind>,
    onKindsChange: (Set<SearchDomain.Kind>) -> Unit,
    modifier: Modifier = Modifier.width(170.dp),
    /** Open the list now, once — see [CheckBoxDropDown]'s `deploy`. */
    deploy: Boolean = false,
    onDeployed: () -> Unit = {},
    /** The kinds listed; the checks of the others stay as they are. */
    options: List<SearchDomain.Kind> = SearchDomain.Kind.entries,
) {
    CheckBoxDropDown(name,
        options = options,
        checked = options.filterTo(HashSet()) { it in kinds },
        face = kindsLabel(kinds, options),
        label = { it.label },
        onChange = { picked -> onKindsChange((kinds - options.toSet()) + picked) },
        modifier = modifier,
        deploy = deploy,
        onDeployed = onDeployed,
    )
}

/**
 * **The check-box drop-down**: a field whose face is [face] and which opens a list of [options], each with a check box
 * (headed by its "Select all" row, [SearchDomain.SELECT_ALL_OPTION]); ticking one leaves the menu open, so several can be ticked in turn, and Shift ticks a
 * range; a right-click on an option checks it alone and closes the list. The one drop-down of its kind — the search
 * kinds and the period edit window's period selector fields.
 */
@Composable
internal fun <T> CheckBoxDropDown(name: String,
    options: List<T>,
    checked: Set<T>,
    face: String,
    label: (T) -> String,
    onChange: (Set<T>) -> Unit,
    modifier: Modifier = Modifier.width(170.dp),
    /**
     * A request to open the list without a click — a one-shot: it opens once [deploy] turns true and [onDeployed]
     * takes the request back, so the list closes like any other afterwards and never reopens on recomposition.
     */
    deploy: Boolean = false,
    onDeployed: () -> Unit = {},
    /**
     * User rule 2026-10-11, for a list with no end (the occurrences of a pattern that repeats for ever): called as the
     * list is scrolled to its bottom, so the caller lists more — *"they must not all show in the drop-down list, but
     * more must show as the user scrolls down in it"*. Null: the list is whole.
     */
    onNearEnd: (() -> Unit)? = null,
    /** A name the bar holds that no option has: the "create “…”" row, and what it makes ([SearchOptions.onCreate]). Null: none. */
    onCreate: ((String) -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    val range = rememberCheckRange<T>()
    val latestOnDeployed by rememberUpdatedState(onDeployed)
    LaunchedEffect(deploy) {
        if (!deploy) return@LaunchedEffect
        // One frame later: the field is laid out, so the list hangs from it rather than from the window's corner.
        withFrameNanos { }
        open = true
        latestOnDeployed()
    }
    val popupOpener = rememberPopupOpener()
    Box(modifier) { OpenedBy(popupOpener) {
        Text(
            text = "$face  ▾",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp))
                .menuToggleClickable(open, popupOpener) { open = it }
                .padding(horizontal = 10.dp, vertical = fieldFaceVerticalPadding()),
        )
        // User rule 2026-11-12: the list is a Search window ([OptionSearchMenu]); the options by their place in [options].
        val latestOnChange by rememberUpdatedState(onChange)
        val latestChecked by rememberUpdatedState(checked)
        val latestOptions by rememberUpdatedState(options)
        fun optionAt(id: String): T? = id.toIntOrNull()?.let { latestOptions.getOrNull(it) }
        OptionSearchMenu(name,
            open = open,
            onDismiss = { open = false },
            modifier = Modifier.checkRangeShift(range),
            options = SearchOptions(
                options = options.mapIndexed { i, option -> i.toString() to label(option) },
                checked = options.indices.filterTo(HashSet()) { options[it] in checked }.mapTo(HashSet()) { it.toString() },
                // Ticking one leaves the list open, so several are ticked in turn; Shift ticks a range.
                onClick = { id -> optionAt(id)?.let { latestOnChange(range.toggle(latestOptions, latestChecked, it)) } },
                onSelectAll = { ids ->
                    val listed = ids.mapNotNull(::optionAt)
                    val current = latestChecked
                    latestOnChange(if (current.containsAll(listed)) current - listed.toSet() else current + listed)
                },
                // A right-click picks this option ALONE and closes the list — the one-choice shortcut of a list that
                // otherwise stays open to be ticked in turn.
                onSolo = { id ->
                    optionAt(id)?.let { latestOnChange(setOf(it)) }
                    open = false
                },
                onNearEnd = onNearEnd,
                onCreate = onCreate,
            ),
        )
    }}
}

@Composable
internal fun FieldDropdownMenuContext(@Suppress("UNUSED_PARAMETER") rightClick: Boolean = false, content: @Composable () -> Unit) {
    // A field drop-down is anchored to its field, its caller; the list it stands in only says which row is the field's
    // (docs/general/window_row.md § caller, [popupFit]). Nothing of a call site chooses where it opens.
    content()
}

/** How close to its bottom a list is "at its end" ([CheckBoxDropDown]'s `onNearEnd`): about two rows. */
private const val NEAR_END_PX: Int = 96

/**
 * [CheckBoxDropDown]'s one-choice sibling: the same field (its face [selected]'s [label], drawn as that one is), whose
 * list of [options] closes on the one picked. [leading] draws something before an option's name, on the face too (the
 * period edit window's drawing swatches).
 */
@Composable
internal fun <T> ChoiceDropDown(name: String,
    options: List<T>,
    selected: T?,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier.width(170.dp),
    placeholder: String = "choose…",
    enabled: Boolean = true,
    leading: (@Composable (T) -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    val usable = enabled && options.isNotEmpty()
    val popupOpener = rememberPopupOpener()
    Box(modifier) { OpenedBy(popupOpener) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp))
                .then(if (usable) Modifier.menuToggleClickable(open, popupOpener) { open = it } else Modifier)
                .padding(horizontal = 10.dp, vertical = fieldFaceVerticalPadding()),
        ) {
            if (selected != null && leading != null) leading(selected)
            Text(
                text = (selected?.let(label) ?: placeholder) + "  ▾",
                style = MaterialTheme.typography.bodyMedium,
                color = if (usable) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // User rule 2026-11-12: the list is a Search window ([OptionSearchMenu]), closing on the one picked.
        OptionSearchMenu(name,
            open = open,
            onDismiss = { open = false },
            options = SearchOptions(
                options = options.mapIndexed { i, option -> i.toString() to label(option) },
                checked = null,
                onClick = { id ->
                    open = false
                    id.toIntOrNull()?.let(options::getOrNull)?.let(onSelect)
                },
                leading = leading?.let { draw -> { id -> id.toIntOrNull()?.let(options::getOrNull)?.let { draw(it) } } },
            ),
        )
    }}
}

/**
 * The drop-down's face: the checked kinds by name, or "every kind" / "no kind". "Every kind" only of the whole list: of
 * a list narrowed to a feature page's kinds it would read as it did before the page was picked (anomaly 2026-11-01).
 */
internal fun kindsLabel(kinds: Set<SearchDomain.Kind>, options: List<SearchDomain.Kind>): String =
    when {
        kinds.none { it in options } -> "no kind"
        options.size == SearchDomain.Kind.entries.size && options.all { it in kinds } -> "every kind"
        else -> options.filter { it in kinds }.joinToString(", ") { it.label }
    }

private fun resultKey(result: SearchDomain.Result): String = SearchDomain.keyOf(result)

/** One move of a list's selection, to the row [key]; [clicked]: on the row itself, where it was seen. The list follows it once. */
private class RowMove(val key: String, val clicked: Boolean) {
    var followed = false
}

/** What a list was asked and the rows it answered with, as last drawn: another list starts at its top. */
private class ListRead(val query: String, val asked: List<Any?>, val keys: List<String>)

/** When a row was last pressed, by the event's own clock, outliving a restart of the row's gesture. */
private class LastPress {
    var atMillis: Long? = null
}

/**
 * The press gestures every result row shares: press selects, double-click opens, right-click menus — and selects nothing
 * (docs/general/window_row.md § *Row selection*: a row stops being selected at a LEFT-click on another). **The double-click is
 * read off the two presses' own times** (anomaly 2026-11-01: *"it doesn't work only when there is already something in the
 * added elements list"*): the press that follows a right-click menu, or another application, gives the window back the
 * focus, and a detector that keeps its first tap inside its gesture could lose it there.
 *
 * **A finger selects as it lifts from a tap** ([awaitTap]), and opens as it lifts from a second: on the press, every scroll of
 * the list selected the row it started on (`docs/PLATFORMS.md`).
 */
private fun Modifier.resultRowGestures(
    key: Any,
    onSelect: () -> Unit,
    onOpen: () -> Unit,
    onOpenMenu: () -> Unit,
): Modifier = composed {
    val last = remember { LastPress() }
    Modifier
        .pointerInput(key) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                val tap = if (down.byFinger) awaitTap(down) ?: return@awaitEachGesture else null
                // On the press rather than a tap: a tap waits out the double-click window before it fires, and a
                // row that selects a third of a second after the click reads as a row that missed it.
                onSelect()
                val before = last.atMillis
                val second = (tap != null || currentEvent.buttons.isPrimaryPressed) && before != null &&
                    down.uptimeMillis - before <= viewConfiguration.doubleTapTimeoutMillis
                last.atMillis = (tap ?: down).uptimeMillis.takeUnless { second }
                if (second) onOpen()
                (tap ?: waitForUpOrCancellation())?.consume()
            }
        }
        // Innermost, so it sees the press first and consumes a right-click before the tap detector does.
        .then(contextMenuModifier(enabled = true, key = key, onOpen = onOpenMenu))
}

/**
 * Anomaly 2026-10-15 (*"I right-clicked on the element type drop-down menu in the Search window, and it opened a menu as
 * if I right-clicked on the element in the result list"*): **a drop-down option acts on the RELEASE**, the whole click
 * consumed here, before the row's own gestures see it. On the desktop the list is a window of its own: closed on the
 * press, it vanished under a button still held, and the rest of the click reached the row under it.
 *
 * Anomaly 2026-11-15 (7, *"under Parents, click in 'add a parent', right-click, select show the header, and the window
 * disappears"*): that day's fix took the RIGHT button alone, and a click on a menu entry still acted on the press — the
 * rest of it reached the "add a parent" pop-up under the menu, whose row picked a parent and closed it. One rule for
 * both buttons: [onPrimary] on a click's release, [onSecondary] on a right-click's.
 *
 * A finger picks by a tap ([awaitTap]), its lift alone consumed: its drag scrolls the list, and held it opens the row's menu.
 */
private fun Modifier.pickOnRelease(
    key: Any,
    onPrimary: (() -> Unit)?,
    onSecondary: (() -> Unit)?,
    /**
     * Anomaly 2026-11-26 (*"Clicking on the input field shouldn't activate collapse"*): where a press is the row's controls'
     * own ([ItemResultRow]'s trailing field, its fix buttons, what it holds under its line), in this modifier's space — left to
     * them, never a pick. Anomaly 2027-01-02: what a window's row held was missing, and no click reached a button of an alarm.
     */
    skip: (androidx.compose.ui.geometry.Offset) -> Boolean = { false },
): Modifier =
    composed {
        val primary by rememberUpdatedState(onPrimary)
        val secondary by rememberUpdatedState(onSecondary)
        val skipped by rememberUpdatedState(skip)
        pointerInput(key) {
            awaitPointerEventScope {
                while (true) {
                    val press = awaitPointerEvent(PointerEventPass.Initial)
                    if (press.type != PointerEventType.Press) continue
                    if (press.changes.any { skipped(it.position) }) continue
                    val finger = press.changes.first().takeIf { it.byFinger }
                    if (finger != null) {
                        // One that stops a list still scrolling is that list's: it picks nothing.
                        if (primary == null || finger.isConsumed) continue
                        val tap = awaitTap(finger, PointerEventPass.Initial) ?: continue
                        tap.consume()
                        primary?.invoke()
                        continue
                    }
                    val act = when {
                        // Shift + right-click is the row's menu, whatever the right-click alone does.
                        press.buttons.isSecondaryPressed && press.keyboardModifiers.isShiftPressed -> null
                        press.buttons.isSecondaryPressed -> secondary
                        press.buttons.isPrimaryPressed -> primary
                        else -> null
                    } ?: continue
                    press.changes.forEach { it.consume() }
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                    act()
                }
            }
        }
    }

/**
 * The colour of ALL the text of a Claude Code log entry's row, the results' and the added elements' (user rule
 * 2026-10-31): a prompt, an answer and a reasoning chain each have theirs, so a timeline of the three reads at a glance.
 * Dark enough to read on the sheet and on the selection's greys. Null for every other kind: the text's own colours.
 */
internal fun logEntryColor(kind: SearchDomain.Kind): Color? =
    when (kind) {
        SearchDomain.Kind.ClaudePrompt -> Color(0xFF1A5FD0)
        SearchDomain.Kind.ClaudeAnswer -> Color(0xFF1E7E34)
        SearchDomain.Kind.ClaudeReasoning -> Color(0xFFB26A00)
        else -> null
    }

/** [menuOpen]: its menu is — the row keeps the look of one under the pointer, which is in the menu now ([hoverLook]). */
@Composable
internal fun resultRowModifier(selected: Boolean, inSelection: Boolean = false, menuOpen: Boolean = false): Modifier =
    Modifier
        .fillMaxWidth()
        // docs/general/window_row.md: *"A row can vary in height, from standard row height to higher."* A text too long for its
        // room wraps and its row grows (no text is cut, AGENTS.md), as a row carrying a control of several rows does.
        .heightIn(min = RESULT_ROW_HEIGHT)
        // Said to accessibility, and to the tests that read which rows show as selected.
        .semantics { this.selected = selected || inSelection }
        .then(selectionLook(selected, inSelection, menuOpen))
        .padding(horizontal = RESULT_ROW_PADDING)

/**
 * User rule 2026-11-25: the outline of a search section's row whose element is in the window's added elements — apart
 * from the selection's look ([selectionLook]), so a row can show both.
 */
@Composable
internal fun Modifier.addedOutline(): Modifier =
    this.semantics { this[AddedOutlined] = true }
        .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))

/**
 * The added elements' keys whose rows are outlined ([addedOutline]) — given by a search section to what it draws, so the
 * cells of a row's sub-tree are outlined as its rows are. Empty everywhere else.
 */
internal val LocalAddedOutlined = androidx.compose.runtime.compositionLocalOf<Set<String>> { emptySet() }

/** Said to the tests that read which rows show the added elements' outline ([addedOutline]). */
internal val AddedOutlined = androidx.compose.ui.semantics.SemanticsPropertyKey<Boolean>("AddedOutlined")

/** A result row's own padding, at each side of what it shows. */
internal val RESULT_ROW_PADDING: Dp = 6.dp

/** The gap between the sections of an element's row ([ItemResultRow], [ElementChildren]). */
internal val RESULT_ROW_GAP: Dp = 10.dp

/**
 * A selected row's look, whatever draws the row (a result's, a menu item's): the TASK TREE's selection, not a look of its
 * own — the cell's grey background, darker for the main selection ([taskCellOutline], the tree's one rule).
 */
internal fun selectionLook(selected: Boolean, inSelection: Boolean, menuOpen: Boolean = false): Modifier {
    val outline = taskCellOutline(isEditing = false, isMainSelection = selected, isInSelectionRange = inSelection)
    // User rule 2026-11-16: hovered and not selected, the very light grey ([hoverLook]).
    return Modifier.hoverLook(outline.fill, selected || inSelection, menuOpen).border(outline.borderWidth, outline.borderColor)
}

/** A menu item's key in the Search window's list (an [SearchDomain.ItemResult] of [SearchDomain.Kind.Option]), and back. */
internal fun menuListKey(item: String): String = SearchDomain.Kind.MenuItem.name + "/" + item

internal fun menuItemOf(listKey: String): String = listKey.removePrefix(SearchDomain.Kind.MenuItem.name + "/")

/**
 * A task row: the TASK TREE's own cell ([TaskRow]) — its task colour, its expand arrow, its title and Edit
 * Mode, its percentage, minimum time and categories, its selection grey, its right-click menu — with the
 * Search window's sections set into it: the kind before the arrow, the path box between the title and the
 * percentage, the "in no task tree" logo last. The differences from a tree cell are the window's:
 *  - **Edit Mode is stuck to Rename** — no mode selector — and commits [SchedulerIntent.RenameTask]: the row IS
 *    the task, it may have no cell at all, and renaming never touches its sub-tree;
 *  - **nothing is dragged**, and the multi-selection is the list's single row;
 *  - **expanding** shows the task's sub-tree under the row as the tree's own cells ([SearchSubtree]).
 */
/**
 * User rule 2026-11-22, a Search window's "Row layout" ([SearchDomain.Config.rowLayout]) as its task rows draw it: the
 * [parts], the one sideways [scroll] every row shares, the [minWidth] every row takes (the widest's), and where a row says
 * how wide its parts are ([onWidth], px).
 */
/**
 * User 2026-11-29 (*"Why only tasks?"*): **the window's "Row layout" for the rows that are no task** ([ItemResultRow]) -
 * each Search window provides its own, null where none is set, so a menu or pop-up opened from a row has its own.
 */
internal val LocalRowLayout = androidx.compose.runtime.compositionLocalOf<List<SearchDomain.RowPart>?> { null }

/** What a row part that is a text says of the row of a key ([SearchDomain.RowPart.Id], when given its category...). */
internal val LocalRowPartText = androidx.compose.runtime.compositionLocalOf<((String, SearchDomain.RowPart) -> String?)?> { null }

/**
 * User 2026-12-01: what draws a quota row's [SearchDomain.RowPart.Progression], by the quota's id - live, so not a text
 * ([LocalRowPartText] is read once per list); null where the layout has no such part.
 */
internal val LocalQuotaProgress = androidx.compose.runtime.compositionLocalOf<(@Composable (String) -> Unit)?> { null }

internal class RowLayout(
    val parts: List<SearchDomain.RowPart>,
    val scroll: androidx.compose.foundation.ScrollState,
    val minWidth: Dp,
    val onWidth: (Int) -> Unit,
)

/** Under the list, the room the rows' sideways bar takes ([RowLayout]). */
private val ROW_SCROLLBAR_ROOM = 10.dp

/** A path box's own room around its text: its padding, and its arrow when it lists several paths ([TaskPathBox]). */
private val PATH_BOX_CHROME = 28.dp

@Composable
private fun SearchTaskRow(
    state: SchedulerState,
    result: SearchDomain.TaskResult,
    /** A row of a [SearchPicker]: a click picks it, so it has no check box and opens no sub-tree. */
    picking: Boolean = false,
    query: String,
    selected: Boolean,
    /** Among the Ctrl/Shift-selected rows, without being the selected one: the tree's lighter selection grey. */
    inSelection: Boolean,
    editing: Boolean,
    editDraft: String,
    expanded: Boolean,
    showExpandedChildren: Boolean,
    /** False: the row opens on nothing and wears no arrow ([SearchDomain.Config.categoryTree]). */
    opens: Boolean = true,
    priorities: Map<TaskId, Double>,
    taskColor: Color?,
    minTimeEditing: Boolean,
    /** The cell menu for the path the right-click landed on — built on demand, never over a stale state. */
    actions: (path: List<String>?) -> TaskCellMenuActions,
    onSelect: () -> Unit,
    /** The row, selected, is left the only one ([rowOfSection]). */
    onAlone: () -> Unit = {},
    /** A press on the row with what was held — [ctrl], [shift], and whether it keeps a selection it lands in. */
    onClickRow: (ctrl: Boolean, shift: Boolean, keepIfSelected: Boolean) -> Unit,
    onBeginEdit: () -> Unit,
    onDraftChange: (String) -> Unit,
    /** Leaves Edit Mode, committing; the argument is the step the selection takes (Enter: +1, Shift+Enter: -1). */
    onEndEdit: (step: Int) -> Unit,
    /** Leaves Edit Mode, the draft abandoned (Escape in its rectangle). */
    onCancelEdit: () -> Unit = {},
    onToggleExpand: () -> Unit,
    onActivateMinTime: () -> Unit,
    onIntent: (SchedulerIntent) -> Unit,
    onSetWeightWindow: (CellListId?) -> Unit,
    onSetRelativeWindow: (CellId?) -> Unit,
    onOpenTaskEdit: (TaskId) -> Unit,
    onDeepCopyCell: (CellId) -> Unit,
    onGoToTaskTree: (TaskId) -> Unit,
    subtreeFocused: Boolean,
    onSubtreeFocus: (Boolean) -> Unit,
    /** The list's PINNED copy of this row ([pinnedListRow]): the head alone, its sub-tree is under the real one. */
    headOnly: Boolean = false,
    /** The list's kind section's width ([rememberKindSectionWidth]). */
    kindWidth: Dp = KIND_SECTION_WIDTH,
    /** The sub-tree cells' menu "add" / "add and remove the others" ([SearchSubtree]). */
    onAddTasks: ((taskIds: List<TaskId>, replacing: Boolean) -> Unit)? = null,
    /** The window Y of the list's top, and whether the sub-tree pins a row of its own there ([SearchSubtree]). */
    clipTop: (() -> Float?)? = null,
    onNestedPin: ((Boolean) -> Unit)? = null,
    scrollListBy: (suspend (Float) -> Unit)? = null,
    /** The list's walk going into the sub-tree ([SubtreeEnter]), null while it does not. */
    subtreeEnter: SubtreeEnter? = null,
    /** The sub-tree's walk going out of it, up (-1) to this row or down (+1) to the row under it. */
    onSubtreeWalkOut: ((step: Int) -> Unit)? = null,
    /** The window's "Row layout" ([SearchDomain.Config.rowLayout]), null for the default row. */
    layout: RowLayout? = null,
    /** User rule 2026-11-25: its task is in the window's added elements — this row is outlined, not its sub-tree. */
    outlined: Boolean = false,
) {
    androidx.compose.runtime.CompositionLocalProvider(LocalInCallerRow provides true) {
    val taskId = result.taskId
    val live = state.tasks[taskId]
    // Where the row's figures and gestures reach the tree: its first cell, when the live tree has one. Walked
    // when the tree changes, never per keystroke or per tick.
    val occurrence =
        remember(taskId, state.cells, state.lists, state.tasks) { SchedulerDomain.firstTaskOccurrence(state, taskId) }
    // A task cut from the tree and kept by the timeline: its sub-tree can be looked through, not modified. Never the
    // global root, which has no place of its own and holds the whole tree ([SchedulerDomain.hasLiveSubtree]).
    val readOnlySubtree = remember(taskId, state.cells, state.lists, state.tasks) { !SchedulerDomain.hasLiveSubtree(state, taskId) }
    val childListId = live?.childListId
    val refusalHolder = remember(taskId) { RefusalHolder(Any(), taskId.value) }
    val hasChildren = opens && !picking && childListId?.let { state.lists[it]?.cellIds?.isNotEmpty() } == true
    val menu = remember(taskId, result.shownPath, state.cells, state.lists, state.tasks) { actions(result.shownPath.takeIf { it.isNotEmpty() }) }
    // The title column is this row's own text, clamped like the tree's (a row has no sub-list to line up with).
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val bodyStyle = MaterialTheme.typography.bodyMedium
    val shownTitle = if (editing) editDraft else result.title
    val titlePx = if (shownTitle.isEmpty()) 0 else textMeasurer.measure(shownTitle, bodyStyle).size.width
    val columnWidth = with(density) { titlePx.toDp() }.coerceIn(PRIORITY_COLUMN_MIN, PRIORITY_COLUMN_MAX)
    val columnPx = with(density) { columnWidth.toPx() }
    // The query's hits in the title, shaded behind each hit.
    val match = LocalSearchMatch.current
    val hits = remember(result.title, query, match) { SearchDomain.matchRanges(result.title, query, match) }
    // "Row layout": the row's share of its parent, read off the cell the row's figures reach — the relative-priority
    // window's own number ([RelativePriorityDomain.cellShare]).
    val relativeLabel =
        if (layout?.parts?.contains(SearchDomain.RowPart.RelativePriority) == true) {
            remember(occurrence, state.cells, state.lists, state.tasks) {
                occurrence?.let { formatPriorityPercent(org.example.project.scheduler.domain.RelativePriorityDomain.cellShare(state, it.cellId)) }
            }
        } else {
            null
        }
    // "Row layout": the path box as wide as its text, the rows scrolling sideways rather than squeezing it.
    val pathWidth =
        if (layout?.parts?.contains(SearchDomain.RowPart.Path) == true) {
            val label = if (result.shownPath.isEmpty()) "no path" else SearchDomain.pathLabel(result.shownPath)
            val labelStyle = MaterialTheme.typography.labelMedium
            with(density) { textMeasurer.measure(label, labelStyle).size.width.toDp() } + PATH_BOX_CHROME
        } else {
            0.dp
        }

    Column(Modifier.fillMaxWidth()) {
        var pathMenuOpen by remember { mutableStateOf(false) }
        Box(
            (if (layout != null) Modifier.fillMaxWidth().horizontalScroll(layout.scroll) else Modifier)
                .callerRow(0, resultKey(result), selected || inSelection, onAlone),
        ) {
        // The cell IS the row: it takes the list's row height itself (no slot around it, whose bare band
        // above and below showed as a white gap between two task rows). Its minimum time and categories are only as
        // wide as what they show ([LocalTightRowColumns]): the path has what they leave. The sub-tree under it is
        // the tree's, columns and all.
        androidx.compose.runtime.CompositionLocalProvider(LocalTightRowColumns provides true) {
        // docs/general/window_row.md § user edit errors: red while it is P of a change made from the first level of its sub-tree.
        ProblemFrame(if (headOnly) null else LocalEditRefusals.current?.problemOf(refusalHolder.rowId, refusalHolder.surface)) {
        TaskRow(
            minHeight = RESULT_ROW_HEIGHT,
            depth = 0,
            // A task no live cell holds is still a row: its id stands in for the cell the tree would key on.
            cellId = occurrence?.cellId ?: CellId("search-row/" + taskId.value),
            renderVia = null,
            displayTitle = shownTitle,
            isMainSelection = selected,
            isInSelectionRange = inSelection,
            menuOpen = pathMenuOpen,
            selectable = true,
            isEditing = editing,
            hasChildren = hasChildren,
            expanded = expanded,
            moveDropBefore = false,
            moveDropAfter = false,
            canMoveFromCell = false,
            isBeingMoved = false,
            priorityLabel = formatPriorityPercent(priorities[taskId] ?: 0.0),
            priorityColumnWidth = columnWidth,
            taskColor = taskColor,
            searchRanges = if (editing) emptyList() else hits,
            textOverflow = layout == null && titlePx > columnPx,
            minMinutes = live?.minimumMinutes ?: 0,
            minTimeEditing = minTimeEditing && live != null,
            cellMenu = menu,
            addedOutlined = outlined,
            onTogglePriorityWeights = {
                occurrence?.let { occ -> state.cells[occ.cellId]?.parentListId?.let(onSetWeightWindow) }
            },
            onOpenRelativePriority = { occurrence?.let { onSetRelativeWindow(it.cellId) } },
            onSetMinTime = { minutes -> onIntent(SchedulerIntent.SetTaskMinimumTime(taskId, minutes)) },
            inputFields = {
                TaskInputFields(live?.inputValues.orEmpty()) { name, value ->
                    onIntent(SchedulerIntent.SetTaskInput(listOf(taskId), name, value))
                }
            },
            onActivateMinTime = { if (live != null) onActivateMinTime() },
            // The cell's own reading of the press: Ctrl / Shift as held; a plain click's first press keeps a selection it
            // lands in, and its resolution a moment later (forceClear) collapses it.
            onClick = { _, ctrl, shift, forceClear -> onClickRow(ctrl, shift, !forceClear) },
            onDragSelect = { _, _ -> },
            moveDragActive = false,
            resolveRowAt = { null },
            onRowBounds = { _, _, _ -> },
            onMoveDragStart = {},
            onMoveDropHover = { _, _, _ -> },
            onMoveDragEnd = {},
            // PRD §4: a double-click on the title opens Edit Mode — renaming, always.
            onDoubleClick = {
                onSelect()
                onBeginEdit()
            },
            onTextChange = onDraftChange,
            onExitEdit = { nav ->
                onEndEdit(
                    when (nav) {
                        EditExitNavigation.Down -> 1
                        EditExitNavigation.Up -> -1
                        else -> 0
                    },
                )
            },
            onToggleExpand = { if (hasChildren) onToggleExpand() },
            // Stuck to Rename: no mode selector, no id menu.
            editMenus = null,
            // Anomaly 2026-11-11: in Edit Mode the row shows the tree cell's rectangle, its Search window ([RowRename]).
            editPopup =
                if (editing && !picking && !headOnly) {
                    { refocusField, anchor, region ->
                        PublishCellEditPopup(
                            CellEditPopupRequest(
                                state = state,
                                namingSource = state,
                                cellId = null,
                                onIntent = onIntent,
                                refocusField = refocusField,
                                anchor = anchor,
                                region = region,
                                rename = RowRename(editDraft, onDraftChange, onCancelEdit),
                            ),
                        )
                    }
                } else {
                    null
                },
            rowLeading = { KindSection(result.kind, kindWidth) },
            // The title prevails; the path box is squeezed to a thin box behind a long one, never dropped.
            afterTitle = {
                Box((if (layout != null) Modifier.width(pathWidth + 8.dp) else Modifier.fillMaxWidth()).height(24.dp).padding(start = 8.dp)) {
                    TaskPathBox(result, actions = actions, onMenu = { pathMenuOpen = it })
                }
            },
            afterTitleMinWidth = MIN_PATH_BOX_WIDTH + 8.dp,
            rowTrailing = { if (!result.inTaskTree) Box(Modifier.padding(start = 6.dp)) { NotInTreeLogo() } },
            parts = layout?.parts,
            partText = LocalRowPartText.current?.let { said -> { part -> said(SearchDomain.taskKey(taskId), part) } },
            relativePriorityLabel = relativeLabel,
            minRowWidth = layout?.minWidth ?: 0.dp,
            onPartsWidth = layout?.onWidth,
        )
        }
        }
        }
        if (expanded && showExpandedChildren && hasChildren && !headOnly) androidx.compose.runtime.CompositionLocalProvider(LocalRefusalHolder provides refusalHolder) {
            SearchSubtree(
                state = state,
                listId = childListId,
                readOnly = readOnlySubtree,
                priorities = priorities,
                focused = subtreeFocused,
                onFocus = onSubtreeFocus,
                onIntent = onIntent,
                onSetWeightWindow = onSetWeightWindow,
                onSetRelativeWindow = onSetRelativeWindow,
                onOpenTaskEdit = onOpenTaskEdit,
                onDeepCopyCell = onDeepCopyCell,
                onGoToTaskTree = onGoToTaskTree,
                onAddTasks = onAddTasks,
                clipTop = clipTop,
                onNestedPin = onNestedPin,
                scrollListBy = scrollListBy,
                underRow = true,
                onWalkPastEdge = onSubtreeWalkOut,
                enter = subtreeEnter,
            )
        }
    }
    }
}


/**
 * An expanded task row's sub-tree: the TASK TREE's own view ([TaskTreeView]) over the live tree re-rooted at
 * the task's sub-list, with the Search window's own expansion, selection and edit session
 * ([projectSearchSubtree]) — so its cells are real cells, edited and selected as in the tree. Bounded in height:
 * it scrolls inside the list rather than stretching it. [readOnly] for a task cut from the tree: looked
 * through, never modified (the reducer refuses it — [SchedulerIntent.InSearchSubtree]).
 */
@Composable
private fun SearchSubtree(
    state: SchedulerState,
    listId: CellListId,
    readOnly: Boolean,
    priorities: Map<TaskId, Double>,
    focused: Boolean,
    onFocus: (Boolean) -> Unit,
    onIntent: (SchedulerIntent) -> Unit,
    onSetWeightWindow: (CellListId?) -> Unit,
    onSetRelativeWindow: (CellId?) -> Unit,
    onOpenTaskEdit: (TaskId) -> Unit,
    onDeepCopyCell: (CellId) -> Unit,
    onGoToTaskTree: (TaskId) -> Unit,
    /** User rule 2026-10-07: the cells' menu offers "add" and "add and remove the others", as a result row's does. */
    onAddTasks: ((taskIds: List<TaskId>, replacing: Boolean) -> Unit)? = null,
    /** The window Y of the top of the list this sub-tree scrolls in — where its pinned parent row is drawn from. */
    clipTop: (() -> Float?)? = null,
    /** Whether this sub-tree is pinning a parent row of its own: the list then pins nothing over it. */
    onNestedPin: ((Boolean) -> Unit)? = null,
    /** Scrolls the list (pixels, negative = up): a pinned copy pressed brings its real row back, as in the tree. */
    scrollListBy: (suspend (Float) -> Unit)? = null,
    /**
     * Whether this sub-tree hangs under a ROW of its own (a result row, an id row): its first level is then drawn one
     * level deep, as a tree cell's children are — ONE step in from the row ([NESTING_STEP]), its line in the gutter left
     * of them (anomaly 2026-11-19, [TaskTreeView]'s `baseDepth`). Not under the row's arrow, which stands after the kind
     * section: lined up there the children stood a whole kind section further right ("the children are too much to the
     * right"). False under no row of its own (an open action's "Children", whose content box stands a level in already).
     */
    underRow: Boolean = false,
    /** ↑ on its first row, ↓ on its last: the list's walk goes on from the row it hangs under ([TaskTreeView]). */
    onWalkPastEdge: ((step: Int) -> Unit)? = null,
    /** ← on a first-level row: the row it hangs under ([TaskTreeView]); by default where ↑ goes past the first row. */
    onWalkToHolder: (() -> Unit)? = onWalkPastEdge?.let { walk -> { walk(-1) } },
    /** The list's walk coming in: its first cell selected (from above) or its last (from below), and the keyboard. */
    enter: SubtreeEnter? = null,
) {
    // The window this sub-tree is drawn in: whose open cells it shows and opens (anomaly 2026-11-19).
    val window = subtreeWindowKey()
    // The section it is drawn in: its cells are selected in it alone (docs/general/window_row.md § Row selection).
    val section = LocalSectionSelection.current
    val sectionKey = selectionSectionKey()
    val projected =
        remember(
            state.cells, state.lists, state.tasks, state.searchExpanded, state.searchSelections[sectionKey], state.searchEditSession, listId, window,
            sectionKey, state.elementCategories, state.categorySubLists, state.graphRules, state.elementLinks, state.categoryPriorities,
        ) { state.projectSearchSubtree(listId, window, sectionKey) }
    val treeFocus = remember { FocusRequester() }
    if (enter != null) {
        LaunchedEffect(enter) {
            val order = SchedulerDomain.selectableVisibleOrder(projected)
            val target = if (enter.step > 0) order.firstOrNull() else order.lastOrNull()
            if (target != null) onIntent(SchedulerIntent.InSearchSubtree(SchedulerIntent.RevealCell(target), listId, readOnly, window, sectionKey))
            withFrameNanos { }
            runCatching { treeFocus.requestFocus() }
        }
    }
    // User 2026-12-01: a row's percentage opens its sub-list's weights in a pop-up stuck to it ([WeightsPopup]).
    val weightsPopups = rememberAccountWeightsPopups(state, onIntent)
    androidx.compose.runtime.CompositionLocalProvider(LocalWeightsPopup provides weightsPopups) {
        TaskTreeView(
            state = projected,
            focusRequester = treeFocus,
            priorities = priorities,
            onIntent = { intent ->
                when (intent) {
                    // App-wide: the history stacks and the window focus are no tree's.
                    is SchedulerIntent.Undo, is SchedulerIntent.Redo,
                    is SchedulerIntent.UndoAll, is SchedulerIntent.RedoAll,
                    is SchedulerIntent.UndoSelection, is SchedulerIntent.RedoSelection,
                    is SchedulerIntent.UndoPosition, is SchedulerIntent.RedoPosition,
                    is SchedulerIntent.UndoFocus, is SchedulerIntent.RedoFocus,
                    is SchedulerIntent.FocusWindow,
                    -> onIntent(intent)
                    else -> {
                        if (intent.selectsPressedCell()) section?.took = true
                        onIntent(SchedulerIntent.InSearchSubtree(intent, listId, readOnly, window, sectionKey))
                    }
                }
            },
            keyboardActive = focused,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = SUBTREE_MAX_HEIGHT)
                // Under no row of its own, just right of the line the content box draws under the action's arrow, as a cell's
                // children stand right of theirs.
                .padding(start = if (underRow) 0.dp else 2.dp)
                .onFocusChanged { onFocus(it.hasFocus) },
            onSetWeightWindow = onSetWeightWindow,
            onSetRelativeWindow = onSetRelativeWindow,
            onSetEditTask = { it?.let(onOpenTaskEdit) },
            onSetDeepCopyCell = { it?.let(onDeepCopyCell) },
            onGoToTaskTree = onGoToTaskTree,
            onAddTasks = onAddTasks,
            clipTopWindowY = clipTop,
            onPinnedParent = onNestedPin,
            scrollOuterBy = scrollListBy,
            outerBandPx = with(LocalDensity.current) { RESULT_ROW_HEIGHT.toPx() },
            refocusWindow = null,
            // A task is the same colour here, in the tree and on the calendar, and a Change Task row is named from
            // the tree — both read off the LIVE state, not off the sub-tree this row re-roots it at.
            colorSource = state,
            namingSource = state,
            baseDepth = if (underRow) 1 else 0,
            rowsOfTask = remember(state.lists, state.cells, listId) { SchedulerDomain.parentTaskIdOfList(state, listId) },
            onWalkPastEdge = onWalkPastEdge,
            onWalkToHolder = onWalkToHolder,
        )
    }
}

/**
 * Anomaly 2026-11-19: **the walk through the trees an open row's content draws** (the actions section's "Children": one
 * tree per task it acts on), in their order. Up on a tree's first cell goes to the tree before it, or to the row, its
 * parent; down on its last, to the next tree or to the row under ([out]). The list enters it from above at its first tree
 * and from below at its last ([enterAt]).
 */
internal class RowContentWalk {
    var out: (step: Int) -> Unit = {}
    val trees = androidx.compose.runtime.mutableStateListOf<Any>()
    var enter: Pair<Any, SubtreeEnter>? by mutableStateOf(null)
    private var tick = 0

    /** Into the first tree ([step] 1) or the last (-1); false where there is none. */
    fun enterAt(step: Int): Boolean {
        val key = (if (step > 0) trees.firstOrNull() else trees.lastOrNull()) ?: return false
        enter = key to SubtreeEnter(step, ++tick)
        return true
    }

    fun outOf(key: Any, step: Int) {
        val at = trees.indexOf(key)
        val next = at + step
        if (at >= 0 && next in trees.indices) enter = trees[next] to SubtreeEnter(step, ++tick) else out(step)
    }
}

/** The walk of the row whose content is being drawn ([RowContentWalk]); null outside one. */
internal val LocalRowContentWalk = androidx.compose.runtime.compositionLocalOf<RowContentWalk?> { null }

/** The list's walk going into a row's sub-tree: from above ([step] 1, its first cell) or below (-1, its last); [tick] repeats it. */
internal data class SubtreeEnter(val step: Int, val tick: Int)

/** The most an expanded row's sub-tree takes of the list before it scrolls inside itself. */
private val SUBTREE_MAX_HEIGHT: Dp = 320.dp

/**
 * The path, in its rectangle — with the arrow that lists every path when the task has several. A right-click on
 * the box, or on one line of the list, opens the cell menu for THAT path ([actions]): its own gesture and its
 * own menu, so "go to task tree" there goes to that path's cell.
 */
@Composable
private fun TaskPathBox(
    result: SearchDomain.TaskResult,
    /** The cell menu of a right-clicked path; null for a box with no menu (an id suggestion list's row). */
    actions: ((path: List<String>?) -> TaskCellMenuActions)?,
    /** Told as that menu opens and closes. */
    onMenu: (Boolean) -> Unit = {},
    /** Whether a task with several paths offers the arrow that lists them all; an id row shows its first only. */
    listsPaths: Boolean = true,
) {
    var listOpen by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<TaskCellMenuActions?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    val latestOnMenu by rememberUpdatedState(onMenu)
    LaunchedEffect(menuOpen) { latestOnMenu(menuOpen) }
    val onOpenMenu: (List<String>?) -> Unit = { path ->
        menu = actions?.invoke(path)
        menuOpen = menu != null
    }
    menu?.let { shown ->
        // User rule 2026-11-12: the menu is a Search window of its entries.
        ActionMenu("TaskPathBox",
            open = menuOpen,
            onDismiss = { menuOpen = false },
            actions = org.example.project.scheduler.ui.taskCellMenuActions(shown),
            atPointer = LocalRowMenusAtPointer.current,
        )
    }
    Row(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(4.dp))
            .border(1.dp, onTaskCell(MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(4.dp))
            .then(
                contextMenuModifier(enabled = actions != null, key = result.taskId to "path") {
                    onOpenMenu(result.shownPath.takeIf { it.isNotEmpty() })
                },
            )
            .padding(start = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (result.shownPath.isEmpty()) "no path" else SearchDomain.pathLabel(result.shownPath),
            style = MaterialTheme.typography.labelMedium,
            fontStyle = if (result.shownPath.isEmpty()) FontStyle.Italic else FontStyle.Normal,
            color = onTaskCell(MaterialTheme.colorScheme.onSurfaceVariant),
            modifier = Modifier.weight(1f),
        )
        if (result.hasSeveralPaths && listsPaths) {
            val popupOpener = rememberPopupOpener()
            Box { OpenedBy(popupOpener) {
                Text(
                    text = if (listOpen) "▴" else "▾",
                    style = MaterialTheme.typography.labelMedium,
                    color = onTaskCell(MaterialTheme.colorScheme.onSurfaceVariant),
                    modifier = Modifier
                        .fillMaxHeight()
                        .menuToggleClickable(listOpen, popupOpener) { listOpen = it }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
                // User rule 2026-11-12: the menu is a Search window of its entries.
                // The task's paths, each a row: a click — or a right-click — opens the row's menu for THAT path's occurrence (one menu
                // at a time: this list closes).
                ActionMenu("TaskPathBox#2",
                    open = listOpen,
                    onDismiss = { listOpen = false },
                    actions = result.paths.map { path -> MenuAction(SearchDomain.pathLabel(path), id = "paths") { onOpenMenu(path) } },
                )
            }}
        } else {
            Box(Modifier.width(6.dp))
        }
    }
}

/**
 * User rule 2026-10-03: **a task row of an id suggestion list** (the identity menu of every edit-mode menu that names
 * a task — a tree cell's, the weight table's, the calendar's, the task picker's, the Search window's naming fields) is
 * the Search window's own task result row — the tree's [TaskRow] with the same [TaskPathBox] and the same
 * [SearchSubtree] — configured down to three sections: the **expansion arrow**, the **title** and the **path**. The
 * arrow opens the task's sub-tree under the row, read-only; a click anywhere else is the PICK ([EditMenuItem.onClick]):
 * no Edit Mode, no list of the other paths, no percentage, minimum time, categories, check box or kind. A right-click
 * keeps the id row's own "go to task" ([EditMenuItem.actions]).
 *
 * [allPaths] is [SearchDomain.allPathsInAnyTree], measured once per change of the trees by the caller
 * ([LocalTaskIdentityRow]'s provider), never per row.
 */
@Composable
internal fun TaskIdentityRow(
    state: SchedulerState,
    allPaths: Map<TaskId, List<List<String>>>,
    item: EditMenuItem,
    onIntent: (SchedulerIntent) -> Unit,
    /** The row menu's "deep copy" of a cell (the app's deep-copy window). */
    onDeepCopyCell: (CellId) -> Unit = {},
) {
    val taskId = item.taskId ?: return
    val task = state.tasks[taskId]
    val title = task?.title?.takeIf { it.isNotBlank() } ?: item.label
    // The row's own path when it stands for one place of the task (a task cell picker), else the task's first.
    val paths = item.taskPath?.let { listOf(it) } ?: allPaths[taskId].orEmpty().take(1)
    // In a tree as every task row says it ([SearchDomain.isInTaskTree]): the global root is, with no path above it.
    val result = SearchDomain.TaskResult(taskId, title, paths, inTaskTree = SearchDomain.isInTaskTree(taskId, allPaths))
    // One task id may be listed several times, once per path: the row's own state is keyed on both.
    val rowKey = taskId.value + "@" + item.taskPath?.joinToString("/").orEmpty()
    val childListId = task?.childListId
    val hasChildren = childListId?.let { state.lists[it]?.cellIds?.isNotEmpty() } == true
    var expanded by remember(rowKey) { mutableStateOf(false) }
    // Its sub-tree holds the keyboard as every row's does once it is pressed into (anomaly 2026-11-19: it never did, so
    // its arrows walked nothing).
    var subtreeFocused by remember(rowKey) { mutableStateOf(false) }
    var menuOpen by remember(rowKey) { mutableStateOf(false) }
    val pick by rememberUpdatedState(item.onClick)
    // BOUNDED in width, whatever the parent offers. A tree cell's edit menus sit in a tree that scrolls sideways, so
    // they are measured with NO maximum width; the row shares its free width between the title and the path box, and
    // an unbounded one is the "Can't represent a width of 2147483563 … in Constraints" crash (anomaly 2026-10-03,
    // typing in a cell and picking from its menus). A narrower parent (a drop-down) still wins.
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().then(contextMenuModifier(true, key = rowKey) { menuOpen = true })) {
            TaskRow(
                depth = 0,
                cellId = CellId("identity-row/$rowKey"),
                renderVia = null,
                displayTitle = title,
                isMainSelection = item.selected,
                isInSelectionRange = false,
                selectable = true,
                isEditing = false,
                hasChildren = hasChildren,
                expanded = expanded,
                moveDropBefore = false,
                moveDropAfter = false,
                canMoveFromCell = false,
                isBeingMoved = false,
                priorityLabel = null,
                priorityColumnWidth = PRIORITY_COLUMN_MIN,
                taskColor = item.taskColor,
                searchRanges = emptyList(),
                textOverflow = false,
                minMinutes = 0,
                minTimeEditing = false,
                cellMenu = null,
                onTogglePriorityWeights = {},
                onOpenRelativePriority = {},
                onSetMinTime = {},
                onActivateMinTime = {},
                // One click anywhere but the arrow selects the task id: the pick — on the PRESS only. The row reports a
                // plain click twice (the press, then its resolution with `forceClear`), and a pick must happen once.
                onClick = { _, _, _, forceClear -> if (!forceClear) pick() },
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
                onToggleExpand = { if (hasChildren) expanded = !expanded },
                editMenus = null,
                showMinTime = false,
                afterTitle = {
                    Box(Modifier.fillMaxWidth().height(24.dp).padding(start = 8.dp)) {
                        TaskPathBox(result, actions = null, listsPaths = false)
                    }
                },
                afterTitleMinWidth = MIN_PATH_BOX_WIDTH + 8.dp,
            )
            // User rule 2026-11-25: the one row menu ([org.example.project.scheduler.ui.taskCellMenuActions]), built on demand.
            if (menuOpen) {
                val latest = state
                val occurrence = SchedulerDomain.firstTaskOccurrence(latest, taskId)
                val shownPath = paths.firstOrNull()
                val cellsKey = subtreeWindowKey()
                val closeCells = { level: Int ->
                    val open = latest.searchExpanded[cellsKey].orEmpty()
                    val under = childListId?.let { SchedulerDomain.cellsUnder(latest, it, fromLevel = level) }.orEmpty()
                    if (open.any { it in under }) onIntent(SchedulerIntent.SetSearchExpanded(cellsKey, open - under))
                }
                ActionMenu("TaskIdentityRow",
                    open = menuOpen,
                    onDismiss = { menuOpen = false },
                    actions = org.example.project.scheduler.ui.taskCellMenuActions(
                        TaskCellMenuActions(
                            onStartNow = if (SchedulerDomain.isPlaceableTask(latest, taskId)) {
                                { onIntent(SchedulerIntent.ForceTaskStart(taskId)) }
                            } else null,
                            onEdit = null,
                            onCopyId = { writeSystemClipboardText(SearchDomain.copiedId(SearchDomain.taskKey(taskId))) },
                            onCopyPath = {
                                writeSystemClipboardText(SearchDomain.pathLabel(shownPath.orEmpty() + SearchDomain.pathSegment(latest.tasks[taskId]?.title, taskId.value)))
                            },
                            onDeepCopy = occurrence?.let { { onDeepCopyCell(it.cellId) } },
                            // User 2026-11-27: a task no live cell holds copies itself.
                            self = { SubRowSpec(taskId.value, latest.tasks[taskId]?.title ?: taskId.value, ids = listOf(SearchDomain.taskKey(taskId))) },
                            onCollapse = if (hasChildren) { level ->
                                closeCells(level)
                                if (SearchDomain.collapses(0, level)) expanded = false
                            } else null,
                        ),
                    ),
                )
            }
        }
        if (expanded && hasChildren && childListId != null) {
            SearchSubtree(
                state = state,
                listId = childListId,
                // Looked through, never modified: the row only names the task.
                readOnly = true,
                // One step in from the row (anomaly 2026-11-19).
                underRow = true,
                priorities = emptyMap(),
                focused = subtreeFocused,
                onFocus = { subtreeFocused = it },
                onIntent = onIntent,
                onSetWeightWindow = {},
                onSetRelativeWindow = {},
                onOpenTaskEdit = {},
                onDeepCopyCell = {},
                onGoToTaskTree = {},
            )
        }
    }
}

/** The "in no task tree" logo: a crossed circle, which explains itself on hover. */
@Composable
private fun NotInTreeLogo() {
    InfoHint(text = NOT_IN_TREE_HINT) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .border(1.dp, onTaskCell(MaterialTheme.colorScheme.outline), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "⊘",
                style = MaterialTheme.typography.labelMedium,
                color = onTaskCell(MaterialTheme.colorScheme.outline),
            )
        }
    }
}

@Composable
internal fun ItemResultRow(
    /** The list's kind section's width ([rememberKindSectionWidth]). */
    kindWidth: Dp,
    /** User rule 2026-11-25: its element is in the window's added elements — this row outlined, never what it opens. */
    outlined: Boolean = false,
    item: SearchDomain.ItemResult,
    /** The titles of the categories it carries (user rule 2026-11-02). */
    categories: List<String>,
    /** Whether what stands under it is shown, and its arrow's press. */
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    /** What the Search window's bar holds: highlighted in the row's texts ([searchHighlighted]). */
    query: String,
    selected: Boolean,
    /** Among the Ctrl/Shift-selected rows, without being the selected one: the thin outline. */
    inSelection: Boolean,
    onSelect: () -> Unit,
    /** The row, selected, is left the only one ([rowOfSection]). */
    onAlone: () -> Unit = {},
    /** What the row's own window is — the menu's "open in …" entries and a "creation" row's right-click. */
    onOpen: () -> Unit,
    /** A double-click on the row: it adds the element (or makes it, for a "creation" row). */
    onDoubleClick: () -> Unit,
    /** The menu's "add": the rows it acts on — every selected one where this is among them, else this one — into the window's added elements. */
    onAdd: () -> Unit,
    /** The menu's "add and remove the others": [onAdd], the added elements emptied first. */
    onAddReplacing: () -> Unit,
    /** The timer's live countdown and controls, rendered in the same compact row as timer action runs. */
    timerRun: (@Composable () -> Unit)? = null,
    /** A drop-down's option with a check box: whether it is ticked ([SearchOptions.checked]); null: no box. */
    checkBox: Boolean? = null,
    /** User 2026-12-16 ([SearchDomain.Config.checkBoxes]): what pressing [checkBox] does; null: the row's press decides. */
    onCheckBox: (() -> Unit)? = null,
    /** Drawn before the name: a drop-down's own mark of an option (a period drawing's swatch). */
    leading: (@Composable () -> Unit)? = null,
    /** False for a drop-down's option: its right-click is its own ([SearchOptions.onSolo]), no menu. */
    hasMenu: Boolean = true,
    /** What the menu holds in place of "add" and "add and remove the others" (the added elements list); null: those two. */
    menuActions: List<MenuAction>? = null,
    /** User rule 2026-11-25: the entries every row's menu has ([taskCellMenuActions]); null, each greyed. */
    rowMenu: RowMenuCommon? = null,
    /** A drop-down's option: what its right-click does, on the RELEASE ([pickOnSecondaryRelease]). */
    onSecondaryRelease: (() -> Unit)? = null,
    /** A drop-down option's click, taken on the release ([pickOnRelease]); null: the row's press selects it. */
    onPrimaryRelease: (() -> Unit)? = null,
    /** False: greyed, a menu entry that can do nothing now. */
    enabled: Boolean = true,
    /** How many levels in the row stands: an action under its group in the actions section ([NESTING_STEP]). */
    depth: Int = 0,
    /** User rule 2026-11-26: what is wrong with what the row holds: drawn red, said, why in its info bubble ([RowProblem]). */
    problem: RowProblem? = null,
    /** User 2026-12-09: the names its title lists, drawn on ONE line ([NamesOnOneLine]); null: its name as it is. */
    fittedNames: List<String>? = null,
    /**
     * User 2026-11-26 (*"Put the contexts selector field after 'context', instead of having to expand"*): a control drawn on
     * the row after its name, taking the rest of its width — a row that is its field has no arrow.
     */
    trailing: (@Composable () -> Unit)? = null,
    /** False: no arrow (a row whose control is on it, [trailing], opens nothing). */
    showArrow: Boolean = true,
    /**
     * True: [trailing] takes the rest of the row (a context field). False: its own width, the name the rest — a menu entry's
     * small control (anomaly 2026-11-26: *"I don't see the input field at the right of 'collapse'"*: sharing the 290 dp menu
     * row by weight with the texts, the field was left no width).
     */
    trailingFills: Boolean = true,
    /**
     * User 2026-11-27 (*"why are those rows not looking the same as the rows in the search result list"*): the name's own
     * column, so the controls of a list of rows that carry one ([trailing]) line up — the ▾ tree's configurations. Null: the
     * name takes what it needs.
     */
    nameWidth: Dp? = null,
    /** Drawn small above the name: where the element stands, shown away from it (the ▾ tree's "Recent", flat list). */
    namePath: String? = null,
    /** False: no kind section — its list is of one kind its owner names (the ▾ tree's search configurations). */
    kindShown: Boolean = true,
    /** False: no line of its own — [under] is all the row draws ([SearchDomain.SubRow.body]). */
    showLine: Boolean = true,
    /**
     * Anomaly 2026-12-10 (*"Under the row 'v Open or remove from the list', there is something that is not a row … Everything
     * must be in rows"*): what the row holds under its line — a window's fields, a body row's controls. Drawn INSIDE the row (docs/general/window_row.md:
     * *"A row can vary in height, from standard row height to higher"*), so a press between its controls is the row's.
     */
    under: (@Composable () -> Unit)? = null,
) {
    androidx.compose.runtime.CompositionLocalProvider(LocalInCallerRow provides true) {
    var menuOpen by remember { mutableStateOf(false) }
    // Where the row and its control are laid out: a press on the control is the control's ([pickOnRelease]'s skip).
    val rowCoords = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    val trailingCoords = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    // User 2026-12-16: a red row's fix buttons are pressed as a control is, never as the row.
    val problemCoords = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    // So is what it holds under its line, a window's fields and buttons ([WindowRows]): what none of them takes is the row's.
    val underCoords = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    val workplaceRuns = LocalWorkplaceRuns.current
    // The gestures are keyed by the row and started once: they call the handlers of the LATEST composition.
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnDoubleClick by rememberUpdatedState(onDoubleClick)
    // User 2026-12-13: what a row's arrow opens is rows under it, never controls in the row itself — every scene test fails on
    // one that does ([UiContract]).
    if (under != null && showLine && showArrow && item.kind != SearchDomain.Kind.Creation && !SearchDomain.isPickedRow(item.kind)) {
        UiContract.report("row \"${item.name}\" has an arrow and draws what it opens inside itself, not in a row under it")
    }
    // User 2026-12-09: a red row explains itself in an info bubble, wherever the pointer rests on it.
    InfoHint(text = problem?.info) {
    Box(
        // User rule 2026-11-15: a row under an open one has its RECTANGLE moved right, not only what is in it —
        // the indent stands outside the row's background and selection outline, as a task cell's does.
        // Anomaly 2026-11-19: the guide-lines of the levels it hangs from, as a tree cell has ([nestingGuideLines]).
        modifier = Modifier.nestingGuideLines(depth, NESTING_STEP, itemArrowCenter(item.kind, kindWidth))
            .padding(start = NESTING_STEP * depth).callerRow(depth, resultKey(item), selected || inSelection, onAlone)
            .then(resultRowModifier(selected, inSelection, menuOpen))
            .then(if (outlined) Modifier.addedOutline() else Modifier)
            .redRow(problem)
            // A red row that can do nothing is red, not greyed: what it says is to be read.
            .then(if (enabled || problem != null) Modifier else Modifier.alpha(0.38f))
            .then(
                if (onPrimaryRelease == null && onSecondaryRelease == null) Modifier
                else Modifier.onPlaced { rowCoords[0] = it }.pickOnRelease(item.id, onPrimaryRelease, onSecondaryRelease) { at ->
                    val row = rowCoords[0]
                    val fixes = problemCoords[0]?.takeIf { problem?.fixes?.isNotEmpty() == true }
                    row != null && row.isAttached &&
                        listOfNotNull(trailingCoords[0], fixes, underCoords[0]).any { it.isAttached && row.localBoundingBoxOf(it).contains(at) }
                },
            )
            .resultRowGestures(
                key = item.kind.name + "/" + item.id,
                onSelect = { currentOnSelect() },
                onOpen = { currentOnDoubleClick() },
                // Every row's right-click opens its menu — a "creation" row's too (anomaly 2026-10-03: it made its
                // element straight away, so the row could not be ADDED, which is how a default configuration is edited).
                onOpenMenu = { if (hasMenu) menuOpen = true },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Column(Modifier.fillMaxWidth()) {
        if (showLine) Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RESULT_ROW_GAP),
        ) {
            // User 2026-11-29 (*"Why only tasks?"*): the window's "Row layout" is every row's - the parts this row has, in its
            // order ([LocalRowLayout]); none set, the row as before.
            val layout = LocalRowLayout.current
            val partText = LocalRowPartText.current
            // A drop-down lists options alone, the actions section actions, a column of the ▾ tree search configurations:
            // no column saying so on each row ([kindShown]).
            val kindPart: @Composable () -> Unit = {
                if (kindShown && !SearchDomain.isPickedRow(item.kind) && item.kind != SearchDomain.Kind.Action) KindSection(item.kind, kindWidth)
            }
            // User rule 2026-11-02: every element has its arrow. A "creation" row is a command, and an option a choice:
            // neither is an element.
            val arrowPart: @Composable () -> Unit = {
                if (showArrow && item.kind != SearchDomain.Kind.Creation && !SearchDomain.isPickedRow(item.kind)) SectionArrow(!expanded, onToggleExpand)
            }
            if (layout == null) {
                kindPart()
                arrowPart()
            }
            if (checkBox != null) Checkbox(checked = checkBox, onCheckedChange = onCheckBox?.let { toggle -> { _: Boolean -> toggle() } })
            leading?.invoke()
            if (layout != null) {
                val key = SearchDomain.keyOf(item)
                for (part in layout) {
                    val text: String? =
                        when (part) {
                            SearchDomain.RowPart.Kind -> { kindPart(); null }
                            SearchDomain.RowPart.Arrow -> { arrowPart(); null }
                            SearchDomain.RowPart.Title -> {
                                if (timerRun != null) {
                                    timerRun()
                                } else if (fittedNames != null) {
                                    NamesOnOneLine(fittedNames, MaterialTheme.typography.bodyMedium, Modifier.weight(1f, fill = false))
                                } else {
                                    // "Claude: 43 %" (user 2026-12-01): a quota's title says what the progression after it is of.
                                    val ofProgression =
                                        item.kind == SearchDomain.Kind.Quota &&
                                            layout.getOrNull(layout.indexOf(SearchDomain.RowPart.Title) + 1) == SearchDomain.RowPart.Progression
                                    Text(
                                        text = searchHighlighted(item.name + if (ofProgression) ":" else "", query),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = logEntryColor(item.kind) ?: Color.Unspecified,
                                    )
                                }
                                null
                            }
                            SearchDomain.RowPart.Progression -> {
                                if (item.kind == SearchDomain.Kind.Quota) LocalQuotaProgress.current?.invoke(item.id)
                                null
                            }
                            SearchDomain.RowPart.Detail -> SearchDomain.shownDetail(item) { workplaceRuns?.isRunning(it) == true }
                            SearchDomain.RowPart.Categories -> categories.joinToString(", ")
                            else -> if (part.tasksOnly) null else partText?.invoke(key, part)
                        }
                    if (!text.isNullOrEmpty()) {
                        Text(
                            text = searchHighlighted(text, query),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                }
                if (problem != null) ProblemText(problem, Modifier.weight(1f, fill = false).onPlaced { problemCoords[0] = it })
                if (trailing != null) {
                    // User 2026-12-10 (*"the hidden start button was squished … Even though there are lots of space at the right"*):
                    // weighted 1 beside a name weighted 1, a field took half the row whatever the name left — a run's line
                    // wrapped its buttons. It weighs [TRAILING_FILL_WEIGHT] names: a name still wraps in its share.
                    Box((if (trailingFills) Modifier.weight(TRAILING_FILL_WEIGHT) else Modifier).onPlaced { trailingCoords[0] = it }) { trailing() }
                }
            } else if (timerRun != null) {
                timerRun()
            } else {
                // User 2026-11-27: the element's description is its name's info bubble on every row that names it
                // ([SearchDomain.descriptionOf]) — the ▾ tree's rows had it, the result list's did not.
                InfoHint(
                    // A red row says why instead (one bubble at a time).
                    text = if (problem != null) null else SearchDomain.descriptionOf(item),
                    modifier = if (nameWidth != null) Modifier.width(nameWidth) else Modifier.weight(1f, fill = false),
                ) {
                    Column {
                        // The two lines set tight, so the row stays its one height.
                        if (namePath != null) {
                            Text(
                                text = searchHighlighted(namePath, query),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (fittedNames != null) NamesOnOneLine(fittedNames, MaterialTheme.typography.bodyMedium)
                        else Text(
                            text = searchHighlighted(item.name, query),
                            style = if (namePath == null) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyMedium.copy(lineHeight = 16.sp),
                            color = logEntryColor(item.kind) ?: Color.Unspecified,
                        )
                    }
                }
                // Anomaly 2026-11-20 (*"the field doesn't show anything in the pop-up window"*): measured first, unweighted,
                // a long detail took the whole of a narrow row and left the name no width at all. The two share it, each
                // wrapping in its half when both are long.
                // None: no empty text, whose gap would stand before the row's control.
                val detail = withCategories(SearchDomain.shownDetail(item) { workplaceRuns?.isRunning(it) == true }, categories)
                if (detail.isNotEmpty()) {
                    Text(
                        text = searchHighlighted(detail, query),
                        style = MaterialTheme.typography.labelSmall,
                        color = logEntryColor(item.kind) ?: MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                if (problem != null) ProblemText(problem, Modifier.weight(1f, fill = false).onPlaced { problemCoords[0] = it })
                if (trailing != null) {
                    // User 2026-12-10 (*"the hidden start button was squished … Even though there are lots of space at the right"*):
                    // weighted 1 beside a name weighted 1, a field took half the row whatever the name left — a run's line
                    // wrapped its buttons. It weighs [TRAILING_FILL_WEIGHT] names: a name still wraps in its share.
                    Box((if (trailingFills) Modifier.weight(TRAILING_FILL_WEIGHT) else Modifier).onPlaced { trailingCoords[0] = it }) { trailing() }
                }
            }
        }
        // A tree it holds is a level under it ([LocalRowsLevel]).
        if (under != null) Box(Modifier.fillMaxWidth().padding(start = if (showLine) NESTING_STEP else 0.dp, bottom = 4.dp).onPlaced { underCoords[0] = it }) {
            androidx.compose.runtime.CompositionLocalProvider(LocalRowsLevel provides LocalRowsLevel.current + depth + 1, content = under)
        }
        }
        // User rule 2026-11-12: the menu is a Search window of its entries.
        // EVERY row adds (user rule 2026-10-03): this Search window is every element's own window (2026-10-01), so "add" and
        // "add and remove others" are never replaced. The rows a lateral window of the app still owns keep a way there, UNDER
        // the two.
        val elsewhere =
            when (item.kind) {
                SearchDomain.Kind.TaskRelation -> "open in Task relations"
                SearchDomain.Kind.Shortcut -> "open in Keyboard shortcuts"
                SearchDomain.Kind.Window -> "show window"
                // What the right-click did on its own until 2026-10-03: making a new element of the row's kind.
                SearchDomain.Kind.Creation -> "create"
                SearchDomain.Kind.WorkplaceSetup -> "apply"
                else -> null
            }
        // User rule 2026-11-25: every row's menu is the one list ([taskCellMenuActions]).
        ActionMenu("ItemResultRow",
            open = menuOpen,
            onDismiss = { menuOpen = false },
            actions = org.example.project.scheduler.ui.taskCellMenuActions(
                (rowMenu ?: RowMenuCommon(null, null, null, self = { SubRowSpec(item.id, item.name, ids = listOf(SearchDomain.keyOf(item))) })).menu(
                    onAdd = if (menuActions == null) onAdd else null,
                    onAddReplacing = if (menuActions == null) onAddReplacing else null,
                    extra = menuActions.orEmpty() + listOfNotNull(elsewhere?.let { MenuAction(it) { onOpen() } }),
                ),
            ),
            atPointer = LocalRowMenusAtPointer.current,
        )
    }
    }
    }
}

/** What a row says beside an element's name, with the categories it carries. */
private fun withCategories(detail: String, categories: List<String>): String =
    (listOf(detail).filter { it.isNotEmpty() } + categories).joinToString("  ·  ")



/**
 * User rule 2026-11-02: **what stands under an element's row, open by its arrow** — its children, each a row with its own
 * arrow, then a blank field like the one a task's sub-tree ends on. A double-click on the blank field opens a Search window
 * coming from the element ([SearchRowOpeners.onOpenChildSearch]), where another is found and made its child by "Add a parent".
 * A child's ✕ takes it out of this parent, never off the account. [path] is the elements above: a loop two devices made
 * between them is cut here.
 */
@Composable
private fun ElementChildren(
    parent: String,
    surface: String,
    depth: Int,
    path: Set<String>,
    state: SchedulerState,
    windows: List<SearchDomain.WindowEntry>,
    schedulerRuns: List<org.example.project.scheduler.state.SchedulerRunEntry>,
    claudeLogs: org.example.project.claudelogs.ClaudeLogCatalog,
    expanded: Set<String>,
    onToggle: (String) -> Unit,
    openers: SearchRowOpeners,
    onIntent: (SchedulerIntent) -> Unit,
    kindWidth: Dp,
    selection: ElementChildSelection,
    /** What each type node of a tree to navigate holds ([SearchDomain.NavigationTree.rowsOf]). */
    typeRows: Map<String, List<SearchDomain.Result>> = emptyMap(),
    /** Under a task's own rows: what is no task, and no blank row (its tasks end on one). */
    noTasks: Boolean = false,
) {
    val children = elementChildRows(state, parent, surface, path, windows, schedulerRuns, claudeLogs, typeRows).filter { !noTasks || it.row?.kind != SearchDomain.Kind.Task }
    // (at one of its places in the graph, [parent] is that place: its element is the last above)
    val parentKey = path.last()
    val linked = ElementTree.childrenOf(state, parentKey, claudeLogs).toHashSet()
    val categories = remember(state.elementLinks, state.categories) { ElementTree.categoryTitles(state) }
    // Anomaly 2026-11-19: the guide-lines under the arrows of the rows these hang from, as under a tree cell's
    // ([nestingGuideLines]); a row's own indent after them, so they span the row.
    val indent = Modifier.nestingGuideLines(depth, NESTING_STEP, RESULT_ROW_PADDING + kindWidth + RESULT_ROW_GAP + 10.dp)
        .padding(start = NESTING_STEP * depth)
    // A Shift+click's range runs over these siblings.
    val siblings by rememberUpdatedState(children.map { it.rowKey })
    for (child in children) {
        val row = child.row ?: continue
        val key = child.key
        // (by its node: a category can stand twice under one other, "Tree by categories")
        androidx.compose.runtime.key(child.node) {
            val rowKey = child.rowKey
            selection.elements[rowKey] = key
            val currentRow by rememberUpdatedState(row)
            // Moved onto by the arrows: the list scrolls just enough to show it, as it does for a row.
            val isMain = rowKey == selection.main
            val bringIntoView = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
            LaunchedEffect(isMain) { if (isMain) runCatching { bringIntoView.bringIntoView() } }
            // User 2026-11-27 (*"Isn't it easy to just call existing code instead of having duplicate codes in the app?"*):
            // a child is a result row ([ItemResultRow]) — its look, its detail and categories, its one row menu on the
            // selected children (added to the window's elements, as a result row's "add" adds) — one level in. It drew
            // a row of its own, its name alone.
            Box(Modifier.bringIntoViewRequester(bringIntoView).recordPressModifiers(selection.pressModifiers)) {
                ItemResultRow(
                    kindWidth = kindWidth,
                    outlined = key in selection.addedKeys,
                    item = SearchDomain.elementRowOf(row),
                    categories = categories[key].orEmpty(),
                    expanded = rowKey in expanded,
                    onToggleExpand = { onToggle(rowKey) },
                    showArrow = typeRows[child.node]?.isEmpty() != true,
                    query = "",
                    selected = rowKey in selection.selected && isMain,
                    inSelection = rowKey in selection.selected && !isMain,
                    onAlone = { selection.leaveAlone(rowKey, key) },
                    onSelect = {
                        selection.click(siblings, rowKey)
                        // User 2026-12-05: where a click adds, a node's click opens it — "Tasks", "Task trees" — as a folder's.
                        // A type node everywhere ([PressDomain.TYPE_NODE_OPENS]); the global root where a click adds.
                        val node = currentRow.kind == SearchDomain.Kind.Type ||
                            (selection.clickOpensNodes && key == SearchDomain.taskKey(org.example.project.scheduler.model.WellKnownIds.ROOT_TASK))
                        if (node && !selection.pressModifiers.ctrl && !selection.pressModifiers.shift) onToggle(rowKey)
                    },
                    // A type node under another (user 2026-12-05: "Tasks taken out of every tree", under "Tasks") opens
                    // and closes, as one at the root does.
                    onOpen = { if (currentRow.kind == SearchDomain.Kind.Type) onToggle(rowKey) else openers.open(state, currentRow) },
                    onDoubleClick = { if (currentRow.kind == SearchDomain.Kind.Type) onToggle(rowKey) else openers.open(state, currentRow) },
                    onAdd = { selection.addFrom(rowKey, replacing = false) },
                    onAddReplacing = { selection.addFrom(rowKey, replacing = true) },
                    rowMenu = selection.menuOf(key, rowKey, path.toList()),
                    depth = depth,
                    // A child's ✕ takes it out of this parent, never off the account.
                    // A type node's rows are its by their type: no cross takes one out.
                    trailing = if (parent !in typeRows &&
                        (if (key in linked) ElementTree.canUnlink(state, parentKey, key, claudeLogs) else state.elementCategories.any { it.parent == parentKey && it.child == key })
                    ) {
                        { CrossButton { org.example.project.scheduler.domain.ElementGraph.takenOut(state, parentKey, key, claudeLogs)?.forEach(onIntent) } }
                    } else null,
                    trailingFills = false,
                )
            }
            if (rowKey in expanded) {
                ElementChildren(child.node, childSurface(rowKey), depth + 1, path + key, state, windows, schedulerRuns, claudeLogs, expanded, onToggle, openers, onIntent, kindWidth, selection, typeRows)
            }
        }
    }
    // User rule 2026-11-02: the blank field ends the list of children, as a task's sub-tree ends on its placeholder. It is
    // a ROW of that list, drawn as its siblings are: their full-width box, nothing in it (anomaly 2026-11-03: a box of its
    // own inside the indent stood one level deeper, so it read as the last child's, which was not expanded). Since its
    // siblings' rectangles stand at the indent (user rule 2026-11-15), so does its own.
    // User rule 2026-11-19: double-clicked, it is the search bar of the window it opens, its ✕ and ▾ beside it in the row,
    // until that window is closed.
    // User rule 2026-11-25: selected, walked and right-clicked as its siblings are — a task's sub-tree's placeholder is.
    // User rule 2026-11-25 (*"instead of opening a new window with a tab in the system tray, open a pop-up window"*): it
    // shows the Search window of what can be made its parent's child ([ChildSearchPopup]), stuck to it. User rule 2026-11-26
    // (*"remove the arrow in the empty rows at the end of children list. The pop-up window must appear only when the row is
    // clicked."*): a click, a double-click or Enter shows it — never a hover — and the row wears no arrow.
    val blankKey = blankChildRowKey(surface, parent)
    // A type node's rows are said by their type, never linked under it: no blank field to link one (user rule 2026-12-01).
    if (parent !in typeRows && !noTasks) run {
    androidx.compose.runtime.CompositionLocalProvider(LocalInCallerRow provides true) {
        var menuOpen by remember(blankKey) { mutableStateOf(false) }
        val isMain = blankKey == selection.main
        HoverPopupRow(popup = { ChildSearchPopup(parentKey, state, onIntent) }, ask = selection.popupAsks[blankKey] ?: 0, opensOnHover = false) {
        Box {
            Box(
                // docs/general/window_row.md § caller: a row of its parent's children, at their level.
                modifier = indent.callerRow(depth, blankKey, blankKey in selection.selected) { selection.leaveAlone(blankKey, null) }.then(
                    resultRowModifier(
                        selected = blankKey in selection.selected && isMain,
                        inSelection = blankKey in selection.selected && !isMain,
                        menuOpen = menuOpen,
                    ),
                )
                    .recordPressModifiers(selection.pressModifiers)
                    .resultRowGestures(
                        blankKey,
                        onSelect = { selection.click(siblings + blankKey, blankKey) },
                        onOpen = { selection.openPopup(blankKey) },
                        onOpenMenu = { menuOpen = true },
                    ),
            )
            // Standing for no element: its ancestors' path alone.
            ActionMenu("ElementChildren blank",
                open = menuOpen,
                onDismiss = { menuOpen = false },
                actions = org.example.project.scheduler.ui.taskCellMenuActions(
                    RowMenuCommon(null, selection.menuOf(parentKey, blankKey, path.toList()).onCopyPath, null, self = { SubRowSpec(blankKey, "") })
                        .menu(onAdd = null, onAddReplacing = null, extra = emptyList()),
                ),
                atPointer = LocalRowMenusAtPointer.current,
            )
        }
        }
    }
    }
}

/** What the rows that are no task, drawn under a task's own, open and change the account through. */
internal class ElementRowsHost(val openers: SearchRowOpeners, val onIntent: (SchedulerIntent) -> Unit)

/** The window's [ElementRowsHost]; null (a drawing in a test): they open nothing. */
internal val LocalElementRowsHost = androidx.compose.runtime.staticCompositionLocalOf<ElementRowsHost?> { null }

/**
 * `docs/general/directed graph.md`: **what the graph has under [task] that is no task**, drawn after its tasks wherever they are drawn (the
 * task tree, a Search row's sub-tree): each a row as under any element, with its own arrow.
 */
@Composable
internal fun GraphElementRows(state: SchedulerState, task: TaskId, depth: Int) {
    val key = SearchDomain.taskKey(task)
    val rows = remember(key, state.elementLinks, state.elementCategories, state.categories, state.mdElements) { org.example.project.scheduler.domain.ElementGraph.othersUnder(state, key) }
    if (rows.isEmpty()) return
    val host = LocalElementRowsHost.current ?: return
    var open by remember(key) { mutableStateOf(emptySet<String>()) }
    val selection = remember(key) { ElementChildSelection() }
    ElementChildren(
        key, "graph/", depth, setOf(key), state, emptyList(), emptyList(), org.example.project.claudelogs.ClaudeLogCatalog.EMPTY, open,
        { row -> open = if (row in open) open - row else open + row }, host.openers, host.onIntent,
        rememberKindSectionWidth(SearchDomain.resolve(state, rows, { emptyMap() })), selection, noTasks = true,
    )
}

/**
 * User 2026-12-27 (`docs/general/window_row.md` § *Caller*, `DAG.md`): **the pop-up window the arrow of the row [key] opens** in a window
 * of [config] that expands its rows so ([SearchDomain.expandedPopupConfig]); null: it expands under the row.
 */
@Composable
private fun expandedPopup(
    state: SchedulerState, config: SearchDomain.Config, key: String, node: String, treeRows: Map<String, List<SearchDomain.Result>>,
    windows: List<SearchDomain.WindowEntry>, claudeLogs: org.example.project.claudelogs.ClaudeLogCatalog, onIntent: (SchedulerIntent) -> Unit,
): (@Composable () -> Unit)? {
    if (!config.expandInPopup || !config.showExpandedChildren) return null
    val inTree = treeRows[node]?.isNotEmpty() == true
    return {
        LocalEmbeddedSearch.current?.let { search ->
            val opened = remember(config, key, node, inTree) { SearchDomain.expandedPopupConfig(state, config, key, node, inTree, claudeLogs) }
            val id = embeddedSearchId("under:$node")
            val window = rememberCallerWindow(id, key, org.example.project.scheduler.domain.PressDomain.Press.ArrowClick, opened, state, onIntent)
            RegisterEmbeddedSearch(id, "under the row", window.config, open = true, saved = false, set = window.set, parts = window.parts)
            search(
                EmbeddedSearchRequest(
                    config = window.config, onConfigChange = window.set, onDrop = null, splits = window.parts, onSplitsChange = window.setParts, openedConfig = opened,
                ),
                Modifier.popupSize(contextSize("Children search")),
            )
        }
    }
}

/**
 * User rule 2026-11-25: **the Search window the blank row ending [parent]'s children shows** — what its double-click
 * opened as a window of the app until that day ([ElementTree.childSearchConfig]: its kind, [parent] excluded, the
 * creation row first), drawn as every Search window inside another is ([LocalEmbeddedSearch]), its head hidden.
 */
@Composable
internal fun ChildSearchPopup(parent: String, state: SchedulerState, onIntent: (SchedulerIntent) -> Unit) {
    val search = LocalEmbeddedSearch.current ?: return
    val opened = remember(parent) { org.example.project.scheduler.domain.ElementTree.childSearchConfig(parent, "") }
    val id = embeddedSearchId("children of:$parent")
    val window = rememberCallerWindow(id, parent, org.example.project.scheduler.domain.PressDomain.Press.BlankRowClick, opened, state, onIntent)
    RegisterEmbeddedSearch(id, "children", window.config, open = true, saved = false, set = window.set, parts = window.parts)
    search(
        EmbeddedSearchRequest(
            config = window.config,
            onConfigChange = window.set,
            onDrop = null,
            splits = window.parts,
            onSplitsChange = window.setParts,
            openedConfig = opened,
        ),
        Modifier.popupSize(contextSize("Children search")),
    )
}

/**
 * User rule 2026-11-19: a Search window whose search bar is a field of a row elsewhere ([SearchRowOpeners.linkedWindow]):
 * what it searches ([config]), what it opened with ([opened], its Reset's), and what sets it.
 */
class LinkedSearchWindow(
    val id: String,
    val config: SearchDomain.Config,
    val opened: SearchDomain.Config,
    val set: (SearchDomain.Config) -> Unit,
)

/**
 * User rule 2026-11-19: *"The search bar with the cross button and the down arrow are supposed to be elements of a row. Some
 * rows can get the down arrow as well when one of their field is double clicked, and the field gets the search bar function
 * for the window that opens."* **A row's field that is the search bar of [window]**: what is typed is that window's search,
 * its ✕ empties it, and the ▾ beside it — an element of the row, as on the Search window's own bar — opens that window's
 * configurations.
 */
@Composable
internal fun LinkedSearchBar(
    window: LinkedSearchWindow,
    state: SchedulerState,
    windows: List<SearchDomain.WindowEntry>,
    claudeLogs: org.example.project.claudelogs.ClaudeLogCatalog,
    modifier: Modifier = Modifier,
) {
    val focus = remember { FocusRequester() }
    // Double-clicked into, it takes the caret: what is typed next is the window's search.
    LaunchedEffect(window.id) { runCatching { focus.requestFocus() } }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        SearchBar(
            window.config.query,
            { window.set(window.config.copy(query = it)) },
            "Search",
            modifier = Modifier.weight(1f).focusRequester(focus),
        )
        // Its ▾ is the window's own ([ArrowSearches]).
        androidx.compose.runtime.CompositionLocalProvider(LocalArrowOwner provides window.id) {
            ConfigurationTreeArrow(state, window.config, window.opened, window.set, LocalAppNowMillis.current, windows, claudeLogs)
        }
    }
}

/**
 * Anomaly 2026-11-19: **the Search window a sub-tree is drawn in, as [SchedulerState.searchExpanded] keys its open cells** —
 * the window's id ([LocalArrowOwner], what every window of the app, a section and a field's window are named by), "" in
 * none. The one key a sub-tree's gestures and the window's kept open rows both use.
 */
@Composable
internal fun subtreeWindowKey(): String = LocalArrowOwner.current.orEmpty()

/**
 * One row under an element's arrow: where it is drawn ([rowKey]: surface and path), the element, its row. A null [row] is
 * the BLANK row ending the list (user rule 2026-11-02), its [key] the element whose children it ends — selected and walked
 * as its siblings are (user rule 2026-11-25), as a task's sub-tree ends on its selectable placeholder.
 */
internal class ElementChildRow(
    val rowKey: String,
    val key: String,
    val row: SearchDomain.Result?,
    /** What its own rows are found by ([SearchDomain.nodeKeyOf]). */
    val node: String = key,
)

/** The row key of the blank row ending the children of [parent] drawn on [surface]. */
internal fun blankChildRowKey(surface: String, parent: String): String = surface + parent + "/blank"

/** The surface the children of the child row [rowKey] are drawn on: open rows are told apart by it. */
private fun childSurface(rowKey: String): String = "$rowKey>"

/**
 * **The children drawn under [parent]** ([org.example.project.scheduler.domain.ElementGraph.rows], [path] — the elements above, [parent]'s own the
 * last — cut out, a loop two devices made), the one reading of them: what [ElementChildren] draws and what the arrows walk ([shownRowOrder]).
 */
internal fun elementChildRows(
    state: SchedulerState,
    parent: String,
    surface: String,
    path: Set<String>,
    windows: List<SearchDomain.WindowEntry>,
    schedulerRuns: List<org.example.project.scheduler.state.SchedulerRunEntry>,
    claudeLogs: org.example.project.claudelogs.ClaudeLogCatalog,
    /** What each type node of a tree to navigate holds ([SearchDomain.NavigationTree.rowsOf]): its rows, not the account's links. */
    typeRows: Map<String, List<SearchDomain.Result>> = emptyMap(),
): List<ElementChildRow> {
    typeRows[parent]?.let { rows ->
        return rows.map { row ->
            SearchDomain.nodeKeyOf(row).let { node -> ElementChildRow(surface + path.joinToString(">") + ">" + node, resultKey(row), row, node) }
        }
    }
    return org.example.project.scheduler.domain.ElementGraph.rows(state, parent, path, windows, schedulerRuns, claudeLogs).map { row ->
        val key = resultKey(row)
        ElementChildRow(surface + path.joinToString(">") + ">" + key, key, row, SearchDomain.nodeKeyOf(row))
    }
}

/** A row of the result list as drawn: a result ([index]), or a child under an open element ([child]). */
internal data class ShownRow(
    val index: Int,
    val child: ElementChildRow? = null,
    /** The child row whose expansion shows this one; null for a result's own children (their parent is result [index]) and for a result. */
    val parentChild: ElementChildRow? = null,
)

/**
 * Anomaly 2026-11-05 (*"the up and down arrow don't work"* on the children): **the result list's rows as drawn, top to
 * bottom** — each result, then, under an open element, its children and theirs, depth first. What ↑ and ↓ walk.
 */
internal fun shownRowOrder(
    state: SchedulerState,
    results: List<SearchDomain.Result>,
    expanded: Set<String>,
    windows: List<SearchDomain.WindowEntry> = emptyList(),
    schedulerRuns: List<org.example.project.scheduler.state.SchedulerRunEntry> = emptyList(),
    claudeLogs: org.example.project.claudelogs.ClaudeLogCatalog = org.example.project.claudelogs.ClaudeLogCatalog.EMPTY,
    /** What each type node of a tree to navigate holds ([SearchDomain.NavigationTree.rowsOf]). */
    typeRows: Map<String, List<SearchDomain.Result>> = emptyMap(),
): List<ShownRow> {
    fun under(parent: String, surface: String, path: Set<String>, index: Int, parentChild: ElementChildRow?): List<ShownRow> =
        elementChildRows(state, parent, surface, path, windows, schedulerRuns, claudeLogs, typeRows).flatMap { child ->
            listOf(ShownRow(index, child, parentChild)) +
                if (child.rowKey in expanded) under(child.node, childSurface(child.rowKey), path + child.key, index, child) else emptyList()
        } + if (parent in typeRows) emptyList() else listOf(ShownRow(index, ElementChildRow(blankChildRowKey(surface, parent), path.last(), null), parentChild))
    return results.flatMapIndexed { index, result ->
        val key = resultKey(result)
        val open = result is SearchDomain.ItemResult && RESULT_SURFACE + key in expanded
        listOf(ShownRow(index)) + if (open) under(SearchDomain.nodeKeyOf(result), RESULT_SURFACE, setOf(key), index, null) else emptyList()
    }
}

/**
 * Anomaly 2026-11-05 (*"the children are not selectable"*): **which children under an element's arrow are selected**, on
 * both surfaces of one window, by row key (surface and path: one element under two parents is two rows). The rows' own
 * rule ([ClickSelection]: a click one, Ctrl one more, Shift the range among its siblings), the row menu's "add" on them,
 * and what ends it theirs ([SectionSelection]). Compose-only, as the rows' selection is. Selecting a child takes the
 * section's selection from its other rows ([onTake]).
 */
internal class ElementChildSelection {
    var selected: Set<String> by mutableStateOf(emptySet())
        private set
    /** The row pressed last: the full outline; the others of [selected] the thin one. */
    var main: String? by mutableStateOf(null)
        private set
    private var anchor: String? = null
    /** The element each drawn row stands for. */
    val elements: HashMap<String, String> = HashMap()
    val pressModifiers = PressModifiers()
    var onTake: (rowKey: String) -> Unit = {}
    var onAdd: (keys: List<String>, replacing: Boolean) -> Unit = { _, _ -> }
    /** A left click on child rows, by their elements' keys ([SearchDomain.Config.clickAdds]). */
    var onClicked: (elements: List<String>) -> Unit = {}
    /** "A click adds the row" on: a click on the global root, standing for "Task trees", opens or closes it, as a type node's. */
    var clickOpensNodes: Boolean = false

    fun click(siblings: List<String>, rowKey: String) {
        val next = ClickSelection.click(siblings, selected, anchor, rowKey, shift = pressModifiers.shift, ctrl = pressModifiers.ctrl)
        selected = next.selected
        anchor = next.anchor
        main = rowKey
        onTake(rowKey)
        // User 2026-12-05, "A click adds the row": the elements this click is about — the row, or a Shift+click's range.
        val clicked = if (pressModifiers.shift) siblings.filter { it in next.selected } else listOf(rowKey)
        onClicked(clicked.mapNotNull { elements[it] })
    }

    /** User rule 2026-11-25: the row menu's entries of a child row ([RowMenuCommon]), given by the window. */
    var menuOf: (key: String, rowKey: String, ancestors: List<String>) -> RowMenuCommon = { _, _, _ -> RowMenuCommon.NONE }
    /** The elements the window's added elements list holds: their rows in the search section are outlined. */
    var addedKeys: Set<String> = emptySet()
    /** The window each blank row's field is the search bar of ([LinkedSearchBar]), by the blank row's key. */
    val linkedBars = androidx.compose.runtime.mutableStateMapOf<String, String>()

    /** User rule 2026-11-25: how many times each blank row's pop-up was asked open (a double-click, Enter), by its key. */
    val popupAsks = androidx.compose.runtime.mutableStateMapOf<String, Int>()

    /** A blank row's double-click (or Enter): its pop-up shown and pinned ([ChildSearchPopup]). */
    fun openPopup(blankRowKey: String) {
        popupAsks[blankRowKey] = (popupAsks[blankRowKey] ?: 0) + 1
    }

    /** A blank row's double-click (or Enter) until 2026-11-25: the Search window [open] opens, its bar in the row. */
    fun openBar(blankRowKey: String, open: () -> String?) {
        val id = open() ?: return
        linkedBars[blankRowKey] = id
    }

    /** [child] selected alone, as an arrow moves onto it — a blank row stands for no element. */
    fun selectRow(child: ElementChildRow) {
        if (child.row == null) {
            elements.remove(child.rowKey)
            selected = setOf(child.rowKey)
            anchor = child.rowKey
            main = child.rowKey
            onTake(child.rowKey)
        } else {
            selectOnly(child.rowKey, child.key)
        }
    }

    /** [rowKey] selected alone, as an arrow moves onto it. */
    fun selectOnly(rowKey: String, element: String) {
        elements[rowKey] = element
        selected = setOf(rowKey)
        anchor = rowKey
        main = rowKey
        onTake(rowKey)
    }

    /** [rowKey] the only one selected of several: a click on its arrow, or on a button of it ([rowOfSection]). */
    fun leaveAlone(rowKey: String, element: String?) {
        if (selected.size <= 1) return
        if (element != null) selectOnly(rowKey, element)
        else {
            selected = setOf(rowKey)
            anchor = rowKey
            main = rowKey
        }
    }

    /**
     * The menu of the row [rowKey], "add": the elements of the selected rows where it is one of them, else its own, each
     * once, into the window's added elements.
     */
    fun addFrom(rowKey: String, replacing: Boolean) =
        onAdd((if (rowKey in selected) selected else setOf(rowKey)).mapNotNull { elements[it] }.distinct(), replacing)

    fun clear() {
        if (selected.isEmpty() && main == null) return
        selected = emptySet()
        main = null
        anchor = null
    }
}

/** Ctrl and Shift as held on the last press in a list — read by a row whose gesture does not report them. */
internal class PressModifiers {
    var ctrl: Boolean = false
    var shift: Boolean = false
}

/**
 * Put on the list: records Ctrl (or Cmd) and Shift on every press, on the Initial pass and without consuming, so the
 * row's own press handler that follows reads them (`checkRangeShift` does the same for the boxes).
 */
private fun Modifier.recordPressModifiers(holder: PressModifiers): Modifier =
    this.pointerInput(holder) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type != PointerEventType.Press) continue
                val modifiers = event.keyboardModifiers
                holder.ctrl = modifiers.isPointerCtrlPressed || modifiers.isPointerMetaPressed
                holder.shift = modifiers.isPointerShiftPressed
            }
        }
    }

/** The level under the element row [rowKey] of the row drawn as [key] ([elementChildRows]): its children 1, theirs 2. */
internal fun elementLevelUnder(rowKey: String, key: String): Int = key.removePrefix("$rowKey>").count { it == '>' } + 1

/**
 * User 2026-12-09 (*"only 1 line of height"*, then *"Names, then a count"*): **[names] on ONE line** — as many whole names as
 * the row's width holds, then "and N more" ([SearchDomain.namesOnOneLine]), measured; where not even the first fits with
 * its count, it wraps (no text is cut).
 */
@Composable
internal fun NamesOnOneLine(names: List<String>, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val max = constraints.maxWidth
        val text = remember(names, max, style) {
            if (max == androidx.compose.ui.unit.Constraints.Infinity) SearchDomain.contextPairTitle(names)
            else SearchDomain.namesOnOneLine(names) { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width <= max }
        }
        if (text != null) Text(text, style = style, softWrap = false, maxLines = 1)
        else Text(names.first() + if (names.size > 1) " and ${names.size - 1} more" else "", style = style)
    }
}

/** A row's field ([ItemResultRow]'s `trailingFills`) against its name's weight of 1: the room it gets of what is free. */
private const val TRAILING_FILL_WEIGHT: Float = 3f

/**
 * Anomaly 2026-12-10 (*"there is something that is not a row … Everything must be in rows"*, docs/general/window_row.md: *"The UI of the
 * app is composed of rows"*): **what a list's parts are**, said in the semantics so a test can find, in any drawn Search
 * window, a control or a text of a list that is in no row (`EverythingInRowsTest`). An [ListPart.Item] is a place of the
 * list; whatever it draws must be inside a [ListPart.Row].
 */
enum class ListPart { Item, Row }

val ListPartKey: androidx.compose.ui.semantics.SemanticsPropertyKey<ListPart> =
    androidx.compose.ui.semantics.SemanticsPropertyKey("ListPart")

internal fun Modifier.listPart(part: ListPart): Modifier =
    this.then(Modifier.semantics { this[ListPartKey] = part })

/** [ListPart] for a test drawing a list of its own (`EverythingInRowsTest`'s check of its detectors). */
object TestListParts {
    fun item(): Modifier = Modifier.listPart(ListPart.Item)
    fun row(): Modifier = Modifier.listPart(ListPart.Row)
}

/**
 * Anomalies 2026-12-10: **what the UI drew against its own rules**, told where it is drawn — a menu whose code hides the
 * entries its caller gives ([OptionSearchMenu]). The app goes on; every headless test of a scene (`onEdt`) fails on one.
 */
object UiContract {
    // A compare-and-set, not `synchronized`: this is common code, and JS and Wasm have no monitors.
    private val told = kotlinx.coroutines.flow.MutableStateFlow<List<String>>(emptyList())

    fun report(what: String) {
        while (true) {
            val was = told.value
            if (what in was || told.compareAndSet(was, was + what)) return
        }
    }

    /** What was told since the last call, and forgotten. */
    fun take(): List<String> {
        while (true) {
            val was = told.value
            if (told.compareAndSet(was, emptyList())) return was
        }
    }
}
