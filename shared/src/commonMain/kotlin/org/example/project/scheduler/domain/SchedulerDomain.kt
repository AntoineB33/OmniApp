package org.example.project.scheduler.domain

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Instant
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.example.project.perf.Perf
import org.example.project.scheduler.model.Cell
import org.example.project.scheduler.model.AlternativeSpan
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.CellList
import org.example.project.scheduler.model.CellListId
import org.example.project.scheduler.model.AlertSettings
import org.example.project.scheduler.model.ChoreEntry
import org.example.project.scheduler.model.DEFAULT_MINIMUM_MINUTES
import org.example.project.scheduler.model.ForcedTaskStart
import org.example.project.scheduler.model.ForcedTaskSwitch
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.ScheduleUnitEntry
import org.example.project.scheduler.model.ScreenBreak
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.model.TaskTreeId
import org.example.project.scheduler.model.WellKnownIds
import org.example.project.scheduler.state.CalendarEdge
import org.example.project.scheduler.state.DEFAULT_MINIMUM_TIME_WEIGHT
import org.example.project.scheduler.state.SchedulerSelection
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.state.TaskTreeEntry
import org.example.project.scheduler.state.TreeSnapshot

/**
 * PRD §6 / `docs/scheduler/scheduler requirements.md`: what one run of the scheduler read and what it answered, kept
 * apart.
 *
 * [ruleState] is the § *Rule State Definition* — the tasks with their priority percentages, minimum
 * execution times and resilience values, which is what the **user** authored. [rules] is the set of rules
 * the scheduler **returned** for it: the instructions, parameterized by the now-line and its mode, that give
 * the future ([SchedulerDomain.describeScheduleRules]).
 *
 * They are two fields and not one list because they were one list, and the History window then showed the
 * question where it said it was showing the answer.
 */
data class SchedulerRunRules(
    val ruleState: List<String>,
    val rules: List<String>,
) {
    companion object {
        val EMPTY = SchedulerRunRules(emptyList(), emptyList())
    }
}

object SchedulerDomain {
    /**
     * Told at the start of every fill ([fillSchedule]), on the thread running it; null (always, in the app). A test seam:
     * `CalendarEditNeverPlansInlineTest` counts the fills made on ITS thread — the global `scheduler.fillSchedule`
     * counter also counted fills an earlier test of the same JVM left running in the background (anomaly 2026-11-21).
     */
    internal var fillObserver: (() -> Unit)? = null

    fun isRootTask(taskId: TaskId?): Boolean = taskId == WellKnownIds.ROOT_TASK

    /**
     * **Whether [taskId]'s sub-tree, opened in a Search window, is the live tree** (edited, its cells selected and opened
     * as the tree's) rather than looked through: a task with a place in the tree — and the global root, which stands
     * above every place and so has none of its own ([firstTaskOccurrence] skips its inert cell). Anomaly 2026-11-19 (*"I
     * clicked on the 'root' button …, expanded the root, but couldn't expand the children, I couldn't select them"*):
     * the root was taken for a task cut from the tree. The ONE answer every Search sub-tree asks.
     */
    fun hasLiveSubtree(state: SchedulerState, taskId: TaskId): Boolean =
        isRootTask(taskId) || firstTaskOccurrence(state, taskId) != null

    /**
     * The id shape [SchedulerState.allocateTaskId] mints — the only one a clipboard payload may name
     * (ADR 0012), so a pasted id can never land on the tree's own root task or on an id the counter
     * will never walk past.
     */
    fun isUserTaskId(taskId: TaskId): Boolean = USER_TASK_ID_PATTERN.matches(taskId.value)

    // The number, then the minting device's tag where a synced device minted it ([SchedulerState.mintedNumber]).
    private val USER_TASK_ID_PATTERN = Regex("""task/user/\d+(\.[A-Za-z0-9]+)?""")

    fun isSelectableCell(state: SchedulerState, cellId: CellId): Boolean {
        val cell = state.cells[cellId] ?: return false
        return !isRootTask(cell.taskId)
    }

    // ----- The root ---------------------------------------------------------------------------------
    //
    // PRD §2: the tree is drawn under ONE inert row standing for the whole of it — [WellKnownIds.ROOT_CELL],
    // a real cell of the tree pointing at [WellKnownIds.ROOT_TASK], sitting alone in
    // [WellKnownIds.ROOT_CELL_LIST] one level above [SchedulerState.rootListId]. It is a real cell and not a
    // synthetic header so that exactly one thing draws a task row, one thing decides the visible order, and
    // the expansion set answers for the root the same way it answers for every other parent: collapsing it
    // collapses the tree.
    //
    // [SchedulerState.rootListId] deliberately did NOT move onto the root cell's list. That field names the
    // list of the tree's TOP-LEVEL tasks ([WellKnownIds.ROOT_LIST]), and it is what the priority walk, the
    // colour ring, the category scopes and the path labels all mean by "the root" — re-pointing it at a list
    // holding one inert cell would have changed every one of those answers. So the root cell is reached the
    // other way round: it is the root list's `parentCellId`, which is null on a drawing that has no root row
    // and is the one thing that tells the two shapes apart.

    /**
     * The tree's **root cell**, or `null` for a drawing that has none — the PRD §4 template, whose own root
     * list is parentless.
     */
    fun rootCellId(state: SchedulerState): CellId? =
        state.lists[state.rootListId]?.parentCellId?.takeIf { it in state.cells && !isSelectableCell(state, it) }

    /**
     * The list a **drawing** of this tree starts from: the root cell's own list where there is one, and
     * [SchedulerState.rootListId] itself where there is not. Everything that decides what the user can see —
     * [visibleOccurrences] and the tree's own [org.example.project.scheduler.ui.TaskTreeView] — starts here,
     * so a collapsed root cell hides the tree from the keyboard exactly as it hides it from the eye.
     */
    fun displayRootListId(state: SchedulerState): CellListId =
        rootCellId(state)?.let { state.cells[it]?.parentListId } ?: state.rootListId

    /**
     * Installs the whole root shape — the [WellKnownIds.ROOT_TASK] titled `root`, its [WellKnownIds.ROOT_LIST]
     * of top-level cells, and the [WellKnownIds.ROOT_CELL] the tree is drawn under — on a tree written before
     * it existed, and leaves a tree that already has it exactly as it is (the stored expansion included:
     * only a freshly minted root cell is expanded, so an account that collapsed it keeps it collapsed).
     *
     * It is the ONE definition of that shape: [SchedulerState.empty] builds through it, the codec heals a
     * decoded payload with it, the sync merge repairs with it, and [SchedulerState.applyTree] carries it
     * across an undo into pre-upgrade history. It refuses any tree not rooted at [WellKnownIds.ROOT_LIST]
     * (a Search sub-tree projection is re-rooted elsewhere), and the caller that must not grow one — the §4
     * template, whose own [WellKnownIds.ROOT_LIST] is parentless and shadows the live tree's — is kept out
     * by its own call site.
     *
     * The **title is forced** rather than defaulted: the root task is not selectable, so no user gesture can
     * name it, and a payload written when it was called `main` must not keep saying so.
     */
    fun withRoot(state: SchedulerState): SchedulerState {
        if (state.rootListId != WellKnownIds.ROOT_LIST) return state
        val rootList = state.lists[WellKnownIds.ROOT_LIST] ?: return state
        val rootTask =
            Task(
                id = WellKnownIds.ROOT_TASK,
                title = ROOT_TASK_TITLE,
                childListId = WellKnownIds.ROOT_LIST,
                // Denormalized like every other parent's: the tree's top-level tasks, in reading order.
                childTaskIds = rootList.cellIds.mapNotNull { state.cells[it]?.taskId },
            )
        val healed =
            if (state.tasks[WellKnownIds.ROOT_TASK] == rootTask) {
                state
            } else {
                val tasks = state.tasks + (WellKnownIds.ROOT_TASK to rootTask)
                state.copy(tasks = tasks, titleToTaskIds = buildTitleIndex(tasks))
            }
        if (rootList.parentCellId == WellKnownIds.ROOT_CELL &&
            WellKnownIds.ROOT_CELL in healed.cells &&
            WellKnownIds.ROOT_CELL_LIST in healed.lists
        ) {
            return healed
        }
        val rootCell =
            Cell(
                id = WellKnownIds.ROOT_CELL,
                parentListId = WellKnownIds.ROOT_CELL_LIST,
                taskId = WellKnownIds.ROOT_TASK,
            )
        return healed.copy(
            lists =
                healed.lists +
                    mapOf(
                        WellKnownIds.ROOT_CELL_LIST to
                            CellList(
                                id = WellKnownIds.ROOT_CELL_LIST,
                                parentCellId = null,
                                cellIds = listOf(WellKnownIds.ROOT_CELL),
                            ),
                        WellKnownIds.ROOT_LIST to rootList.copy(parentCellId = WellKnownIds.ROOT_CELL),
                    ),
            cells = healed.cells + (WellKnownIds.ROOT_CELL to rootCell),
            // A tree arriving without a root cell has never been able to collapse one, so the row it grows
            // here is open: anything else would hide the whole tree behind an upgrade.
            expanded = healed.expanded + WellKnownIds.ROOT_CELL,
        )
    }

    /**
     * [withRoot]'s root **task** alone, for a tree that is not the live one — the PRD §4 template's
     * [TreeSnapshot] and every stored task tree's. Those carry [WellKnownIds.ROOT_TASK] too (it is what
     * `projectDefaultSubtree` roots the template at, and what its percentages are a share of), but they are
     * plain snapshots: [withRoot] never sees them, so before this they kept whatever title the payload had.
     * On the release account the template's said `main` — the pre-1.6.0 name, which the codec's id
     * migration cannot reach because a title is not an id — and every Change Task row naming a
     * template-owned task therefore read `main / …`, a path the account's tree has nowhere (2026-09-20).
     *
     * It installs the task and nothing else: a snapshot must **not** grow a root CELL. The template's root
     * list is parentless by design (`SchedulerDomain.rootCellId`), and a stored tree gets its root cell from
     * [withRoot] at the moment it is loaded ([SchedulerState.applyTreeWithRecords]).
     */
    fun withRootTask(tree: TreeSnapshot): TreeSnapshot {
        val rootList = tree.lists[WellKnownIds.ROOT_LIST] ?: return tree
        val rootTask =
            Task(
                id = WellKnownIds.ROOT_TASK,
                title = ROOT_TASK_TITLE,
                childListId = WellKnownIds.ROOT_LIST,
                childTaskIds = rootList.cellIds.mapNotNull { tree.cells[it]?.taskId },
            )
        if (tree.tasks[WellKnownIds.ROOT_TASK] == rootTask) return tree
        val tasks = tree.tasks + (WellKnownIds.ROOT_TASK to rootTask)
        return tree.copy(tasks = tasks, titleToTaskIds = buildTitleIndex(tasks))
    }

    /**
     * The root task's title — the one name the tree's own root row, and every label of the root, print. User rule
     * 2026-11-19: *"rename 'root' by something like task trees"*: it was `root`. Forced on every load ([withRoot],
     * [withRootTask]), so an account that held `root` reads the new name.
     */
    const val ROOT_TASK_TITLE: String = "Task trees"

    /** True when the cell has no assigned task or its task title is blank (PRD §5). */
    fun isTextuallyEmptyCell(state: SchedulerState, cellId: CellId): Boolean {
        val cell = state.cells[cellId] ?: return false
        val taskId = cell.taskId ?: return true
        return state.tasks[taskId]?.title.isNullOrEmpty()
    }

    /**
     * True when [cellId] should show a structural expand/collapse arrow (PRD §2):
     * the cell is populated and has an initialized sublist (including auto-expansion placeholders).
     */
    fun hasExpandableSubTree(state: SchedulerState, cellId: CellId): Boolean {
        if (isTextuallyEmptyCell(state, cellId)) return false
        val cell = state.cells[cellId] ?: return false
        val taskId = cell.taskId ?: return false
        return state.tasks[taskId]?.childListId != null
    }

    /**
     * One displayed row: a [cellId] together with the parent occurrence ([renderVia]) it is
     * mirrored under. A cell whose task is assigned to several expanded parents is rendered once
     * per parent, so the same [cellId] appears in multiple occurrences with distinct [renderVia].
     * `renderVia == null` is the root-viewport occurrence. Mirrors [SchedulerSelection.renderVia].
     */
    data class VisibleOccurrence(val cellId: CellId, val renderVia: CellId?)

    /**
     * Depth-first visible order of displayed rows starting at [listId], each tagged with the
     * parent occurrence ([via]) it is rendered under. Collapsed cells omit their subtree.
     *
     * It starts at [displayRootListId] and not at [SchedulerState.rootListId]: the root cell is a parent
     * like any other, so a collapsed one has to omit the whole tree here exactly as it does on screen —
     * otherwise the arrows would still walk rows the user cannot see. It is NOT a render-via, though
     * ([renderViaOf]): the rows under it keep the null via that says "the root viewport".
     */
    fun visibleOccurrences(
        state: SchedulerState,
        listId: CellListId = displayRootListId(state),
        via: CellId? = null,
    ): List<VisibleOccurrence> = visibleRows(state, listId, via).map { it.occurrence }

    /**
     * One drawn row of [visibleRows]: its [occurrence], the row it is drawn directly under ([parent], null for a
     * row of the drawing's first list), its indentation [depth] (0 for that first list), and its [path] — the
     * cells from the drawing's first list down to this row's own, inclusive.
     *
     * The [path] is the one key that names a single ROW. An occurrence does not: a mirrored sub-list is drawn
     * under every cell of its task, so every row BELOW its first level is drawn once per mirror with the same
     * cell and the same via (the release tree has six such pairs under a mirrored "english"). Anything that
     * places a row on screen — its reported band — must be keyed by the path.
     */
    data class VisibleRow(
        val occurrence: VisibleOccurrence,
        val parent: VisibleOccurrence?,
        val depth: Int,
        val path: List<CellId>,
    )

    /**
     * The walk behind [visibleOccurrences], keeping what a flat list of occurrences loses: which row each one
     * hangs under, and how deep. A [VisibleOccurrence]'s via names the parent CELL but not that cell's own via,
     * and the root row is no via at all ([renderViaOf]), so the parent ROW cannot be read back off a child —
     * the tree's pinned parent row (`TaskTreeView`) needs exactly that.
     */
    fun visibleRows(
        state: SchedulerState,
        listId: CellListId = displayRootListId(state),
        via: CellId? = null,
    ): List<VisibleRow> {
        val result = mutableListOf<VisibleRow>()
        fun walk(listId: CellListId, via: CellId?, parent: VisibleOccurrence?, parentPath: List<CellId>) {
            val list = state.lists[listId] ?: return
            for (cellId in list.cellIds) {
                val occurrence = VisibleOccurrence(cellId, via)
                val path = parentPath + cellId
                result += VisibleRow(occurrence, parent, parentPath.size, path)
                val cell = state.cells[cellId] ?: continue
                if (isTextuallyEmptyCell(state, cellId)) continue
                val task = cell.taskId?.let { state.tasks[it] } ?: continue
                val childListId = task.childListId ?: continue
                // A cycle (allowed since 2026-12-20, docs/general/window_row.md): a row met again on its own path is
                // drawn, but not walked under a second time — the drawing stays finite.
                if (cellId in state.expanded && cellId !in parentPath) {
                    walk(childListId, renderViaOf(state, cellId), occurrence, path)
                }
            }
        }
        walk(listId, via, null, emptyList())
        return result
    }

    /**
     * User rule 2026-11-24, ←: **the row whose expansion shows the row of [cellId] drawn under [renderVia]** — its direct
     * parent ([VisibleRow.parent]; the root row for a top-level task), or `null` for a row of the drawing's first list,
     * which no expansion shows. Read off [visibleRows], the one walk of what is drawn, once per keystroke.
     */
    fun parentRowOccurrence(state: SchedulerState, cellId: CellId, renderVia: CellId?): VisibleOccurrence? {
        val rows = visibleRows(state)
        val row = rows.firstOrNull { it.occurrence.cellId == cellId && it.occurrence.renderVia == renderVia }
            ?: rows.firstOrNull { it.occurrence.cellId == cellId }
        return row?.parent
    }

    /**
     * Depth-first visible cell order starting at [listId].
     * Collapsed cells (not in [SchedulerState.expanded]) omit their subtree.
     */
    fun visibleCellOrder(
        state: SchedulerState,
        listId: CellListId = displayRootListId(state),
    ): List<CellId> = visibleOccurrences(state, listId).map { it.cellId }

    fun selectableVisibleOrder(state: SchedulerState): List<CellId> =
        visibleCellOrder(state).filter { isSelectableCell(state, it) }

    fun selectableVisibleOccurrences(state: SchedulerState): List<VisibleOccurrence> =
        visibleOccurrences(state).filter { isSelectableCell(state, it.cellId) }

    /**
     * One cell showing a task, together with the [ancestors] chain the tree descends through to reach it
     * (outermost first, the cell itself excluded) — exactly the pair
     * [org.example.project.scheduler.state.SchedulerIntent.RevealCell] takes.
     */
    data class TaskOccurrence(val cellId: CellId, val ancestors: List<CellId>)

    /**
     * PRD §8 "go to task tree": the **first** cell showing [taskId], or `null` when no cell does.
     *
     * "First" is the tree's own reading order — the first row the user would see once the ancestors are
     * expanded — so the walk is depth-first and **visits each LIST once**: a sub-list belongs to the
     * task id, so a mirrored sub-tree is ONE list under many parents and re-entering it per occurrence is
     * exponential.
     *
     * `null` is a real answer, not an error path: a panel outlives the cell that laid it (panels are not
     * per-tree, §7), so it may name a **detached parent**, a task blanked by §4's deletion, or a task
     * another named task tree owns.
     */
    fun firstTaskOccurrence(state: SchedulerState, taskId: TaskId): TaskOccurrence? {
        val visitedLists = mutableSetOf<CellListId>()

        fun walk(listId: CellListId, ancestors: List<CellId>): TaskOccurrence? {
            if (!visitedLists.add(listId)) return null
            val list = state.lists[listId] ?: return null
            for (cellId in list.cellIds) {
                val cell = state.cells[cellId] ?: continue
                val cellTaskId = cell.taskId ?: continue
                // A blank-titled cell is PRD §4's deleted one — an empty placeholder, drawn with no title
                // and no expand arrow. It is not a row to go to, and nothing under it could be brought on
                // screen anyway (the reveal will not expand it), so the walk neither matches nor descends
                // there. That is what makes a panel naming a blanked task answer "not in the tree", which
                // is exactly what it is.
                if (isTextuallyEmptyCell(state, cellId)) continue
                if (cellTaskId == taskId && isSelectableCell(state, cellId)) {
                    return TaskOccurrence(cellId, ancestors)
                }
                val childListId = state.tasks[cellTaskId]?.childListId ?: continue
                walk(childListId, ancestors + cellId)?.let { return it }
            }
            return null
        }

        return walk(state.rootListId, emptyList())
    }

    /**
     * Every cell drawn under the list [listId], at any depth — each list walked once (a mirrored sub-tree is ONE list).
     * What "collapse sub-trees" and "retract with every sub-child" close, in the tree and in a Search window's sub-trees.
     */
    fun cellsUnder(state: SchedulerState, listId: CellListId, fromLevel: Int = 1): Set<CellId> {
        val found = LinkedHashSet<CellId>()
        val visitedLists = HashSet<CellListId>()
        // [fromLevel]: the cells of [listId] are level 1, theirs 2 — none above it is listed (the menu's "collapse" level).
        fun walk(id: CellListId, level: Int) {
            if (!visitedLists.add(id)) return
            val list = state.lists[id] ?: return
            for (childId in list.cellIds) {
                if (level >= fromLevel) found += childId
                val next = state.cells[childId]?.taskId?.let { state.tasks[it]?.childListId } ?: continue
                walk(next, level + 1)
            }
        }
        walk(listId, 1)
        return found
    }

    /**
     * The cells above [cellId] in the live tree, outermost first — the first place the tree's reading order meets it
     * ([firstTaskOccurrence]'s walk, each list once); null where no live list holds it.
     */
    fun ancestorsOfCell(state: SchedulerState, cellId: CellId): List<CellId>? {
        val visitedLists = HashSet<CellListId>()
        fun walk(listId: CellListId, ancestors: List<CellId>): List<CellId>? {
            if (!visitedLists.add(listId)) return null
            val list = state.lists[listId] ?: return null
            if (cellId in list.cellIds) return ancestors
            for (id in list.cellIds) {
                val next = state.cells[id]?.taskId?.let { state.tasks[it]?.childListId } ?: continue
                walk(next, ancestors + id)?.let { return it }
            }
            return null
        }
        return walk(state.rootListId, emptyList())
    }

    /**
     * [firstTaskOccurrence] for **every** task at once, in one walk.
     *
     * [tasksInTree] needs the first occurrence of every task, and asking one task at a time would re-walk the
     * tree per task — O(tasks × tree) on every
     * recomposition, which is exactly the display cost ADR 0009 forbids. Same walk, same rules (depth-first,
     * each LIST visited once, a blank-titled cell neither matched nor descended into), so the two can never
     * disagree about which cell "the first occurrence" is.
     */
    fun firstTaskOccurrences(state: SchedulerState): Map<TaskId, TaskOccurrence> {
        val found = LinkedHashMap<TaskId, TaskOccurrence>()
        val visitedLists = mutableSetOf<CellListId>()

        fun walk(listId: CellListId, ancestors: List<CellId>) {
            if (!visitedLists.add(listId)) return
            val list = state.lists[listId] ?: return
            for (cellId in list.cellIds) {
                val cell = state.cells[cellId] ?: continue
                val cellTaskId = cell.taskId ?: continue
                if (isTextuallyEmptyCell(state, cellId)) continue
                if (cellTaskId !in found && isSelectableCell(state, cellId)) {
                    found[cellTaskId] = TaskOccurrence(cellId, ancestors)
                }
                val childListId = state.tasks[cellTaskId]?.childListId ?: continue
                walk(childListId, ancestors + cellId)
            }
        }

        walk(state.rootListId, emptyList())
        return found
    }

    /** Cells highlighted for selection actions (PRD §3). */
    fun activeSelectionCells(selection: SchedulerSelection): Set<CellId> {
        val multi = selection.selected
        return if (multi.isNotEmpty()) multi else setOfNotNull(selection.main)
    }

    fun isInActiveSelection(selection: SchedulerSelection, cellId: CellId): Boolean =
        cellId == selection.main || cellId in selection.selected

    /** True when [cellId] lies in the mirrored subtree expanded under [via]. */
    fun isInVisualSubtree(state: SchedulerState, cellId: CellId, via: CellId): Boolean {
        if (cellId == via) return true
        val childListId =
            state.cells[via]?.taskId?.let { state.tasks[it]?.childListId } ?: return false
        var current: CellId? = cellId
        val seen = HashSet<CellId>()
        while (current != null && seen.add(current)) {
            val parentListId = state.cells[current]?.parentListId ?: return false
            if (parentListId == childListId) return true
            current = state.lists[parentListId]?.parentCellId
        }
        return false
    }

    fun resolveSelectionRenderVia(
        state: SchedulerState,
        cellId: CellId,
        explicitVia: CellId? = null,
        prior: SchedulerSelection? = null,
    ): CellId? {
        if (explicitVia != null) return explicitVia
        // A cell of the drawing's TOP-LEVEL list is drawn under no via, whatever that list hangs under. In the tree
        // that is the root cell, which is no via ([renderViaOf]); in a Search sub-tree — the tree re-rooted at a
        // task's sub-list ([org.example.project.scheduler.state.projectSearchSubtree]) — it is the result row's own
        // cell, an ordinary one: named as the via, the selection and the edit session pointed at an occurrence
        // nothing draws, and a first-level cell of an expanded row could be neither seen selected nor edited
        // (anomaly 2026-10-07). Before the prior selection is asked: a via it left there is that same mistake.
        if (state.cells[cellId]?.parentListId == state.rootListId) return null
        // A render-via must be a strict ancestor occurrence the cell is mirrored under; a cell
        // can never be rendered "via itself" (that would leave a root-viewport cell with a
        // non-null via and break shouldShowSelectionHighlight).
        prior?.renderVia?.let { via ->
            if (via != cellId && isInVisualSubtree(state, cellId, via)) return via
        }
        prior?.main?.let { main ->
            if (main != cellId && isInVisualSubtree(state, cellId, main)) return main
        }
        val listId = state.cells[cellId]?.parentListId ?: return null
        return state.lists[listId]?.parentCellId?.let { renderViaOf(state, it) }
    }

    /**
     * [parentCellId] as a **render-via**, or `null` when it is the PRD §2 root cell.
     *
     * A render-via names *which occurrence of a mirrored parent* a row is drawn under, and the root cell is
     * the one parent that can never be mirrored — it is the viewport's header, not a place in the tree. So
     * the tree's top-level cells keep the `null` via they had before the root row existed, which is what
     * lets all three drawings agree: the tree draws them under the root row, PRD §4's template draws them
     * at the top with no parent at all, and one selection highlights
     * correctly in every one of them.
     */
    fun renderViaOf(state: SchedulerState, parentCellId: CellId): CellId? =
        parentCellId.takeIf { isSelectableCell(state, it) }

    /**
     * Whether the row of [cellId] drawn under [localRenderVia] wears the selection.
     *
     * [SchedulerSelection.renderVia] names the ONE occurrence the main selection is drawn under, so a mirrored cell
     * highlights in the copy that was clicked and not in its twins. It is the via of the main selection's SUB-LIST —
     * every row of that list is drawn under it. A selected cell of ANOTHER sub-list is drawn under a parent of its
     * own, which [otherListVias] names ([selectionHighlightVias]); asking it for the main's via left a Ctrl+click or
     * a Shift+click across two sub-lists selected and not drawn (anomaly 2026-10-03).
     */
    fun shouldShowSelectionHighlight(
        selection: SchedulerSelection,
        cellId: CellId,
        localRenderVia: CellId?,
        otherListVias: Map<CellId, CellId?> = emptyMap(),
    ): Boolean {
        if (!isInActiveSelection(selection, cellId)) return false
        if (otherListVias.containsKey(cellId)) return localRenderVia == otherListVias[cellId]
        val via = selection.renderVia ?: return localRenderVia == null
        return localRenderVia == via
    }

    /**
     * **Which occurrence each selected cell OUTSIDE the main selection's sub-list is drawn selected under** — empty
     * when the selection lies in one sub-list, which is the common case and costs one pass over the selection.
     *
     * A sub-list can be shown under several occurrences of its parent task (a mirrored sub-tree), and the selection
     * holds cells, not rows. So the row is picked off the visible order: inside the Shift range (between the range
     * anchor and the main selection) when there is one, else the occurrence nearest the main selection — the rows
     * the click actually swept. A selected cell with no visible row falls back to the parent its own list names.
     * (Reading that parent alone left a mirrored sub-list's cells undrawn: account 3, 2026-10-03, the empty cell
     * above the range's anchor.)
     */
    fun selectionHighlightVias(state: SchedulerState): Map<CellId, CellId?> {
        val selection = state.selection
        val main = selection.main ?: return emptyMap()
        val mainListId = state.cells[main]?.parentListId
        val others = activeSelectionCells(selection).filter { it != main && state.cells[it]?.parentListId != mainListId }
        if (others.isEmpty()) return emptyMap()
        val order = selectableVisibleOccurrences(state)
        val rowsOf = HashMap<CellId, MutableList<Int>>()
        order.forEachIndexed { index, row -> rowsOf.getOrPut(row.cellId) { ArrayList() } += index }
        val mainRow =
            order.indexOfFirst { it.cellId == main && it.renderVia == selection.renderVia }
                .takeIf { it >= 0 } ?: rowsOf[main]?.firstOrNull()
        val anchorRow =
            selection.rangeAnchor?.let { rowsOf[it] }?.minByOrNull { kotlin.math.abs(it - (mainRow ?: 0)) }
        return others.associateWith { cellId ->
            val rows = rowsOf[cellId].orEmpty()
            val row =
                when {
                    rows.isEmpty() || mainRow == null -> null
                    anchorRow != null ->
                        rows.firstOrNull { it in minOf(mainRow, anchorRow)..maxOf(mainRow, anchorRow) }
                            ?: rows.minByOrNull { kotlin.math.abs(it - mainRow) }
                    else -> rows.minByOrNull { kotlin.math.abs(it - mainRow) }
                }
            if (row != null) {
                order[row].renderVia
            } else {
                state.cells[cellId]?.parentListId?.let { state.lists[it]?.parentCellId }?.let { renderViaOf(state, it) }
            }
        }
    }

    /**
     * True when every cell in the active selection shares one parent list and occupies
     * a contiguous block of indices (PRD §3 Double Click & Drag).
     */
    fun isSequentialSelectionInSameList(state: SchedulerState, selection: SchedulerSelection): Boolean {
        val cellIds = activeSelectionCells(selection).filter { isSelectableCell(state, it) }
        if (cellIds.isEmpty()) return false
        val parentListId = state.cells[cellIds.first()]?.parentListId ?: return false
        if (cellIds.any { state.cells[it]?.parentListId != parentListId }) return false
        val list = state.lists[parentListId] ?: return false
        val indices = cellIds.map { list.cellIds.indexOf(it) }.sorted()
        if (indices.any { it < 0 }) return false
        return indices == (indices.first()..indices.last()).toList()
    }

    /**
     * Contiguous selection that can be drag-moved via double-click & drag (PRD §3). A single
     * selected cell qualifies — double-click & drag moves "the whole selection", which may be one
     * cell; the move vs. edit distinction comes from whether the pointer drags past the touch slop.
     */
    fun canDragMoveSelection(state: SchedulerState, selection: SchedulerSelection): Boolean =
        isSequentialSelectionInSameList(state, selection)

    /** Active selection in list order, or `null` when not sequential in one list. */
    fun orderedActiveSelectionInList(
        state: SchedulerState,
        selection: SchedulerSelection,
    ): Pair<CellListId, List<CellId>>? {
        if (!isSequentialSelectionInSameList(state, selection)) return null
        val cellIds = activeSelectionCells(selection).filter { isSelectableCell(state, it) }
        val parentListId = state.cells[cellIds.first()]!!.parentListId
        val list = state.lists[parentListId] ?: return null
        val ordered = list.cellIds.filter { it in cellIds }
        return parentListId to ordered
    }

    /**
     * Index in [listCellIds] (after removing [moving]) where the block should be inserted
     * relative to [targetCellId].
     */
    fun moveInsertIndex(
        listCellIds: List<CellId>,
        moving: Set<CellId>,
        targetCellId: CellId,
        insertBefore: Boolean,
    ): Int {
        val without = listCellIds.filter { it !in moving }
        val targetIdx = without.indexOf(targetCellId)
        if (targetIdx < 0) return without.size
        return if (insertBefore) targetIdx else targetIdx + 1
    }

    fun applyMoveCellsInList(
        state: SchedulerState,
        listId: CellListId,
        movingOrdered: List<CellId>,
        insertIndex: Int,
    ): SchedulerState {
        val list = state.lists[listId] ?: return state
        val moving = movingOrdered.toSet()
        val without = list.cellIds.filter { it !in moving }
        val clamped = insertIndex.coerceIn(0, without.size)
        val newIds = without.toMutableList()
        newIds.addAll(clamped, movingOrdered)
        val lists = state.lists + (listId to list.copy(cellIds = newIds))
        return state.copy(lists = lists)
    }

    /**
     * Parent task owning [listId] (its `childListId`); ROOT_TASK for the viewport list. User rule 2026-11-13 (*"If A becomes
     * the parent of B, but A is not a descendant of a root, there is no reason for A to automatically become a descendant
     * of a root"*): a sub-list no cell owns is the sub-list of a task that stands in no tree — read off its id, which a
     * sub-list takes from its task (`<task>/children`, `task-tree.md` § *A sub-list belongs to the task id*).
     */
    fun parentTaskIdOfList(state: SchedulerState, listId: CellListId): TaskId? {
        val list = state.lists[listId] ?: return null
        val parentCellId = list.parentCellId ?: return ownerOfCelllessSubList(state, listId) ?: WellKnownIds.ROOT_TASK
        return state.cells[parentCellId]?.taskId
    }

    /** The task whose sub-list [listId] is, read off the list's id, where that task names it as its own; else null. */
    fun ownerOfCelllessSubList(state: SchedulerState, listId: CellListId): TaskId? {
        val id = listId.value.removeSuffix(SUB_LIST_SUFFIX).takeIf { it != listId.value } ?: return null
        return TaskId(id).takeIf { state.tasks[it]?.childListId == listId }
    }

    /** What a task's sub-list id is made of: the task's id, then this. */
    const val SUB_LIST_SUFFIX: String = "/children"

    /** [taskId] together with every task reachable through its `childTaskIds` links. */
    fun descendantTaskIds(state: SchedulerState, taskId: TaskId): Set<TaskId> {
        val result = mutableSetOf<TaskId>()
        val stack = ArrayDeque(listOf(taskId))
        while (stack.isNotEmpty()) {
            val id = stack.removeLast()
            if (!result.add(id)) continue
            state.tasks[id]?.childTaskIds?.forEach { stack.addLast(it) }
        }
        return result
    }

    /**
     * [taskId] together with every task in its sub-tree, walked **structurally** through the shared child
     * lists (childListId → list cells → their taskId) rather than the denormalized [Task.childTaskIds],
     * which can be stale (see [isLeafTask]). Used by the Change Task filter so the "shared descendant"
     * check reflects the live tree. The `result.add` guard makes it safe against any existing cycles.
     *
     * [excludeCellId] is skipped during the walk: while a cell is in Edit Mode it is tentatively assigned
     * the candidate task, so it momentarily sits inside its own ancestors' sub-trees. Ignoring it keeps
     * the candidate from colliding with itself (its current tentative content must not constrain it).
     * Also what an expanded Search row's sub-tree can hold, for its cells' check boxes.
     */
    fun structuralSubtreeTaskIds(
        state: SchedulerState,
        taskId: TaskId,
        excludeCellId: CellId? = null,
    ): Set<TaskId> {
        val result = mutableSetOf<TaskId>()
        val stack = ArrayDeque(listOf(taskId))
        while (stack.isNotEmpty()) {
            val id = stack.removeLast()
            if (!result.add(id)) continue
            val childListId = state.tasks[id]?.childListId ?: continue
            val list = state.lists[childListId] ?: continue
            list.cellIds.forEach { cellId ->
                if (cellId != excludeCellId) state.cells[cellId]?.taskId?.let(stack::addLast)
            }
        }
        return result
    }

    /**
     * Whether [movingTaskId] (with its whole sub-tree) may be inserted into the list owning
     * [targetCellId] without breaking PRD constraints: 1 (a taskId cannot appear twice in one
     * list) or 2 (a taskId cannot equal one of its ancestors — that would create an infinite
     * mirrored cycle). [movingCells] are ignored in the duplicate check so a block move does not
     * collide with its own members. A null task (empty placeholder) is always movable.
     */
    fun canMoveTaskIntoList(
        state: SchedulerState,
        movingTaskId: TaskId?,
        targetListId: CellListId,
        targetCellId: CellId,
        movingCells: Set<CellId>,
    ): Boolean {
        if (movingTaskId == null) return true
        val list = state.lists[targetListId] ?: return false
        val existing =
            list.cellIds
                .filter { it !in movingCells }
                .mapNotNull { state.cells[it]?.taskId }
        if (movingTaskId in existing) return false
        // A task under its own descendant is allowed ([canAssignTaskId]) — but a MOVE of its last cells into its own
        // sub-tree would leave it nowhere the tree reaches: the row would vanish with everything under it.
        val targetParent = parentTaskIdOfList(state, targetListId)
        if (targetParent != null && targetParent in structuralSubtreeTaskIds(state, movingTaskId)) {
            val elsewhere = state.cells.values.any { it.taskId == movingTaskId && it.id !in movingCells && isPopulatedCell(state, it.id) }
            if (!elsewhere) return false
        }
        return true
    }

    /**
     * Move [movingOrdered] out of [sourceListId] and into [targetListId] at [insertIndex]. When the
     * two lists are the same this is a plain reorder. Cross-list moves re-point the cells'
     * `parentListId`, relink the moved tasks under the destination's parent task (and unlink the
     * ones no longer present in the source), then re-sort occurrences since depths changed.
     *
     * Because a task's `childListId` is shared by every cell pointing at it, inserting into (or
     * removing from) a list automatically mirrors the change across every expanded occurrence of
     * that list elsewhere (PRD §3 Double Click & Drag mirroring).
     */
    fun applyMoveCellsToList(
        state: SchedulerState,
        sourceListId: CellListId,
        movingOrdered: List<CellId>,
        targetListId: CellListId,
        insertIndex: Int,
    ): SchedulerState {
        if (sourceListId == targetListId) {
            return applyMoveCellsInList(state, sourceListId, movingOrdered, insertIndex)
        }
        val sourceList = state.lists[sourceListId] ?: return state
        val targetList = state.lists[targetListId] ?: return state
        val moving = movingOrdered.toSet()

        val newSource = sourceList.cellIds.filter { it !in moving }
        val clamped = insertIndex.coerceIn(0, targetList.cellIds.size)
        val newTarget = targetList.cellIds.toMutableList().also { it.addAll(clamped, movingOrdered) }

        val cells = state.cells.toMutableMap()
        for (id in movingOrdered) {
            val cell = cells[id] ?: continue
            cells[id] = cell.copy(parentListId = targetListId)
        }

        val lists =
            state.lists +
                (sourceListId to sourceList.copy(cellIds = newSource)) +
                (targetListId to targetList.copy(cellIds = newTarget))

        var working = state.copy(cells = cells, lists = lists)

        var tasks = working.tasks.toMutableMap()
        parentTaskIdOfList(working, targetListId)?.let { targetParent ->
            for (id in movingOrdered) {
                val taskId = working.cells[id]?.taskId ?: continue
                tasks = linkChildUnderParent(tasks, targetParent, taskId).toMutableMap()
            }
        }
        parentTaskIdOfList(working, sourceListId)?.let { sourceParent ->
            val remaining = newSource.mapNotNull { working.cells[it]?.taskId }.toSet()
            val removed =
                movingOrdered
                    .mapNotNull { working.cells[it]?.taskId }
                    .filter { it !in remaining }
                    .toSet()
            tasks[sourceParent]?.let { parent ->
                tasks[sourceParent] = parent.copy(childTaskIds = parent.childTaskIds - removed)
            }
        }
        working = working.copy(tasks = tasks)

        val resorted =
            working.tasks.mapValues { (_, task) ->
                task.copy(occurrences = sortOccurrences(working, task.occurrences))
            }
        return purgeOrphanTasks(working.copy(tasks = resorted))
    }

    /** Visible selectable cells from [fromCellId] through [toCellId] (inclusive). */
    fun visibleSelectionRange(
        visibleOrder: List<CellId>,
        fromCellId: CellId,
        toCellId: CellId,
    ): Set<CellId> {
        val a = visibleOrder.indexOf(fromCellId)
        val b = visibleOrder.indexOf(toCellId)
        if (a == -1 || b == -1) return setOf(fromCellId)
        val (from, to) = if (a <= b) a to b else b to a
        return visibleOrder.subList(from, to + 1).toSet()
    }

    /**
     * The displayed row immediately above/below the occurrence ([cellId] rendered under
     * [renderVia]). Resolving by occurrence — not just by [cellId] — is what makes "Down" land on
     * the row actually shown beneath the selected one when the same cell is mirrored under several
     * expanded parents. Falls back to the first occurrence of [cellId] when [renderVia] matches no
     * displayed row (e.g. a stale render-via).
     */
    fun neighborSelectableOccurrence(
        state: SchedulerState,
        cellId: CellId,
        renderVia: CellId?,
        direction: Int,
    ): VisibleOccurrence? {
        val order = selectableVisibleOccurrences(state)
        val exact = order.indexOfFirst { it.cellId == cellId && it.renderVia == renderVia }
        val index = if (exact >= 0) exact else order.indexOfFirst { it.cellId == cellId }
        if (index == -1) return null
        return order.getOrNull(index + direction)
    }

    fun firstSelectableChild(state: SchedulerState, cellId: CellId): CellId? {
        val cell = state.cells[cellId] ?: return null
        val taskId = cell.taskId ?: return null
        val childListId = state.tasks[taskId]?.childListId ?: return null
        return state.lists[childListId]
            ?.cellIds
            ?.firstOrNull { isSelectableCell(state, it) }
    }

    fun cellTreeDepth(state: SchedulerState, cellId: CellId): Int {
        var depth = 0
        var listId = state.cells[cellId]?.parentListId ?: return 0
        while (true) {
            val list = state.lists[listId] ?: break
            val parentCellId = list.parentCellId ?: break
            depth++
            val parentCell = state.cells[parentCellId] ?: break
            listId = parentCell.parentListId
        }
        return depth
    }

    fun sortOccurrences(state: SchedulerState, occurrences: List<CellId>): List<CellId> =
        occurrences.distinct().sortedWith(
            compareBy({ cellTreeDepth(state, it) }, { it.value }),
        )

    /**
     * PRD §5 Priority assignment: the absolute priority percentage of every task, as a fraction in
     * `[0,1]` (1.0 == 100%).
     *
     * A populated cell's priority weight blends its sub-list's weight columns (see
     * [cellPriorityWeight]); its local share is `cellWeight / Σ cellWeights of the populated cells`.
     * A task's absolute priority is the sum over all cells sharing its `taskId` (so a mirrored
     * sub-tree accumulates priority from each parent). The conceptual root holds 100%, so the MAIN
     * task — its only child — also resolves to 100% and seeds the top-down distribution. Empty
     * placeholder cells (no `taskId`) hold no priority.
     */
    /**
     * User rule 2026-11-16 ([TimeFormula]): [cell]'s weight in its first column at [atMillis] — its formula's value there,
     * never below 0, else (no formula, or none that reads as a number there) the constant it stores.
     */
    fun cellWeightAt(cell: org.example.project.scheduler.model.Cell, atMillis: Long): Double {
        val stored = cell.priorityWeights.getOrElse(0) { defaultWeightAt(0) }
        val formula = TimeFormula.parse(cell.weightFormula) ?: return stored
        return formula.at(atMillis)?.coerceAtLeast(0.0) ?: stored
    }

    /**
     * [task]'s minimum in minutes at [atMillis]: its minimum length target evolution's value there (user rule 2026-11-20,
     * [PresenceEvolutions.minimumAt]), else a formula an older build wrote on it (lifted into an evolution on decode), else
     * [Task.minimumMinutes].
     */
    fun minimumMinutesAt(state: SchedulerState, task: Task, atMillis: Long): Double {
        PresenceEvolutions.minimumAt(state, task, atMillis)?.let { return it }
        if (task.minimumFormula.isBlank() || FormulaCoherence.ignoresLegacyMinimum(state, task.id)) return task.minimumMinutes.toDouble()
        val formula = TimeFormula.parse(task.minimumFormula) ?: return task.minimumMinutes.toDouble()
        return formula.at(atMillis)?.coerceAtLeast(0.0) ?: task.minimumMinutes.toDouble()
    }

    /** Whether any weight or minimum of [state] is a formula that moves with time ([TimeFormula.Parsed.constant]). */
    fun hasMovingFormulas(state: SchedulerState): Boolean =
        parsedFormulas(state).any { !it.constant }

    /**
     * Every formula of the instant [state] holds, read: the weights', the minimums' an older build wrote, and the target
     * evolutions' (each as ONE formula, its periods included, [PresenceEvolutions.effectiveText], read as its target's —
     * a presence one may read `priority`, a minimum one `minimum`). The one list the timeline reads.
     */
    fun parsedFormulas(state: SchedulerState): List<TimeFormula.Parsed> =
        ((state.cells.values.map { it.weightFormula } + state.tasks.values.map { it.minimumFormula })
            .filter { it.isNotBlank() }.distinct().mapNotNull { TimeFormula.parse(it) } +
            state.presenceEvolutions.mapNotNull(PresenceEvolutions::parsed)).distinctBy { it.text }

    /** Every instant a formula of [state] may change pace at ([TimeFormula.Parsed.breakpoints]), in order. */
    fun formulaBreakpoints(state: SchedulerState): List<Long> =
        parsedFormulas(state)
            .flatMap { it.breakpoints }
            .distinct().sorted()

    /**
     * Whether [cellId] holds a real task for priority purposes: it points at a task whose title is not
     * blank. An empty placeholder (no `taskId`) holds none; so does a cell whose task was "deleted" by
     * clearing its title — the cell keeps its id and the task lingers blank (kept alive by its
     * panels/records), but it must not count toward a sub-list's priority divisor nor show a percentage.
     */
    internal fun isPopulatedCell(state: SchedulerState, cellId: CellId): Boolean {
        val taskId = state.cells[cellId]?.taskId ?: return false
        return state.tasks[taskId]?.title?.isNotBlank() == true
    }

    private class CycleMemo(val cells: Any, val lists: Any, val tasks: Any, val value: Set<TaskId>)

    private var cycleMemo: CycleMemo? = null

    /**
     * docs/general/DAG.md (user 2026-12-20): the tasks that are **one of their own ascendants** — on a cycle
     * of the tree (allowed since docs/general/window_row.md: any element a child of any element), a task under itself
     * included. The strongly connected parts of the parent graph, read once per tree.
     */
    fun tasksAmongTheirAscendants(state: SchedulerState): Set<TaskId> {
        cycleMemo?.let { m -> if (m.cells === state.cells && m.lists === state.lists && m.tasks === state.tasks) return m.value }
        val children = HashMap<TaskId, MutableSet<TaskId>>()
        val out = HashSet<TaskId>()
        for (cell in state.cells.values) {
            val t = cell.taskId ?: continue
            if (!isPopulatedCell(state, cell.id)) continue
            val p = parentTaskIdOfList(state, cell.parentListId) ?: continue
            if (p == t) out += t else children.getOrPut(p) { LinkedHashSet() } += t
        }
        // Tarjan, iterative: every part of more than one task is a cycle.
        val index = HashMap<TaskId, Int>()
        val low = HashMap<TaskId, Int>()
        val onStack = HashSet<TaskId>()
        val stack = ArrayDeque<TaskId>()
        var next = 0
        for (start in children.keys.toList()) {
            if (start in index) continue
            val work = ArrayDeque<Pair<TaskId, Iterator<TaskId>>>()
            index[start] = next; low[start] = next; next++
            stack.addLast(start); onStack += start
            work.addLast(start to children[start].orEmpty().iterator())
            while (work.isNotEmpty()) {
                val (v, it) = work.last()
                if (it.hasNext()) {
                    val w = it.next()
                    if (w !in index) {
                        index[w] = next; low[w] = next; next++
                        stack.addLast(w); onStack += w
                        work.addLast(w to children[w].orEmpty().iterator())
                    } else if (w in onStack) {
                        low[v] = minOf(low[v]!!, index[w]!!)
                    }
                } else {
                    work.removeLast()
                    work.lastOrNull()?.let { (u, _) -> low[u] = minOf(low[u]!!, low[v]!!) }
                    if (low[v] == index[v]) {
                        val part = ArrayList<TaskId>()
                        while (true) {
                            val w = stack.removeLast()
                            onStack -= w
                            part += w
                            if (w == v) break
                        }
                        if (part.size > 1) out += part
                    }
                }
            }
        }
        cycleMemo = CycleMemo(state.cells, state.lists, state.tasks, out)
        return out
    }

    /** [withEvolutions] false: the weights' answer alone, what a presence formula's `priority` reads ([PresenceEvolutions]). */
    fun absoluteTaskPriorities(state: SchedulerState, atMillis: Long? = null, withEvolutions: Boolean = true): Map<TaskId, Double> {
        // User rule 2026-11-16: a weight given as a formula of the instant is read at [atMillis] (null: now).
        val at by lazy { atMillis ?: org.example.project.scheduler.state.SchedulerReducer.clock.nowMillis() }
        val under = TaskLanes.underOf(state)
        val reader = priorityReader(state, under) { cellWeightAt(it, at) }
        val absolute = reader.under(under?.placement?.hosts.orEmpty())
        // The root task is left OUT of the answer. It is what every percentage is a share *of* — [absolute]
        // returns 1.0 for it so the walk terminates — not a row that holds a share of its own, and it only
        // reaches the cells' tasks at all because the PRD §2 root cell points at it. Returning it would put a
        // second 1.0 beside the tasks that divide that 1.0 up, so anything summing this map (the category
        // rules' solve, the tests that assert the leaves fill the tree) would count
        // the whole tree twice.
        val byWeights = (if (under == null) reader.tasks else reader.tasks + under.reached).asSequence().filterNot(::isRootTask).associateWith { absolute(it) }
        // User rule 2026-11-19: the presence ratio target evolutions in force at [at] — the one place they are read.
        return if (!withEvolutions || state.presenceEvolutions.isEmpty()) byWeights else PresenceEvolutions.adjust(state, byWeights, at)
    }

    /** What the DAG is chosen on ([TaskDag]): a weight given as a formula counts as the number beside it, since time passing changes no DAG. */
    internal fun nominalPriorities(state: SchedulerState, under: TaskLanes.Under, hosts: Map<TaskDag.Group, List<TaskId>>): (TaskId) -> Double =
        (under.nominal ?: priorityReader(state, under) { it.priorityWeights.getOrElse(0) { defaultWeightAt(0) } }.also { under.nominal = it }).under(hosts)

    /** The priorities, by where the groups of tasks stand in the DAG. */
    internal class PriorityReader(val tasks: Set<TaskId>, val under: (Map<TaskDag.Group, List<TaskId>>) -> (TaskId) -> Double)

    private fun priorityReader(state: SchedulerState, under: TaskLanes.Under?, formulaWeight: (org.example.project.scheduler.model.Cell) -> Double): PriorityReader {
        fun weightOf(cell: org.example.project.scheduler.model.Cell, c: Int): Double =
            if (c == 0 && cell.weightFormula.isNotBlank()) formulaWeight(cell) else cell.priorityWeights.getOrElse(c) { defaultWeightAt(c) }
        val cellsByTask = HashMap<TaskId, MutableList<CellId>>()
        for (cell in state.cells.values) {
            val taskId = cell.taskId ?: continue
            if (!isPopulatedCell(state, cell.id)) continue
            cellsByTask.getOrPut(taskId) { mutableListOf() }.add(cell.id)
        }

        // Per-list cache of (column absolute weights, per-column populated sums).
        // (of each category sub-list in it apart: [TaskLanes.sameGroup])
        fun groupOf(cell: org.example.project.scheduler.model.Cell): String? = under?.group?.get(cell.taskId)
        val listCache = HashMap<Pair<CellListId, String?>, Pair<List<Double>, List<Double>>>()
        fun listInfo(listId: CellListId, group: String?): Pair<List<Double>, List<Double>> =
            listCache.getOrPut(listId to group) {
                val list = state.lists[listId]
                val absW = columnAbsoluteWeights(list?.weightColumns ?: listOf(1.0))
                val populated =
                    list?.cellIds?.filter { isPopulatedCell(state, it) && (under == null || groupOf(state.cells.getValue(it)) == group) }.orEmpty()
                val colSums =
                    absW.indices.map { c ->
                        populated.sumOf { weightOf(state.cells[it]!!, c) }
                    }
                absW to colSums
            }

        fun cellWeight(cell: org.example.project.scheduler.model.Cell): Double {
            val (absW, colSums) = listInfo(cell.parentListId, groupOf(cell))
            var w = 0.0
            for (c in absW.indices) {
                val sum = colSums[c]
                if (sum == 0.0) continue
                w += (weightOf(cell, c) / sum) * absW[c]
            }
            return w
        }

        // Σ of populated cells' weights in a list collapses to Σ of the columns' absolute weights
        // (over columns with a non-zero sum), since each column's values sum back to its own total.
        fun listWeightSum(listId: CellListId, group: String?): Double {
            val (absW, colSums) = listInfo(listId, group)
            return absW.indices.sumOf { c -> if (colSums[c] > 0.0) absW[c] else 0.0 }
        }

        // `docs/general/DAG.md` (user 2026-12-20): *"If T is also one of its ascendants, its priority, if
        // unpinned, is 0"* — and so is every share taken through it.
        val none = tasksAmongTheirAscendants(state).filter { t -> state.relativePriorityPins.none { (key, cells) -> key.taskId == t && cells.isNotEmpty() } }

        return PriorityReader(cellsByTask.keys) { hosts ->
        val memo = HashMap<TaskId, Double>()
        val visiting = HashSet<TaskId>()
        for (t in none) memo[t] = 0.0

        fun absolute(taskId: TaskId): Double {
            if (taskId == WellKnownIds.ROOT_TASK) return 1.0
            memo[taskId]?.let { return it }
            if (!visiting.add(taskId)) return 0.0 // cycle guard (constraints forbid real cycles)
            var sum = 0.0
            // `docs/general/DAG.md`: a task under no other gets its time from the tasks that are its categories.
            val byCategories = under?.byCategories(taskId) == true
            if (byCategories) sum = TaskLanes.priorityByCategories(under!!, taskId, hosts, ::absolute)
            else for (cellId in cellsByTask[taskId].orEmpty()) {
                val cell = state.cells[cellId] ?: continue
                val totalWeight = listWeightSum(cell.parentListId, groupOf(cell))
                if (totalWeight == 0.0) continue
                val parent = parentTaskIdOfList(state, cell.parentListId) ?: continue
                val room = if (under == null) absolute(parent) else TaskLanes.partInTree(under, parent, groupOf(cell), hosts, ::absolute)
                sum += room * (cellWeight(cell) / totalWeight)
                if (under != null && under.pins.isNotEmpty()) sum += under.neededBy(listOf(taskId), parent, ::absolute)
            }
            visiting.remove(taskId)
            memo[taskId] = sum
            return sum
        }
        ::absolute
        }
    }

    // ----- The tasks the tree holds ------------------------------------------------------------

    /**
     * Every task the tree actually holds: the **populated** cells' tasks, counted off `state.cells` as
     * [absoluteTaskPriorities] and [RelativePriority.occurrenceChains] count them. A task "deleted" by blanking
     * its title (PRD §4) is not held even while its records keep it alive, and a *detached parent* — titled, but
     * with no cell pointing at it — is not held either.
     *
     * **"Not in the tree" is [firstTaskOccurrences], not "has no cell",** and the two differ for a reason that is
     * easy to miss: a detached parent keeps its whole **sub-tree** alive (that is what assigning its id back
     * restores), so the tasks inside it still have cells — cells the tree cannot display anywhere, since nothing
     * reachable from the root descends into that sub-list. Membership is therefore this walk, so the answer is
     * exactly the set of tasks whose "go to task" (PRD §4) / "go to task tree" (PRD §8) has somewhere to go.
     */
    fun tasksInTree(state: SchedulerState): Set<TaskId> {
        val inTree = firstTaskOccurrences(state)
        val held = LinkedHashSet<TaskId>()
        for (cell in state.cells.values) {
            val taskId = cell.taskId ?: continue
            if (taskId in inTree && isPopulatedCell(state, cell.id)) held += taskId
        }
        return held
    }

    // ----- The period edit window (a kind of restrictive period, and who may work through it) ----

    /**
     * One row of the **period edit window**: a task, and its resilience to the kind that window is about.
     *
     * The window is the other half of the task edit window's resilience section, read the other way round —
     * that section is *one task, every kind*, this is *one kind, every task*. Both read
     * [PeriodKinds.resilienceFor], so neither can invent a value the other disagrees with.
     */
    data class PeriodKindTaskRow(
        val taskId: TaskId,
        val title: String,
        val resilience: Double,
    )

    /**
     * Every task the period edit window lists for [kind], ordered by title (then id, so the order is total).
     *
     * The rows are the **schedulable leaves** of [tasksInTree], and only those: a resilience says where a
     * task may be *placed*, and a parent task is a grouping the scheduler never places (the task edit window
     * shows it no resilience section for the same reason). Offering a parent a value would be offering to
     * write a number nothing reads.
     */
    fun periodKindTaskRows(state: SchedulerState, kind: String): List<PeriodKindTaskRow> =
        tasksInTree(state)
            .filter { isLeafTask(state, it) }
            .map { taskId ->
                PeriodKindTaskRow(
                    taskId = taskId,
                    title = state.tasks[taskId]?.title.orEmpty(),
                    resilience = state.tasks[taskId]?.resilienceFor(kind)
                        ?: PeriodKinds.defaultResilience(kind),
                )
            }
            .sortedWith(compareBy({ it.title.lowercase() }, { it.taskId.value }))

    /**
     * The value the period edit window's bulk field shows for [selected]: the resilience they **all** share,
     * or `null` where they do not agree — which the window draws as a blank field, exactly as asked.
     *
     * `null` for an empty selection too, which is the same answer by another route: with nothing selected
     * there is no field at all.
     */
    fun commonResilience(rows: List<PeriodKindTaskRow>, selected: Set<TaskId>): Double? {
        var common: Double? = null
        for (row in rows) {
            if (row.taskId !in selected) continue
            if (common == null) common = row.resilience
            else if (common != row.resilience) return null
        }
        return common
    }

    // ----- The rule state over time (user rule 2026-11-16) -----------------------------------------

    /**
     * User rule 2026-11-16: *"In a task element, the user can define the evolution of its presence ratio target and its
     * minimum length target with any mathematical formula."* **The rule state at [atMillis]**: [leaves] with the
     * priorities their weights' formulas give there ([absoluteTaskPriorities] at the instant), the minimums theirs give
     * ([minimumMinutesAt], in millis, not rounded to a minute), their resilience and their sets — in the tie-break order
     * (`docs/scheduler_score.md` § *Ties*: the highest priority, then the title). It replaces the dated task trees'
     * blend: a tree is a task, and what moves is a task's own number.
     */
    fun ruleStateAt(state: SchedulerState, leaves: List<TaskId>, atMillis: Long): List<PlanTask> {
        val priorities = absoluteTaskPriorities(state, atMillis)
        val ids = leaves.toHashSet()
        val goals = UserGoals.of(state)
        return leaves.map { id ->
            val task = state.tasks[id]
            PlanTask(
                id = id,
                priority = priorities[id] ?: 0.0,
                minimumMillis = ((task?.let { minimumMinutesAt(state, it, atMillis) } ?: 0.0) * MILLIS_PER_MINUTE).roundToLong(),
                resilience = task?.resilience.orEmpty(),
                credits = fulfilmentCredits(state.tasks, id, ids),
            ).let { UserGoals.applyTo(state, goals, it) }
        }.sortedWith(compareByDescending<PlanTask> { it.priority }.thenBy { state.tasks[it.id]?.title.orEmpty() })
    }

    /**
     * The rule state as the fill walks it ([ScheduleFill.RuleStates]) where a formula moves: its pieces end at the
     * formulas' dates ([formulaBreakpoints]); a piece is MOVING where some formula's value differs across it, and is
     * then decided run by run, each under the rule state at its own instant.
     */
    private class FormulaTimeline(
        val state: SchedulerState, val leaves: List<TaskId>,
        /** What the user's rules make of a task's own settings ([UserRules.periodsOfTasks]). */
        val ruled: (PlanTask) -> PlanTask = { it },
    ) : ScheduleFill.RuleStates {
        private val breakpoints = formulaBreakpoints(state)
        private val formulas =
            parsedFormulas(state).filterNot { it.constant }

        override fun at(x: Long): List<PlanTask> = ruleStateAt(state, leaves, x).map(ruled)

        override fun nextChange(x: Long): Long? = breakpoints.firstOrNull { it > x }

        override fun movingAt(x: Long): Boolean {
            val end = nextChange(x) ?: (x + 366L * 86_400_000L)
            // Read at both ends and the middle of the piece: a formula smooth between its dates moves across it
            // exactly when these differ (a ramp flat before its start, flat after its end, reads alike).
            val probes = listOf(x, x + (end - x) / 2, end - 1)
            // A formula reading the task's own value (`priority`, `minimum`) is probed as for a task whose value is 1
            // (with none, it reads as no number at every probe and would never move).
            return formulas.any { f -> probes.map { f.at(it, 1.0) }.distinct().size > 1 }
        }
    }

    /**
     * Whether the rule state changes anywhere in `[fromMillis, untilMillis)`: a formula's date inside it (a switch, or a
     * ramp starting or ending) or a piece over which a formula moves.
     */
    private fun ruleStateChangesWithin(state: SchedulerState, fromMillis: Long, untilMillis: Long): Boolean {
        if (!hasMovingFormulas(state)) return false
        val timeline = FormulaTimeline(state, emptyList())
        if (timeline.nextChange(fromMillis)?.let { it < untilMillis } == true) return true
        return timeline.movingAt(fromMillis)
    }

    // ----- PRD §9 Scheduler -------------------------------------------------------------------

    /**
     * The task's *done* periods at [nowMillis] for scheduling purposes: its recorded sessions plus
     * any manual calendar entries assigned to it (PRD §8 uniform blocks — a manually-placed block in
     * the past counts as time spent, exactly like a record). Each period is clipped to end at
     * [nowMillis] and only periods that started before `now` are kept, so a future/ongoing block
     * contributes only its elapsed part. This is what makes a task that was over-served via manual
     * past blocks no longer be re-picked (PRD §9).
     */
    fun pastPeriodsForTask(state: SchedulerState, taskId: TaskId, nowMillis: Long): List<TaskTimeRange> {
        return calendarBoxesOfTask(state, taskId)
            .filter { it.startEpochMillis < nowMillis }
            .map { TaskTimeRange(it.startEpochMillis, minOf(it.endEpochMillis, nowMillis)) }
            .toList()
    }

    /**
     * The task's **boxes on the calendar**: its banked records ([Task.record]) and every panel placed for it —
     * the scheduler's and the user's alike. The one statement of which boxes are a task's: the scheduler's past
     * ([pastPeriodsForTask]) and the Search window's calendar filters ([calendarBoxesByTask]) both read it.
     */
    fun calendarBoxesOfTask(state: SchedulerState, taskId: TaskId): Sequence<TaskTimeRange> {
        val recorded = state.tasks[taskId]?.record.orEmpty().asSequence()
        val panels = state.panels.asSequence()
            .filter { it.taskId == taskId }
            .map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
        return recorded + panels
    }

    /**
     * [calendarBoxesOfTask] for every task at once, in one pass over the panels — what a filter over every task
     * reads, instead of one walk of the panels per task. [panels]: the state's, or with what repeats where the filter looks.
     */
    fun calendarBoxesByTask(state: SchedulerState, panels: List<TaskPanel> = state.panels): Map<TaskId, List<TaskTimeRange>> {
        val boxes = HashMap<TaskId, MutableList<TaskTimeRange>>()
        for (task in state.tasks.values) if (task.record.isNotEmpty()) boxes.getOrPut(task.id) { mutableListOf() }.addAll(task.record)
        for (panel in panels) {
            val taskId = panel.taskId ?: continue
            boxes.getOrPut(taskId) { mutableListOf() }.add(TaskTimeRange(panel.startEpochMillis, panel.endEpochMillis))
        }
        return boxes
    }

    /** Whether any cell in the tree currently points at [taskId] (i.e. the task is still in the tree). */
    fun taskHasCells(state: SchedulerState, taskId: TaskId): Boolean =
        state.cells.values.any { it.taskId == taskId }

    /**
     * PRD §4/§8: whether the **timeline still holds** [taskId] — a banked record of a period the user spent
     * on it ([Task.record], §9's bank) or a block the user placed for it by hand ([isUserPlaced]).
     *
     * The question the Change Task menu asks before offering "New task" at all ([changeTaskMenuEntries]):
     * picking that row points the cell at a fresh id and leaves this one behind, which is worth offering
     * exactly when the id has a past to be left behind with — and it is the same history [purgeOrphanTasks]
     * keeps the abandoned id alive on, which is what brings it back as a row of that very menu.
     *
     * The scheduler's own reading of a task's past ([pastPeriodsForTask]) clips to an instant and counts
     * every panel; this one takes no `nowMillis` on purpose. It sits on the per-keystroke edit path, where a
     * `now` argument would re-walk the whole menu on every display resample (`display-hot-path.md`) — and
     * the AUTO panels it would then count are the schedule's own future, which all but every scheduled leaf
     * has, so the menu would be back to showing always. A user-placed block still ahead of the now-line
     * counts, and is the one place the two readings differ.
     */
    fun taskHasTimelineHistory(state: SchedulerState, taskId: TaskId): Boolean =
        state.tasks[taskId]?.record?.isNotEmpty() == true ||
            state.panels.any { it.taskId == taskId && isUserPlaced(it) } || state.hiddenPanels.any { it.panel.taskId == taskId }

    /**
     * PRD §4: a **detached parent** — a titled task no cell points at anymore that still owns a populated
     * sub-list. Re-pointing a cell at another task id does NOT delete the task it left: the sub-tree belongs
     * to the *task id*, not to the cell, so the task survives cell-less with its children and the Change Task
     * menu keeps offering it (with no path to show, it is labelled by its child titles — PRD §4
     * *Presentation*). Assigning that id back to any cell brings the whole sub-tree back, exactly as it
     * already does for a task that kept a second occurrence elsewhere.
     *
     * The escape hatch is the **title**: emptying a cell (PRD §4 *Deletion*) blanks its task's title, and a
     * blank-titled task is never detached-parent, so "delete" still deletes the sub-tree. That is also what
     * keeps a peer's deletion sticking through [org.example.project.scheduler.sync.SnapshotMerge] — the
     * merged task is either gone or blank-titled, never a retained parent.
     */
    fun isDetachedParentTask(state: SchedulerState, taskId: TaskId): Boolean =
        isDetachedParentTask(state, taskId, taskIdsWithCells(state))

    /** All task ids some cell points at — [taskHasCells] for every task at once, in one pass. */
    private fun taskIdsWithCells(state: SchedulerState): Set<TaskId> =
        state.cells.values.mapNotNullTo(HashSet()) { it.taskId }

    /**
     * [isDetachedParentTask] against a [taskIdsWithCells] set built once — the GC passes below ask it of every
     * task, and scanning the cells per task would make an ordinary edit O(tasks × cells).
     */
    private fun isDetachedParentTask(
        state: SchedulerState,
        taskId: TaskId,
        taskIdsWithCells: Set<TaskId>,
    ): Boolean {
        if (isRootTask(taskId)) return false
        if (taskId in taskIdsWithCells) return false
        val task = state.tasks[taskId] ?: return false
        if (task.title.isBlank()) return false
        val list = task.childListId?.let { state.lists[it] } ?: return false
        return list.cellIds.any { state.cells[it]?.taskId != null }
    }

    /**
     * PRD §9: a task is *schedulable* only when it has no child task — the scheduler picks the leaves
     * of the tree (a parent task is just a grouping; its actual work lives in its children).
     *
     * "Has a child task" is decided structurally: does the task's shared child list hold any populated
     * cell? This is the source of truth — note every *titled* task is given a `childListId` (with an
     * empty placeholder) on creation, so `childListId != null` does NOT mean it has children, and the
     * denormalized [Task.childTaskIds] is only updated for freshly-typed children (not for every way a
     * child can appear), so it can be stale. The [Task.childTaskIds] check is kept as a fast path.
     */
    fun isLeafTask(state: SchedulerState, taskId: TaskId): Boolean = isLeafInTree(state, taskId) && !TaskLanes.isGrouping(state, taskId)

    /** [isLeafTask] by the task tree alone, the tasks it is a category of ([TaskLanes]) left aside. */
    internal fun isLeafInTree(state: SchedulerState, taskId: TaskId): Boolean {
        val task = state.tasks[taskId] ?: return true
        if (task.childTaskIds.isNotEmpty()) return false
        val childListId = task.childListId ?: return true
        val list = state.lists[childListId] ?: return true
        return list.cellIds.none { state.cells[it]?.taskId != null }
    }

    /**
     * `docs/scheduler/calendar requirements.md` § *width sharing*: *"A task that has task children doesn't have a block on
     * the calendar (even if scheduled)."* — [panels] without those of such a task. A reminder's tag and a period stay.
     */
    fun panelsWithABlock(state: SchedulerState, panels: List<TaskPanel>): List<TaskPanel> {
        val leaf = HashMap<TaskId, Boolean>()
        fun hasBlock(panel: TaskPanel): Boolean {
            val taskId = panel.taskId ?: return true
            return panel.chore || panel.isRestrictivePeriod || leaf.getOrPut(taskId) { isLeafTask(state, taskId) }
        }
        return if (panels.all(::hasBlock)) panels else panels.filter(::hasBlock)
    }

    /**
     * `calendar requirements.md` § *Width sharing*: *"A task P present that is in the categories list of another task C present in equal or
     * more percentage than P doesn't have a block on the calendar"* — where that is over `[fromMillis, toMillis]`, for a block of each task
     * P at the percentage asked. [panels] and what was lived.
     */
    fun underItsCategorized(state: SchedulerState, panels: List<TaskPanel>, fromMillis: Long, toMillis: Long): (TaskId, Double) -> List<TaskTimeRange> {
        if (!TaskLanes.any(state)) return { _, _ -> emptyList() }
        val of = TaskLanes.categorizedIn(state)
        val named = of.values.flatten().toHashSet()
        val there = HashMap<TaskId, MutableList<Pair<TaskTimeRange, Double>>>()
        for (p in panels) {
            val id = p.taskId ?: continue
            if (id !in named || p.chore || p.isRestrictivePeriod || p.endEpochMillis <= fromMillis || p.startEpochMillis >= toMillis) continue
            there.getOrPut(id) { ArrayList() } += TaskTimeRange(p.startEpochMillis, p.endEpochMillis) to (p.presence ?: 1.0)
        }
        for (id in named) for (r in state.tasks[id]?.record.orEmpty()) {
            if (r.endEpochMillis > fromMillis && r.startEpochMillis < toMillis) there.getOrPut(id) { ArrayList() } += r to 1.0
        }
        val known = HashMap<Pair<TaskId, Double>, List<TaskTimeRange>>()
        return { task, presence ->
            known.getOrPut(task to presence) {
                mergeOccupied(of[task].orEmpty().flatMap { c -> there[c].orEmpty().filter { it.second >= presence - WidthShares.EPS }.map { it.first } })
            }
        }
    }

    /** [panels] without what [under] hides of them ([underItsCategorized]). */
    fun withoutCategoriesUnder(panels: List<TaskPanel>, under: (TaskId, Double) -> List<TaskTimeRange>): List<TaskPanel> {
        fun hiding(p: TaskPanel): List<TaskTimeRange> =
            if (p.taskId == null || p.chore || p.isRestrictivePeriod) emptyList()
            else under(p.taskId, p.presence ?: 1.0).filter { it.startEpochMillis < p.endEpochMillis && p.startEpochMillis < it.endEpochMillis }
        return if (panels.all { hiding(it).isEmpty() }) panels else panels.flatMap { it.minus(hiding(it)) }
    }

    /**
     * Where a task with sub-tasks is on the timeline by itself over `[fromMillis, toMillis]` — its blocks among [panels], and what
     * it did before it had them: what [panelsWithABlock] leaves undrawn, and is no "Inactivity" for that.
     */
    fun undrawnWork(state: SchedulerState, fromMillis: Long, toMillis: Long, panels: List<TaskPanel> = state.panels): List<TaskTimeRange> {
        val leaf = HashMap<TaskId, Boolean>()
        fun isParent(taskId: TaskId): Boolean = !leaf.getOrPut(taskId) { isLeafTask(state, taskId) }
        val blocks =
            panels.filter { p ->
                p.endEpochMillis > fromMillis && p.startEpochMillis < toMillis && !p.chore && !p.isRestrictivePeriod &&
                    p.taskId?.let(::isParent) == true
            }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
        val done =
            state.tasks.values.filter { it.record.isNotEmpty() && isParent(it.id) }
                .flatMap { t -> t.record.filter { it.endEpochMillis > fromMillis && it.startEpochMillis < toMillis } }
        return if (blocks.isEmpty() && done.isEmpty()) emptyList() else mergeOccupied(blocks + done)
    }

    /**
     * PRD §9: the *schedulable leaf* tasks — leaves of the tree ([isLeafTask]) that are real, titled
     * tasks still in the tree. Empty placeholders, the root task, tasks no longer pointed at by any
     * cell (kept only for their record, PRD §4/§8), and **blank-titled tasks** (a cell emptied to "delete"
     * the task keeps its id and lingers while panels/records still point at it) are all excluded.
     */
    fun schedulableLeaves(state: SchedulerState): List<TaskId> =
        state.tasks.keys.filter { isPlaceableTask(state, it) && state.tasks[it]?.title?.isNotBlank() == true }

    /** Those of [schedulableLeaves] the plan lays one after another; the others are laid over them ([TaskLanes]). */
    fun mainLeaves(state: SchedulerState): List<TaskId> {
        val lanes = TaskLanes.of(state) ?: return schedulableLeaves(state)
        return schedulableLeaves(state).filterNot(lanes::isOver)
    }

    /**
     * Whether [taskId] is a task the scheduler can hand time to by where it lives: a cell of the tree holds it, or — with
     * no path at all — its set of tasks ([Task.fulfilment], user rule 2026-10-03) makes it worth time.
     */
    fun isInTreeOrFulfils(state: SchedulerState, taskId: TaskId): Boolean =
        taskHasCells(state, taskId) || state.tasks[taskId]?.fulfilment?.isNotEmpty() == true || TaskLanes.isPlannedByCategories(state, taskId)

    // The §9 pick is the best-score continuation ([fillSchedule] / [ScheduleFill]); the §8 manual-add
    // pick is [manualAddTaskId]. The EDF-era helpers `edfPeriodMillis` / `nextTask` were deleted with that
    // fill — they scored a static period `T = m / p`, which no longer predicts anything the scheduler does.

    private const val MILLIS_PER_MINUTE: Long = 60_000L

    /**
     * How many instructions [describeScheduleRules] spells before it says how many more there are. The rule
     * list is finite by construction but its LENGTH follows the horizon, and this text is held in RAM for the
     * last several runs (see [SchedulerRunRules]).
     */
    private const val MAX_DESCRIBED_RULES: Int = 500

    // ----- PRD §8 manual calendar entries -----------------------------------------------------

    /** PRD §8: a manually dragged/resized calendar block never collapses below this length. */
    const val MIN_MANUAL_ENTRY_MILLIS: Long = 60_000L

    /**
     * How long an element at a single point ("A at x", `docs/scheduler/scheduler requirements.md`) is on the calendar: the
     * shortest time it holds. It covers the instant it is at, and cuts there what it keeps out.
     */
    const val POINT_MILLIS: Long = 1L

    /** Whether [startMillis, endMillis) is a single point: stated as one (its end is its start), or as it is held ([POINT_MILLIS]). */
    fun isPoint(startMillis: Long, endMillis: Long): Boolean = endMillis - startMillis in 0L..POINT_MILLIS

    /** Where a block stated over [startMillis, endMillis] ends: a point is one, and anything else at least [MIN_MANUAL_ENTRY_MILLIS] long. */
    fun placedEnd(startMillis: Long, endMillis: Long): Long =
        if (isPoint(startMillis, endMillis)) startMillis + POINT_MILLIS else maxOf(endMillis, startMillis + MIN_MANUAL_ENTRY_MILLIS)

    /**
     * PRD §7 **the switch entry**: how long the block both switch chords lay at the now-line is —
     * **epsilon**, and deliberately not a length anybody chose.
     *
     * The entry's whole job is to say *this task, from here*; **how long** is the scheduler's answer and must
     * not be pre-empted by the press. A second is the smallest span that is unambiguously a period and not a
     * rounding artefact, and far below anything the calendar can draw or the score can be distorted by (it
     * is served time like any other, so a span this size moves no lag measurably).
     *
     * What then makes the panel a *usable* length is the fill, not this: the request the same press records
     * ([org.example.project.scheduler.model.ForcedTaskStart]) makes the task the first run after the seed, and
     * the seed and that run are ONE panel on the score's clock, so criterion 2 (`docs/scheduler_score.md`)
     * charges its shortfall until it reaches the task's minimum — the soft *Minimum Execution Time* goal.
     */
    const val SWITCH_ENTRY_MILLIS: Long = 1_000L

    /**
     * **`d`** — *"a program would simply read the rules, set
     * this alternative task starting at [$now line$, $now line$+d], with d defined beforehand (like 10 minutes), and run
     * the scheduler again with this new schedule"*. What "Switch task" lays the rules' alternative for.
     */
    const val ALTERNATIVE_SCHEDULE_MILLIS: Long = 10L * 60L * 1000L

    /**
     * PRD §8 "∞" period bound: the instant a hand-added no-screen / inactivity period **open into the past**
     * begins at (1900-01-01T00:00Z), and [OPEN_FUTURE_MILLIS] the one an open-ended period runs to
     * (2200-01-01T00:00Z).
     *
     * A real instant rather than `Long.MIN_VALUE`/`MAX_VALUE` on purpose: every consumer of a panel's bounds
     * does ordinary arithmetic on them (`end - start`, `start + MIN_MANUAL_ENTRY_MILLIS`, the day clipping),
     * and a saturating sentinel would overflow the first of those. These two are far enough outside any
     * calendar the user can reach that the period covers "everything", and near enough that no sum overflows.
     * They are only ever *recognized* by [isOpenPast] / [isOpenFuture] — which is what makes the bubble and the
     * period editor print "∞" instead of a wall-clock time.
     */
    const val OPEN_PAST_MILLIS: Long = -2_208_988_800_000L

    /** PRD §8 "∞" period bound, the future side. See [OPEN_PAST_MILLIS]. */
    const val OPEN_FUTURE_MILLIS: Long = 7_258_118_400_000L

    /** PRD §8: true when [millis] is the open-into-the-past "∞" bound (or beyond it). */
    fun isOpenPast(millis: Long): Boolean = millis <= OPEN_PAST_MILLIS

    /** PRD §8: true when [millis] is the open-into-the-future "∞" bound (or beyond it). */
    fun isOpenFuture(millis: Long): Boolean = millis >= OPEN_FUTURE_MILLIS

    /**
     * PRD §8 Manual add: the task chosen by the calendar's right-click "add a task" action — the one
     * with the biggest absolute priority percentage, breaking ties alphabetically by title (the
     * first in alphabetic order wins). Excludes the root task, tasks no longer in the tree,
     * blank-titled (emptied) tasks, and non-leaf tasks (the calendar schedules only leaves, PRD §8).
     * Returns null when there is no real task to add.
     */
    fun manualAddTaskId(state: SchedulerState): TaskId? {
        val absolute = absoluteTaskPriorities(state)
        val candidates =
            state.tasks.keys.filter { isPlaceableTask(state, it) && state.tasks[it]?.title?.isNotBlank() == true }
        if (candidates.isEmpty()) return null
        // minWith over (priority desc, title asc): the minimum is the highest priority, and on a tie
        // the alphabetically-first title.
        return candidates.minWith(
            compareByDescending<TaskId> { absolute[it] ?: 0.0 }
                .thenBy { state.tasks[it]?.title.orEmpty() },
        )
    }

    /**
     * PRD §9: a panel the §9 auto fill must treat as a fixed obstacle — a user-pinned panel. Reminder
     * tags (PRD §14, [TaskPanel.chore]) are explicitly NOT obstacles: they have no spanning time, so the
     * auto fill flows straight through them (they are kept across a fill, but never block or shorten it).
     */
    fun isSchedulerFixed(panel: TaskPanel): Boolean = panel.pinned

    /**
     * PRD §10 New Task: the earliest **fixed** panel (pinned or chore, [isSchedulerFixed]) that starts
     * strictly after [cursor], or null when none. A freshly scheduled auto panel is reduced so it ends no
     * later than this, so it never overlaps a fixed panel (only fixed panels constrain the auto fill).
     */
    fun nextPinnedStartAfter(panels: List<TaskPanel>, cursor: Long): Long? =
        panels.asSequence()
            .filter { isSchedulerFixed(it) && it.startEpochMillis > cursor }
            .minOfOrNull { it.startEpochMillis }

    /** Merge [ranges] into sorted, disjoint occupied blocks; touching or overlapping ranges fuse. */
    /**
     * [ranges] cut to `[from, to)`, empty pieces dropped. With [sorted] (sorted and disjoint, as [mergeOccupied] returns
     * them) only the overlapping slice is visited: a fill clips the stretches held at the line under every break ahead
     * to each of its runs, and scanning them all was runs × breaks (2026-11-30).
     */
    fun clipSorted(ranges: List<TaskTimeRange>, from: Long, to: Long, sorted: Boolean): List<TaskTimeRange> {
        if (ranges.isEmpty()) return emptyList()
        val first =
            if (!sorted) 0
            else {
                var lo = 0
                var hi = ranges.size
                while (lo < hi) {
                    val mid = (lo + hi) ushr 1
                    if (ranges[mid].endEpochMillis <= from) lo = mid + 1 else hi = mid
                }
                lo
            }
        val out = ArrayList<TaskTimeRange>()
        for (k in first until ranges.size) {
            val span = ranges[k]
            if (sorted && span.startEpochMillis >= to) break
            val piece = TaskTimeRange(maxOf(span.startEpochMillis, from), minOf(span.endEpochMillis, to))
            if (piece.endEpochMillis > piece.startEpochMillis) out += piece
        }
        return out
    }

    fun mergeOccupied(ranges: List<TaskTimeRange>): List<TaskTimeRange> {
        if (ranges.isEmpty()) return emptyList()
        val sorted = ranges.sortedBy { it.startEpochMillis }
        val merged = mutableListOf(sorted.first())
        for (range in sorted.drop(1)) {
            val last = merged.last()
            if (range.startEpochMillis <= last.endEpochMillis) {
                // Touching/overlapping → extend the current block (PRD §8 "consecutive tasks" group).
                merged[merged.lastIndex] =
                    last.copy(endEpochMillis = maxOf(last.endEpochMillis, range.endEpochMillis))
            } else {
                merged.add(range)
            }
        }
        return merged
    }

    /**
     * Subtract [regions] from each of [ranges], returning the surviving sub-ranges (sorted per input range,
     * split where a region carves out a middle piece, dropped where a region fully covers it). Pure and used
     * to keep the §15 "Inactivity" bands from overlapping the §17 "Sleep" bands — a sleep window is already
     * labelled Sleep, so the pause underneath it is not also drawn as Inactivity. Zero-length remnants are
     * dropped.
     */
    /**
     * The user, 2026-10-08: *"when held the block always remembers its length while avoiding appearing where it would
     * break the requirements … If the user drags a task panel into a 15min screen break that is in the future, then
     * the 15min break retracts the held task panel, which comes out on the other side to keep its length."*
     *
     * **The span a held block of [lengthMillis] put at [startMillis] takes**: from the first instant at or after the
     * start that is not [refused], on until it has stood for its whole length outside the refused stretches. With
     * nothing refused in the way it is `[start, start + length]`; begun inside a refused stretch it starts where that
     * one ends; crossing one it ends that much later. One span, with the refused stretches inside it — the drawing
     * cuts those out, the block stays one object.
     */
    fun spanKeepingLength(startMillis: Long, lengthMillis: Long, refused: List<TaskTimeRange>): TaskTimeRange {
        var cursor = startMillis
        var remaining = lengthMillis
        var first: Long? = null
        for (hole in mergeOccupied(refused)) {
            if (hole.endEpochMillis <= cursor) continue
            if (hole.startEpochMillis >= cursor + remaining) break
            val before = maxOf(0L, hole.startEpochMillis - cursor)
            if (before > 0L && first == null) first = cursor
            remaining -= before
            cursor = hole.endEpochMillis
        }
        return TaskTimeRange(first ?: cursor, cursor + remaining)
    }

    /** How long [range] stands outside the [refused] stretches — the length a held block remembers ([spanKeepingLength]). */
    fun standingLength(range: TaskTimeRange, refused: List<TaskTimeRange>): Long =
        subtractRegions(listOf(range), refused).sumOf { it.endEpochMillis - it.startEpochMillis }

    fun subtractRegions(ranges: List<TaskTimeRange>, regions: List<TaskTimeRange>): List<TaskTimeRange> {
        if (regions.isEmpty()) return ranges.filter { it.endEpochMillis > it.startEpochMillis }
        val cuts = mergeOccupied(regions)
        val result = mutableListOf<TaskTimeRange>()
        for (range in ranges) {
            var cursor = range.startEpochMillis
            val end = range.endEpochMillis
            for (cut in cuts) {
                if (cut.endEpochMillis <= cursor) continue
                if (cut.startEpochMillis >= end) break
                if (cut.startEpochMillis > cursor) result += TaskTimeRange(cursor, cut.startEpochMillis)
                cursor = maxOf(cursor, cut.endEpochMillis)
                if (cursor >= end) break
            }
            if (cursor < end) result += TaskTimeRange(cursor, end)
        }
        return result.filter { it.endEpochMillis > it.startEpochMillis }
    }

    /**
     * The overlap of [ranges] with [regions] — every sub-span present in both. Built from [subtractRegions]:
     * `ranges \ (ranges \ regions)` = `ranges ∩ regions`. Used to find the parts of the scheduled sleep
     * windows that turned out to be no-screen/inactive (PRD §9 "a scheduled sleep window found to be a
     * no-screen period is a past sleep period"). Zero-length remnants are dropped.
     */
    fun intersectRegions(ranges: List<TaskTimeRange>, regions: List<TaskTimeRange>): List<TaskTimeRange> =
        subtractRegions(ranges, subtractRegions(ranges, regions))

    /**
     * PRD §15: the account-wide pauses for DISPLAY — the [derived] gaps plus the live tail of the pause this
     * device observed locally but no derive has covered yet (derives only run at the sync moments). The tail
     * starts at [inactiveSinceMillis] (the last session finalize — the walk-away instant) and grows with the
     * now-line while the device stays inactive, so the "Inactivity" band renders live behind an advancing
     * now-line (a real walk-away, or the debug pause-leap racing the clock) instead of popping in whole at
     * the next derive. Once the user is back ([activeSinceMillis] non-null) the tail is capped at the
     * reopened session's start — it then holds the just-ended pause until a derive re-covers it, so the band
     * never flickers out between the return and the derive.
     *
     * Display-only and a local PRESUMPTION (this device cannot see a peer's activity between derives — the
     * same bounded staleness the active-session push accepts, ARCHITECTURE.md §8): the next derive replaces
     * it with the account-wide answer, shrinking it over any peer activity. It must never advance the
     * any persisted/synced state. The sanctioned derived use is [liveRestPeriod], which hands the same live
     * gap to the recurrence bars as the restrictive period it is, so the placement moves with a pause the
     * derives have not banked yet — and stores nothing.
     */
    fun displayInactivityGaps(
        derived: List<TaskTimeRange>,
        inactiveSinceMillis: Long?,
        activeSinceMillis: Long?,
        nowMillis: Long,
    ): List<TaskTimeRange> {
        val tailStart = inactiveSinceMillis ?: return derived
        val tailEnd = activeSinceMillis ?: nowMillis
        if (tailStart >= tailEnd) return derived
        return mergeOccupied(derived + TaskTimeRange(tailStart, tailEnd))
    }

    /**
     * PRD §8: **the stretches the user DECLARED this
     * device away from** — the closed episodes plus the open one growing with the now-line, the same shape
     * [displayInactivityGaps] gives the live pause.
     *
     * "I'm away" is the user saying *this device's screen is not in use*, which is the sentence a LOCK says.
     * The OS cannot see it — the machine stays unlocked — so it has to reach that device's layer some other
     * way, and this is that way: it is unioned into the layer's ASSERTED regions ([layerRegions]) and into the
     * no-screen reading built out of them ([observedNoScreenRegions]), never into its evidence. Both halves of
     * that matter: a declared-away stretch on an otherwise locked account carries both layers — a no-screen
     * period — and as evidence the seam filter ([MIN_INACTIVITY_BAND_MILLIS]) would silently drop a declaration
     * shorter than a minute.
     *
     * Written by no build since 2026-12-12 (the button is "Ping this time" now): what an older one kept is still drawn.
     * A PEER's declaration needs no equivalent — no channel carries a peer's lock history
     * either, so that device's layer is already hatched across the whole window ("a device that cannot be
     * asked was locked").
     */
    fun declaredAwayRegions(
        closedSpans: List<TaskTimeRange>,
        awaySinceMillis: Long?,
        nowMillis: Long,
    ): List<TaskTimeRange> {
        val open =
            awaySinceMillis?.takeIf { it < nowMillis }?.let { listOf(TaskTimeRange(it, nowMillis)) } ?: emptyList()
        val all = (closedSpans + open).filter { it.endEpochMillis > it.startEpochMillis }
        return if (all.isEmpty()) emptyList() else mergeOccupied(all)
    }

    /**
     * The start instant that a derived Inactivity/No-screen band should render as `∞` (open-ended into the
     * past), or null when none is. A derived band is open-started when **nothing precedes it** — no activity
     * session, task record, or user-authored/materialized panel begins strictly before it — so the inactivity
     * genuinely extends indefinitely back (the derive window's back edge is an arbitrary display floor, not a
     * real boundary). Only the earliest band can be open-started; [earliestEvidenceMillis] is the minimum
     * start instant across all such evidence (null when the account has none — a freshly-emptied DB, where the
     * whole rendered past is one open-ended inactivity band).
     */
    fun derivedBandsOpenStart(gaps: List<TaskTimeRange>, earliestEvidenceMillis: Long?): Long? {
        val earliest = gaps.minByOrNull { it.startEpochMillis } ?: return null
        return if (earliestEvidenceMillis == null || earliestEvidenceMillis >= earliest.startEpochMillis) {
            earliest.startEpochMillis
        } else {
            null
        }
    }

    /**
     * PRD §15 device-sleep gaps: the epoch-millis instant from which the launch backfill should scan this
     * device's OS sleep/wake log. It resumes from the last "scanned through" [checkpointMillis] so an
     * already-examined stretch of the log isn't re-read on every launch; but it never starts earlier than the
     * floor [nowMillis] − [horizonMillis] (the 3-day backfill horizon). A null checkpoint (first run ever) or
     * one older than the floor (the device was offline a long time) both clamp to the floor — only the last
     * few days can still reseed a pose (poses recur ≤2h apart), so re-reading further back is pointless.
     */
    fun sleepScanFloor(nowMillis: Long, checkpointMillis: Long?, horizonMillis: Long): Long {
        val floor = nowMillis - horizonMillis
        return if (checkpointMillis == null || checkpointMillis < floor) floor else checkpointMillis
    }

    /**
     * PRD §8 "Two task panels with the same task are automatically merged unless one is pinned and the
     * other not pinned": fuse touching/overlapping panels that share a (non-null) [TaskPanel.taskId]
     * **and** the same [TaskPanel.pinned] flag into one panel spanning both. A null taskId (a calendar-
     * only "New task") is never "the same task" as anything, so it is left alone. The surviving panel
     * keeps the earlier one's id/title/pin and stays `auto` only when both fused panels were auto (a
     * user-authored panel makes the result user-authored). Panels whose pin state differs are never
     * fused, so a pinned and a non-pinned panel of the same task can sit side by side; nor is one that repeats, or
     * an occurrence of it, which is no part of what it touches. Returns the
     * input unchanged (same order, same instance content) when nothing merges.
     */
    fun mergeSameTaskPanels(panels: List<TaskPanel>): List<TaskPanel> {
        if (panels.size < 2) return panels
        val sorted = panels.sortedBy { it.startEpochMillis }
        val result = mutableListOf<TaskPanel>()
        // How far the panels up to each of [result] reach: past the last that touches this one, none before does.
        val reach = ArrayList<Long>(sorted.size)
        fun lastOf(panel: TaskPanel, fits: (TaskPanel) -> Boolean): Int {
            var i = result.lastIndex
            while (i >= 0 && reach[i] >= panel.startEpochMillis) { if (fits(result[i])) return i; i-- }
            return -1
        }
        var changed = false
        for (panel in sorted) {
            // Fuse into an already-kept panel of the same task + pin that this one touches/overlaps.
            // Sorted by start, so a different-task panel in between leaves a gap (no overlap, PRD §8)
            // and breaks the adjacency, preventing a merge across it.
            val into = if (panel.repeat != null || PanelRepeats.isOccurrence(panel)) -1 else lastOf(panel) {
                it.repeat == null && !PanelRepeats.isOccurrence(it) &&
                    it.taskId != null && it.taskId == panel.taskId && it.pinned == panel.pinned && isRuleLaid(it) == isRuleLaid(panel) &&
                    // Two panels placed one after the other are two blocks ([TimelineLevels]): fused, the one positioned
                    // on top would take the place of the one underneath and be hidden where that one is.
                    it.tmLevel == panel.tmLevel && it.statedAtMillis == panel.statedAtMillis && it.saidAtMillis == panel.saidAtMillis &&
                    it.tmShare == panel.tmShare && it.presence == panel.presence &&
                    panel.startEpochMillis <= it.endEpochMillis
            }
            if (into >= 0) {
                val keep = result[into]
                // The alternative schedule is named for every position of the line: the fused panel keeps the
                // head's answer and every later one where it changes.
                val inForce = keep.alternativeSpans.lastOrNull()?.taskId ?: keep.alternativeTaskId
                val joined =
                    if (panel.startEpochMillis >= keep.endEpochMillis && panel.auto && keep.auto) {
                        val head =
                            if (panel.alternativeTaskId == inForce) emptyList()
                            else listOf(AlternativeSpan(panel.startEpochMillis, panel.alternativeTaskId))
                        keep.alternativeSpans + head + panel.alternativeSpans
                    } else {
                        keep.alternativeSpans
                    }
                result[into] = keep.copy(
                    // Where either held only at the line, the fused run does.
                    heldAtLine =
                        if (keep.heldAtLine.isEmpty() && panel.heldAtLine.isEmpty()) keep.heldAtLine
                        else mergeOccupied(keep.heldAtLine + panel.heldAtLine),
                    endEpochMillis = maxOf(keep.endEpochMillis, panel.endEpochMillis),
                    auto = keep.auto && panel.auto,
                    alternativeSpans = joined,
                )
                for (i in into..result.lastIndex) if (reach[i] < result[into].endEpochMillis) reach[i] = result[into].endEpochMillis else break
                changed = true
            } else {
                result.add(panel)
                reach.add(maxOf(reach.lastOrNull() ?: Long.MIN_VALUE, panel.endEpochMillis))
            }
        }
        return if (changed) result else panels
    }

    /**
     * PRD §8: **two overlapping "No screen" periods are ONE period — their union.** A no-screen period is
     * not an object that owns a slice of the timeline the way a task panel does; it is the statement *no
     * screen was in use here*, and two overlapping statements of it say one thing. So they must never be
     * drawn as two blocks splitting the day column's width between them (`overlapLayout`) — that is the
     * shape for two panels genuinely competing for the same hours, which these are not: the scheduler
     * already reads them merged (`mergeOccupied`, `noScreenRangesFor`) and so does the layer assertion.
     *
     * Fuses every **strictly overlapping** run of panels **of one layer-asserting kind** into one panel
     * spanning the run; the rest of [panels] is returned untouched, in place. Two periods that merely **abut** are left
     * alone: they already draw full-width and each is still an object the user can remove on its own.
     * Within a run the survivor is the panel named by [keepId] if it is there — the one the user just laid,
     * moved or resized, which the caller goes on to apply the override rule for — else the run's earliest;
     * it keeps its id, its pins and its layout weight, and only its bounds grow.
     *
     * Identity-stable: returns [panels] itself when there is nothing to fuse, which is the common case.
     *
     * The one funnel for the rule: [org.example.project.scheduler.state.SchedulerReducer]'s
     * `resolveScreenOverrides` runs it at every point a period is laid or moved, and
     * [org.example.project.scheduler.persistence.SchedulerStateCodec] runs it on decode, so a state an
     * older build wrote with overlapping periods in it is healed rather than surfaced (docs/invariants/persistence.md).
     */
    fun unifyNoScreenPeriods(panels: List<TaskPanel>, keepId: String? = null): List<TaskPanel> {
        // Per KIND, not per flag: the rule is about a period that states a LAYER, and there are three such
        // kinds ([PeriodKinds.isLayerKind]). Two overlapping "no computer unlocked" periods say one thing
        // for exactly the reason two "No screen" ones do. Kinds are never fused ACROSS — a computer-only
        // statement and a both-screens one are different statements, the same reason a no-screen period never
        // fuses with an inactivity one. By NAME, not by what a kind carries: a `before bed` period carries a
        // no-screen period ([PeriodKindConfig.impliedKinds]) but is not one, so it keeps its own bounds.
        var result = panels
        for (kind in panels.mapNotNull { it.restrictiveKind.ifBlank { null } }.distinct()) {
            if (!PeriodKinds.isLayerKind(kind)) continue
            result = unifyPeriodsOfKind(result, kind, keepId)
        }
        return result
    }

    private fun unifyPeriodsOfKind(panels: List<TaskPanel>, kind: String, keepId: String?): List<TaskPanel> {
        val periods = panels.filter { it.restrictiveKind == kind }
        if (periods.size < 2) return panels
        val runs = mutableListOf<MutableList<TaskPanel>>()
        for (panel in periods.sortedBy { it.startEpochMillis }) {
            // Strictly `<`: sorted by start, so a run's frontier is its widest end so far and a panel that
            // only touches it (start == frontier) opens a new run.
            val run = runs.lastOrNull()
            if (run != null && panel.startEpochMillis < run.maxOf { it.endEpochMillis }) {
                run.add(panel)
            } else {
                runs.add(mutableListOf(panel))
            }
        }
        if (runs.size == periods.size) return panels
        val fused = HashMap<String, TaskPanel>()
        val absorbed = HashSet<String>()
        for (run in runs) {
            if (run.size < 2) continue
            val keeper = run.firstOrNull { it.id == keepId } ?: run.first()
            fused[keeper.id] =
                keeper.copy(
                    startEpochMillis = run.minOf { it.startEpochMillis },
                    endEpochMillis = run.maxOf { it.endEpochMillis },
                )
            run.forEach { if (it.id != keeper.id) absorbed.add(it.id) }
        }
        return panels.mapNotNull { fused[it.id] ?: it.takeIf { p -> p.id !in absorbed } }
    }

    /**
     * PRD §8 same-task merge (display grouping): the runs the calendar shows as single blocks. Walking
     * the [panels] in start order, consecutive panels of the same (non-null) task with the same
     * [TaskPanel.pinned] flag that touch or overlap are grouped together; a different task, a pin-state
     * change, a null taskId, or a gap starts a new group. Unlike [mergeSameTaskPanels] this keeps the
     * individual panels (so callers can still act on each backing panel) rather than fusing them — the
     * UI fuses each returned run into one block while the stored panels stay separate.
     *
     * PRD §15 (screen breaks hidden): when the calendar hides screen breaks, two same-task panels separated only
     * by a screen-break gap should read as one continuous block. Set [bridgeGaps] = true and the gap between
     * consecutive same-task/same-pin **auto** panels is treated as touching regardless of its width — purely cosmetic
     * (the panels stay separate in state, so the real spanning time is unchanged). This is correct because in
     * the forward fill a same-task run is only ever broken by a screen-break pause (a different task or a pinned
     * panel sits in the gap as its own block and so breaks the run on its own); deciding it structurally —
     * rather than matching the live screen-break projection, which is recomputed at the current `now` while the
     * gaps come from the last schedule — avoids a flicker as `now` advances (the two were drifting apart). A
     * different/pinned block between the two panels still breaks the run because it is a separate block in the
     * sorted input. With [bridgeGaps] = false this is the original touch-or-overlap grouping.
     *
     * An occurrence of a block that repeats ([PanelRepeats]) is a block of its own: held, it leaves its pattern alone, and it
     * wears the pattern's outline, not that of what it touches.
     */
    fun groupSameTaskPanelsForDisplay(
        panels: List<TaskPanel>,
        bridgeGaps: Boolean = false,
        // A bridged gap is not closed when one of these sleep windows sits *entirely within* it — the
        // panels straddle the night and the always-visible sleep block must cut the run. A screen-break gap
        // *inside* a sleep window (work scheduled through the night) still bridges, so hiding screen breaks
        // doesn't leave a hole in the plan during sleep.
        sleepRegions: List<TaskTimeRange> = emptyList(),
    ): List<List<TaskPanel>> {
        if (panels.isEmpty()) return emptyList()
        val sorted = panels.sortedBy { it.startEpochMillis }
        val groups = mutableListOf<MutableList<TaskPanel>>()
        for (panel in sorted) {
            val group = groups.lastOrNull()
            val head = group?.first()
            val frontier = group?.maxOf { it.endEpochMillis } ?: Long.MIN_VALUE
            // The run is cut only when a whole sleep window sits *inside* the gap — i.e. the two panels
            // straddle the night (work up to bedtime, resuming at wake) with the always-visible "Sleep"
            // band between them. A screen-break gap that falls *within* a sleep window (continuous
            // through-the-night work split by a pose cue) does NOT contain a whole sleep region, so it
            // still bridges — otherwise hiding screen breaks would leave a hole in the plan during sleep.
            val sleepStraddled =
                sleepRegions.any { it.startEpochMillis >= frontier && it.endEpochMillis <= panel.startEpochMillis }
            val mergeable = head != null &&
                panel.taskId != null && head.taskId == panel.taskId &&
                head.pinned == panel.pinned && head.presence == panel.presence &&
                !PanelRepeats.isOccurrence(head) && !PanelRepeats.isOccurrence(panel) &&
                // Touching/overlapping panels always group. A *gap* is only bridged for the forward
                // auto-fill's screen-break splits, which produce auto panels — so the bridge is restricted to
                // auto panels. User-placed (pinned/manual) entries are deliberate distinct blocks: two
                // pinned same-task panels days apart must NOT fuse into one block spanning the gap.
                (panel.startEpochMillis <= frontier ||
                    (bridgeGaps && !sleepStraddled && head.auto && panel.auto))
            if (mergeable) group!!.add(panel) else groups.add(mutableListOf(panel))
        }
        return groups
    }

    /**
     * PRD §8: **what is left of [range] once something that cannot coexist with it lies over [over]** — the one
     * retraction rule, read by the drag's live preview and by the reducer's commit alike, so what the user sees
     * while dragging is what the release saves (user rule 2026-10-02).
     *
     * WHO gives way to whom is not asked here — that is [periodRefuses], a period against a task panel. This
     * is only the arithmetic: covered at an edge it is trimmed, covered in the middle it is split in two,
     * wholly covered it is gone. A piece shorter than [minLength] is dropped as a sliver. A [range] that
     * [over] does not touch is returned as it is.
     *
     * Always computed from the bounds **at rest**: the preview never feeds its own output back in, which is
     * why something the drag retracted grows back as the drag recedes.
     */
    fun retractAround(
        range: TaskTimeRange,
        over: TaskTimeRange,
        minLength: Long = MIN_MANUAL_ENTRY_MILLIS,
    ): List<TaskTimeRange> {
        if (range.startEpochMillis >= over.endEpochMillis || range.endEpochMillis <= over.startEpochMillis) {
            return listOf(range)
        }
        return buildList {
            if (over.startEpochMillis - range.startEpochMillis >= minLength) {
                add(range.copy(endEpochMillis = over.startEpochMillis))
            }
            if (range.endEpochMillis - over.endEpochMillis >= minLength) {
                add(range.copy(startEpochMillis = over.endEpochMillis))
            }
        }
    }

    /**
     * PRD §8 extend/shorten: the new bounds when the [edge] of [entry] is dragged to [value], clamped
     * so the edge cannot cross a neighbouring entry in [others] ("it can't be dragged any further")
     * nor shrink the block below [MIN_MANUAL_ENTRY_MILLIS] (one that is shorter already, a point, below what it is).
     */
    fun clampResize(
        others: List<TaskTimeRange>,
        entry: TaskTimeRange,
        edge: CalendarEdge,
        value: Long,
        minLength: Long = minOf(MIN_MANUAL_ENTRY_MILLIS, entry.endEpochMillis - entry.startEpochMillis),
    ): TaskTimeRange =
        when (edge) {
            CalendarEdge.Start -> {
                val floor = others.filter { it.endEpochMillis <= entry.startEpochMillis }
                    .maxOfOrNull { it.endEpochMillis } ?: Long.MIN_VALUE
                val start = value.coerceIn(floor, entry.endEpochMillis - minLength)
                entry.copy(startEpochMillis = start)
            }
            CalendarEdge.End -> {
                val ceil = others.filter { it.startEpochMillis >= entry.endEpochMillis }
                    .minOfOrNull { it.startEpochMillis } ?: Long.MAX_VALUE
                val end = value.coerceIn(entry.startEpochMillis + minLength, ceil)
                entry.copy(endEpochMillis = end)
            }
        }

    /**
     * PRD §8 Overlap Mode default split: the horizontal weight to give a panel just dropped over
     * `[start, end)` so it ends up occupying `1/n` of the shared width while the [others] keep their
     * existing ratios — `n = 1 + (the number of others it overlaps)`. With a dropped panel of weight `w`
     * against others summing to `S` over `k = n - 1` panels, `w / (w + S) = 1/n` solves to `w = S / k`.
     * Returns 1.0 when it overlaps nothing (so a non-overlapping drop stays full width).
     */
    fun seedOverlapWeight(others: List<TaskPanel>, start: Long, end: Long): Double =
        seedOverlapWeight(
            // Only what shares the width counts: a period is drawn full width under the panels and a §14
            // reminder is a tag, so neither is one of the `n`.
            others.filter {
                !it.isRestrictivePeriod && !it.chore && it.startEpochMillis < end && start < it.endEpochMillis
            }.map { it.layoutWeight },
        )

    /** [seedOverlapWeight] from the weights of the panels overlapped — what the drag's live preview holds. */
    fun seedOverlapWeight(overlappedWeights: List<Double>): Double =
        if (overlappedWeights.isEmpty()) 1.0 else overlappedWeights.sum() / overlappedWeights.size

    /**
     * `side-dev/README.md` § *Restrictive Period*: **whether a period of [kind] REFUSES the task [taskId]** —
     * its resilience is `0` to that kind, or to one a period of it brings by the account's rules ([PeriodKindConfig.kindsOf]: *""1h
     * before bed" → "looking 20 feet away""*, → no "exhausting the eyes"), so it may not run inside. The one reading, asked by the
     * reducer's override rule and by the calendar's drag preview alike.
     *
     * A panel with **no backing task** is refused by every kind: a calendar-only panel is a brand-new task's
     * worth of defaults, and there is nobody to have given it a value above zero for anything else.
     */
    fun periodRefuses(tasks: Map<TaskId, Task>, taskId: TaskId?, kind: String, config: PeriodKindConfig = PeriodKindConfig.DEFAULT): Boolean =
        periodRefuses(taskId?.let { tasks[it] }, kind, config)

    /** [periodRefuses], of the task itself. */
    fun periodRefuses(task: Task?, kind: String, config: PeriodKindConfig = PeriodKindConfig.DEFAULT): Boolean =
        task == null || config.kindsOf(kind).any { task.resilienceFor(it) <= 0.0 }

    /**
     * PRD §8: **the periods the account's rules DERIVE from the calendar's layer bands** — by default "no screen"
     * wherever "no computer unlocked" and "no phone unlocked" both lie ([PeriodKindConfig.closeRegions], the one
     * reading of the rules). [layers] maps each layer kind to the stretches its band covers; the answer holds only
     * the kinds that are not a band themselves. What the hover bubble names beside the two layers, and what a task
     * panel placed by hand is asked against ([layerRetractionCuts]).
     */
    fun kindsDerivedFromLayers(
        layers: Map<String, List<TaskTimeRange>>,
        config: PeriodKindConfig,
    ): Map<String, List<TaskTimeRange>> {
        val present = layers.filterValues { it.isNotEmpty() }
        if (present.isEmpty()) return emptyMap()
        return config.closeRegions(present).filter { (kind, spans) -> kind !in present && spans.isNotEmpty() }
    }

    /**
     * PRD §8 (user rule 2026-10-02): **where the layer bands give way to the task panels the user PLACED** — every
     * stretch of a [placed] panel lying in a period the layers derive ([kindsDerivedFromLayers]) that [refuses] its
     * task. The panel keeps its length; the derived period cannot stand there, so the bands it is derived from
     * retract with it (*"the three periods should have retracted"*). A panel no derived period refuses — an
     * off-screen task under both layers, any task under ONE layer — cuts nothing. Merged; read at rest and by the
     * drag's live preview alike.
     */
    fun layerRetractionCuts(
        layers: Map<String, List<TaskTimeRange>>,
        placed: List<Pair<TaskId?, TaskTimeRange>>,
        config: PeriodKindConfig,
        refuses: (TaskId?, String) -> Boolean,
    ): List<TaskTimeRange> {
        if (placed.isEmpty()) return emptyList()
        val derived = kindsDerivedFromLayers(layers, config)
        if (derived.isEmpty()) return emptyList()
        val cuts = ArrayList<TaskTimeRange>()
        for ((taskId, range) in placed) {
            for ((kind, spans) in derived) {
                if (refuses(taskId, kind)) cuts += intersectRegions(listOf(range), spans)
            }
        }
        return mergeOccupied(cuts)
    }

    /** PRD §10: recorded sessions less than this many minutes apart count as one continuous effort. */
    const val SESSION_GAP_MINUTES: Int = 10

    /**
     * PRD §10: minutes of the task's most recent *continuous* effort at [nowMillis] — walking back
     * from `now`, summing recorded sessions while each successive gap (the `now → latest session`
     * gap included) stays under [SESSION_GAP_MINUTES]. Returns 0 once a ≥10-minute gap breaks the
     * streak, so an effort that ended a while ago doesn't shorten the next allocation.
     */
    fun recentContiguousRecordMinutes(record: List<TaskTimeRange>, nowMillis: Long): Long {
        if (record.isEmpty()) return 0
        val gapMillis = SESSION_GAP_MINUTES * MILLIS_PER_MINUTE
        var accumulatedMillis = 0L
        // The start of the more-recent neighbour already counted (or `now` for the latest session).
        var nextBoundary = nowMillis
        for (range in record.sortedByDescending { it.endEpochMillis }) {
            if (nextBoundary - range.endEpochMillis >= gapMillis) break
            accumulatedMillis += (range.endEpochMillis - range.startEpochMillis).coerceAtLeast(0)
            nextBoundary = range.startEpochMillis
        }
        return accumulatedMillis / MILLIS_PER_MINUTE
    }

    /**
     * PRD §10: how long to schedule [task] for at [nowMillis] — its minimum time minus the time it
     * has already been done in the current continuous effort ([recentContiguousRecordMinutes]). Once
     * that effort has met or exceeded the minimum (remainder ≤ 0) the task is scheduled for a fresh
     * full minimum instead — so e.g. a sole task keeps extending by a full period each time, rather
     * than collapsing to a zero-length slot when the just-completed period exactly equals the
     * minimum. Minimum time defaults to 45 minutes.
     */
    fun scheduledSpanMinutes(task: Task, nowMillis: Long): Long {
        val minimum = task.minimumMinutes.toLong()
        val span = minimum - recentContiguousRecordMinutes(task.record, nowMillis)
        return if (span <= 0) minimum else span
    }

    /**
     * PRD §8/§10 state-aware overload of [scheduledSpanMinutes]: the continuous-effort credit counts
     * the task's manual calendar entries in the past too (via [pastPeriodsForTask]), not just its
     * record — so a manually-placed block that just ended shortens the next allocation exactly like a
     * record would. Falls back to a fresh full minimum once the effort already met it.
     */
    fun scheduledSpanMinutes(state: SchedulerState, taskId: TaskId, nowMillis: Long): Long {
        val task = state.tasks[taskId] ?: return 0
        val minimum = task.minimumMinutes.toLong()
        val span = minimum - recentContiguousRecordMinutes(pastPeriodsForTask(state, taskId, nowMillis), nowMillis)
        return if (span <= 0) minimum else span
    }

    /**
     * **A week** (168 hours): the default span of a fill that names none, how far a display fill past the front reaches
     * at least ([instantDisplayPlan]), and the reach of a run on an engine not told to spend `q`'s work budget (a test
     * engine). It is NOT how far a run of the big scheduler goes since 2026-11-30 — that is `q`'s work budget and the
     * memory limit ([runWorkBudgetMillis], [PLAN_RUN_BUDGET]; `docs/scheduler_score.md` § *How far a run goes*).
     */
    const val SCHEDULE_HORIZON_MILLIS: Long = 168L * 60 * 60 * 1000

    /**
     * how far the first stage of a progressive fill
     * reaches; every next stage reaches twice as far, up to $t_{goal}$ (`SchedulerEngine.dispatchProgressivePlan`, and
     * the in-reducer re-plans that answer a press).
     */
    const val PROGRESSIVE_FIRST_STAGE_MILLIS: Long = 60L * 60 * 1_000

    /**
     * **first 10s**: how far the quick stage a
     * from-scratch re-plan publishes first reaches, when [firstSecondsGapFillable] says it is needed.
     */
    const val FIRST_DEFINITIVE_MILLIS: Long = 10_000

    /**
     * **first 10s**: *"When there is a change that will
     * make the scheduler engine run from scratch, it must firstly check if in the next 10 seconds there are gaps with
     * no task and if there are tasks that can be scheduled in those gaps."*
     *
     * A gap is a stretch of `[now, now + FIRST_DEFINITIVE_MILLIS)` no task panel of the schedule on screen covers (the
     * previous set of rules, which the calendar keeps until a new one is found) — a panel those rules derived for a
     * task that is no longer schedulable counts as none. A task can be scheduled in it when it
     * is schedulable and its resilience to the restrictive periods there is not 0 — the multiplier the score reads
     * ([taskResilienceIn]), asked at the gap's start and at every period edge inside it. Called once per re-plan, so
     * the scan of the panels is not a per-tick one.
     */
    fun firstSecondsGapFillable(
        state: SchedulerState,
        nowMillis: Long,
        tpMode: Int = DynamicPeriods.MODE_AT_SCREEN,
    ): Boolean {
        val end = nowMillis + FIRST_DEFINITIVE_MILLIS
        val leaves = mainLeaves(state)
        if (leaves.isEmpty()) return false
        val near = state.panels.filter { it.startEpochMillis < end && it.endEpochMillis > nowMillis }
        // A panel the previous rules DERIVED for a task that is no longer schedulable (the edit deleted the task the
        // line was on) covers nothing: any new set of rules drops it.
        val schedulable = leaves.toSet()
        val work = near.filter { isWorkPanel(it) && !isLaneRun(it) && !(it.auto && it.taskId !in schedulable) }.sortedBy { it.startEpochMillis }
        val edges = near.filter { it.isRestrictivePeriod }.flatMap { listOf(it.startEpochMillis, it.endEpochMillis) }

        val config = state.periodKindConfig
        fun kindsAt(at: Long): Set<String> =
            near.asSequence()
                .filter { it.startEpochMillis <= at && at < it.endEpochMillis }
                .filterNot { isDraggedScreenBreak(it) || isBroughtByRules(it) }
                .map { it.restrictiveKind }
                .filter { it.isNotEmpty() }
                .toSet()

        fun fillable(from: Long, to: Long): Boolean {
            val probes = listOf(from) + edges.filter { it > from && it < to }
            return probes.any { at ->
                val kinds = kindsAt(at)
                leaves.any { taskResilienceIn(state, it, kinds) > 0.0 }
            }
        }

        var cursor = nowMillis
        for (panel in work) {
            if (panel.startEpochMillis > cursor && fillable(cursor, panel.startEpochMillis)) return true
            cursor = maxOf(cursor, panel.endEpochMillis)
            if (cursor >= end) return false
        }
        return cursor < end && fillable(cursor, end)
    }

    /**
     * The search time a re-plan made inside a reducer to answer a press may spend reaching the best score. Short: the
     * press waits for it on the thread that dispatched it.
     */
    const val INLINE_REPLAN_SEARCH_MILLIS: Long = 250

    /**
     * How far back [fillSchedule] reads the already-placed past, in **windows of `Theta`** — the whole rule lives
     * in [ScheduleFill.pastLookbackMillis], which is what turns these three constants into an instant. The frozen
     * past is replayed over that span to give every task's lag at the line, and a deprivation inside it still
     * raises a target share after it.
     *
     * Four windows: what replaying from a cutoff loses is the lag standing there, damped by `e^(-d/tau_i)`, so at
     * `4*Theta` of SCHEDULABLE time under 2 % of it survives. A flat 168 h of WALL time is what shipped, and it
     * zeroed the lag of every task rare enough for `tau_i` to exceed it — a three-day pre-placed block ending nine
     * days ago simply did not count as served.
     */
    const val SCHEDULE_PAST_LOOKBACK_WINDOWS: Double = 4.0

    /**
     * The floor under the past lookback (one week — what shipped as the flat ceiling, and the same span as the
     * horizon ceiling). Every ordinary account lands here: its `Theta` is hours, so four windows of it are far
     * shorter, and a week costs nothing to replay.
     */
    const val SCHEDULE_PAST_LOOKBACK_FLOOR_MILLIS: Long = 168L * 60 * 60 * 1000

    /**
     * The ceiling over it (90 days), and the **one approximation the backward side still carries**: a leaf at a
     * near-zero share has an enormous `tau`, and without this a fill would cost O(total history) — docs/invariants/display-hot-path.md:
     * hot-path derivations scale with the screen, not with the whole record. A task whose window reaches past it
     * is rarer than once a quarter, and its lag is clamped exactly as it was before.
     */
    const val SCHEDULE_PAST_LOOKBACK_CAP_MILLIS: Long = 90L * 24 * 60 * 60 * 1000

    /** How far past its horizon a fill derives the occurrences of a repeating panel — past what its search reads. */
    const val REPEAT_SEARCH_MARGIN_MILLIS: Long = 2L * 24 * 60 * 60 * 1000

    /**
     * How far behind the line a fill keeps a repeating panel's occurrences in its answer. Older ones are derived
     * again wherever they are asked for (the calendar's past, the recurrence bars' walk), exactly like the newer.
     */
    const val REPEAT_KEEP_BEHIND_MILLIS: Long = 24L * 60 * 60 * 1000

    /**
     * PRD §15 display only: the floor under how far the calendar PROJECTS its forward bands (screen breaks,
     * sleep) past the now-line (24 hours). It is not a scheduling horizon — the plan's goal is
     * [scheduleGoalEndMillis], whose floor is [SCHEDULE_GOAL_FLOOR_MILLIS].
     */
    const val MIN_SCHEDULE_HORIZON_MILLIS: Long = 24L * 60 * 60 * 1000

    /**
     * the **floor under $t_{goal}$** (10 minutes).
     * With no calendar open — or one showing nothing later than this — the scheduler only has to know what
     * comes in the next ten minutes: that is all the headless §11/§13 task cue, the §17 wind-down cue and the
     * schedule-unit deadlines read ahead of the line. The §15 break windows the server is told are asked of the
     * recurrence bars directly, never of `state.panels`, so they do not depend on it.
     */
    const val SCHEDULE_GOAL_FLOOR_MILLIS: Long = 10L * 60 * 1000

    /**
     * The **Monday** the week holding [date] starts on. The app is Monday-first everywhere — the side menu's
     * month rail and the calendar's `weekAnchorDay` (which delegates here) — and "which day a week starts on"
     * is exactly the kind of rule that must exist once.
     */
    fun weekStartDate(date: LocalDate): LocalDate =
        date.minus(DatePeriod(days = date.dayOfWeek.isoDayNumber - 1))

    /**
     * **the end of the CURRENT WEEK**, one of the
     * three instants $t_{goal}$ is the latest of ([scheduleGoalEndMillis]). Midnight opening the next Monday,
     * because the app is Monday-first everywhere ([weekStartDate]).
     *
     * It is a WALL-CLOCK week, so it needs the zone the calendar draws in — and it is why $t_{goal}$ is not a
     * pure function of `now` and the scroll: the week the user is living in is a term of the goal whether or
     * not a calendar is open to show it.
     */
    fun currentWeekEndMillis(nowMillis: Long, timeZone: TimeZone): Long =
        weekStartDate(Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(timeZone).date)
            .plus(DatePeriod(days = 7))
            .atStartOfDayIn(timeZone)
            .toEpochMilliseconds()

    /**
     * **$t_{goal}$ — how far a run of the big scheduler may go: `now` + [PLAN_REACH_CEILING_MILLIS]** (requirements
     * § *Two schedulers*, 2026-11-30: *"It works on the schedule from now to infinity, depending on q"*). It is a
     * ceiling, not where a run stops: a run stops once the plan holds [PLAN_RUN_BUDGET] runs ahead of the line — the
     * memory limit (requirements: *"the most useless information gets deteriorated or removed"*) — and `q` decides how
     * long its paid search goes on finding nothing (`docs/scheduler_score.md` § *How far a run goes*). Past what a run
     * stored the calendar shows the instant schedule. Until 2026-11-30 a run went to `now + 168 h` whatever the rules
     * and `q` were. [displayedEndMillis] and [timeZone] are kept for the callers' shape.
     */
    @Suppress("UNUSED_PARAMETER")
    fun scheduleGoalEndMillis(
        nowMillis: Long,
        displayedEndMillis: Long?,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): Long = nowMillis + PLAN_REACH_CEILING_MILLIS

    /**
     * How far past the line a run of the big scheduler may go at the most (a year). Never reached by a plan with
     * tasks to run — [PLAN_RUN_BUDGET] stops it first — it bounds the empty steps' doubling and the line's
     * arithmetic.
     */
    const val PLAN_REACH_CEILING_MILLIS: Long = 365L * 24 * 60 * 60 * 1000

    /**
     * **The memory limit on the plan a run stores**: the runs it holds ahead of the line ([planRunsAhead]). The same
     * number as what one set of rules sent to the other devices may carry, so a whole stored plan still fits one
     * message. About four weeks of 15-minute runs; a plan of longer runs reaches further.
     */
    const val PLAN_RUN_BUDGET: Int = 2_000

    /** The plan's own runs ([isPlanRun]) ending after [nowMillis] — what [PLAN_RUN_BUDGET] counts. Once per step, never per tick. */
    fun planRunsAhead(panels: List<TaskPanel>, nowMillis: Long): Int =
        panels.count { isPlanRun(it) && !isBreakFiller(it) && it.endEpochMillis > nowMillis }

    /**
     * `docs/scheduler_score.md` § *How far a run goes*: **how many steps in a row the time-granted search may find
     * nothing before the run stops paying for it** — `6q/(1−q)` rounded up, at least 1 (2 at the default 0.25, 6 at
     * 0.5, 54 at 0.9); null at `q = 1`, which never stops (*"At 1, the generator uses all the time the pace allows"*).
     */
    fun barrenSearchPatienceSteps(q: Double): Int? {
        val share = if (q.isNaN()) 0.0 else q.coerceIn(0.0, 1.0)
        if (share >= 1.0) return null
        return kotlin.math.ceil(6.0 * share / (1.0 - share) - 1e-9).toInt().coerceAtLeast(1)
    }

    /**
     * `docs/scheduler_score.md` § *How far a run goes*: **the wall time a run from scratch may spend stepping on** once
     * it is a day ahead ([PLAN_REACH_FLOOR_MILLIS]) — `3 min · q/(1−q)`: 1 min at the default 0.25 (what a week cost
     * a 12-task tree until 2026-11-30), 3 at 0.5, 27 at 0.9; null at `q = 1`, where only the memory limit stops it.
     * Cheap steps go further on it: measured 2026-11-30, a step cost 5–20 ms on 2 tasks and 60–120 ms on 12.
     */
    fun runWorkBudgetMillis(q: Double): Long? {
        val share = if (q.isNaN()) 0.0 else q.coerceIn(0.0, 1.0)
        if (share >= 1.0) return null
        return (RUN_WORK_SCALE_MILLIS * share / (1.0 - share)).toLong()
    }

    /** The scale of [runWorkBudgetMillis]: three minutes at `q = 0.5`. */
    const val RUN_WORK_SCALE_MILLIS: Long = 3L * 60 * 1000

    /** How far ahead every run reaches whatever its work budget: a day — the line is never left a plan shorter than that. */
    const val PLAN_REACH_FLOOR_MILLIS: Long = 24L * 60 * 60 * 1000

    /** The most steps a paused search skips between two probes: a day of plan, so every day is looked at once. */
    const val BARREN_SEARCH_MAX_SKIP_STEPS: Int = 144

    /** The instant a fill materializes the work plan out to: [scheduleGoalEndMillis]. */
    fun scheduleHorizonEndMillis(
        nowMillis: Long,
        displayedEndMillis: Long?,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): Long = scheduleGoalEndMillis(nowMillis, displayedEndMillis, timeZone)

    /**
     * whether [panel] is part of a schedule the
     * scheduler has **not made definitive**, i.e. one a later set of rules may still contradict — an AUTO panel
     * reaching past [definitiveFrontMillis] (the end of the plan's chain of panels from the line, [firstFreeMoment]).
     *
     * Two halves, both needed. *The script's* ([isOfTheScript]): only the fill's own picks are the scheduler's answer — a pinned or
     * hand-drawn panel is § *Starting timeline* input, as fixed past the front as before it, and so is a
     * materialized record of what happened. *Past the front*: a panel whose END is beyond it is not covered by
     * the guarantee, including one straddling it — the guarantee is over `t < t_1`, so a run whose length the
     * front did not bound is unsettled as a whole.
     */
    fun isProvisionalPanel(panel: TaskPanel, definitiveFrontMillis: Long): Boolean =
        isOfTheScript(panel) && panel.endEpochMillis > definitiveFrontMillis

    /**
     * `docs/scheduler/scheduler requirements.md`: *"When q is lower, then … the current generated script will trigger less
     * frequently a new rules generator run"* — **how long after a script was published it asks for the next run**, where
     * nothing else asks for one before: `1 h / q` (1 h at 1, 4 h at the default 0.25), at most
     * [RUN_AGAIN_AT_MOST_MILLIS] and never past the middle of the [coveredMillis] the script places, so what it placed
     * is not used up when the next one comes. Never 0: a script that placed nothing asks again later, not at once — a
     * trigger already true when its own run ends re-fires forever, which once kept the app's window from ever showing
     * (2026-07-28).
     */
    fun nextRunAfterMillis(coveredMillis: Long, q: Double): Long {
        val share = if (q.isNaN()) 0.0 else q.coerceIn(0.0, 1.0)
        val asked = minOf((RUN_AGAIN_SCALE_MILLIS / maxOf(share, 1e-9)).toLong(), RUN_AGAIN_AT_MOST_MILLIS)
        return minOf(asked, coveredMillis / 2).coerceAtLeast(FIRST_DEFINITIVE_MILLIS)
    }

    /** [nextRunAfterMillis] at `q = 1`. */
    const val RUN_AGAIN_SCALE_MILLIS: Long = 60L * 60 * 1000

    /** The longest a script waits before asking for the next run, whatever `q` is: half of the day every run places. */
    const val RUN_AGAIN_AT_MOST_MILLIS: Long = 12L * 60 * 60 * 1000

    /**
     * PRD §15: shortest account-wide pause worth drawing as an "Inactivity" band (90 s). Below this a
     * derived pause is noise, not a real away-from-every-device period — it is finer than the activity
     * heartbeat's own resolution (matches the engine's `DEVICE_SLEEP_THRESHOLD_MILLIS`, the gap length that
     * counts as a real device suspension). The reference case: a freshly-opened account whose first session
     * starts a few seconds after the §17 scheduled wake leaves a sub-minute sliver between the "Sleep" band
     * (ending at the scheduled wake) and the first activity, which would otherwise render as a tiny
     * "20-second pause right after sleep". Applied to the *displayed* bands only — pose seeding still folds in
     * every pause (a 20-s away IS a valid look-away rest).
     */
    const val MIN_INACTIVITY_BAND_MILLIS: Long = 90L * 1000

    // ----- PRD §15 Screen breaks -----------------------------------------------------------------

    /**
     * PRD §15: the stable [ScreenBreak.key]s. The two *break types* the server knows about — `break_config` rows,
     * the value a device publishes in its presence row, and the `break_kind` the cue push carries (migration
     * 20260724000000). The look-away has a key for symmetry only: it is served locally and never cued remotely.
     */
    const val LOOK_AWAY_KEY: String = "look_away"
    const val FIVE_MIN_BREAK_KEY: String = "5min_break"
    const val FIFTEEN_MIN_BREAK_KEY: String = "15min_break"

    /**
     * The screen breaks an account has: one, *"eye rest and moving"* for 5 minutes, an hour after the last at most
     * (`docs/scheduler/default constraints and optimization goals.md`, 2026-12-27; [EyeBreaks]). The 20-second and the 15-minute ones
     * of before are gone. Its [ScreenBreak.key] is the break type the server configures (`break_config`) and the phone's cue names.
     */
    val DEFAULT_SCREEN_BREAKS: List<ScreenBreak> = listOf(
        ScreenBreak(
            "eye rest and moving",
            intervalMillis = 60L * 60_000,
            durationMillis = 5L * 60_000,
            restBreak = true,
            key = FIVE_MIN_BREAK_KEY,
        ),
    )

    /** What "Look away now" runs when the user presses it: 20 seconds, theirs alone. No rule asks for one. */
    val LOOK_AWAY: ScreenBreak = ScreenBreak("look 20 feet away", intervalMillis = 20L * 60_000, durationMillis = 20L * 1_000, key = LOOK_AWAY_KEY)

    /**
     * The screen breaks to actually seed into the running app — [DEFAULT_SCREEN_BREAKS] in production, or with
     * breaks retimed by the debug fast-break override (so the pause-cue voice message can be tested on real
     * phones in seconds; see [org.example.project.DebugFlags.screenBreakOverrides]).
     *
     * **Any of the three breaks may be retimed, independently**, matched by [ScreenBreak.key] — the stable
     * identifier, not the title or the duration, both of which move under these very knobs. A break with no
     * override entry, and each `null` field of an entry, keeps its production rule. Kept separate from
     * [DEFAULT_SCREEN_BREAKS] so the scheduler tests keep asserting the exact production timings; a no-op when
     * nothing is overridden, so production callers get the unchanged list back.
     */
    fun effectiveDefaultScreenBreaks(): List<ScreenBreak> {
        val overrides = org.example.project.DebugFlags.screenBreakOverrides
        if (overrides.isEmpty()) return DEFAULT_SCREEN_BREAKS
        return DEFAULT_SCREEN_BREAKS.map { side ->
            val override = overrides[side.key] ?: return@map side
            side.copy(
                intervalMillis = override.intervalMillis ?: side.intervalMillis,
                durationMillis = override.durationMillis ?: side.durationMillis,
            )
        }
    }

    /** A screen break is schedulable when it has a positive interval, a positive duration, and a title. */
    private fun isValidScreenBreak(side: ScreenBreak): Boolean =
        side.intervalMillis > 0 && side.durationMillis > 0 && side.title.isNotBlank()

    // ----- Sleep schedule -----------------------------------------------------------------------

    /** The production-default sleep schedule: wake 07:30, no drift, 8h30 in bed (so bedtime 23:00). */
    val DEFAULT_SLEEP: SleepSchedule = SleepSchedule()

    /**
     * PRD §17 wind-down: **the hour before bed**, which is covered by a period of
     * [PeriodKinds.BEFORE_BED] ([beforeBedPanels]) — not by an extension of the sleep obstacle, which is what
     * it used to be. The length of the period, and nothing else; who may run inside it is each task's own
     * resilience to that kind, exactly as for every other restrictive period.
     */
    const val BEFORE_BED_MILLIS: Long = 60L * MILLIS_PER_MINUTE

    /** The longest the "no screen before bed" period may be: half a day. */
    const val MAX_BEFORE_BED_MINUTES: Int = 12 * 60

    /**
     * User rule 2026-10-09: **the length of [sleep]'s "no screen before bed" period** — the schedule's own
     * ([SleepSchedule.beforeBedMinutes]), kept between nothing and [MAX_BEFORE_BED_MINUTES]; [BEFORE_BED_MILLIS], the
     * hour it always was, for a schedule that says nothing.
     */
    fun beforeBedMillis(sleep: SleepSchedule?): Long =
        if (sleep == null) BEFORE_BED_MILLIS else sleep.beforeBedMinutes.coerceIn(0, MAX_BEFORE_BED_MINUTES) * MILLIS_PER_MINUTE

    private fun onTheClock(minutes: Int): Int = ((minutes % (24 * 60)) + 24 * 60) % (24 * 60)

    /**
     * User rule 2026-10-09: **the three times of a night** — when one wakes up, goes to bed, stops screens. They are
     * ONE night said three ways: each is the wake time less [minutesBeforeWake], so stating any of them places the
     * whole night (*"when modifying the time to wake up, it should update the time to go to sleep and stop screens"*)
     * and changes neither length — the sleep time and the "no screen before bed" period have fields of their own.
     * The GOAL the wake time drifts toward is said the same way (*"if stop screens is selected, then it must not be
     * goal wake time but goal stop screens time"*).
     */
    enum class NightTime(val label: String) {
        WakeUp("Wake up"),
        GoToBed("Go to bed"),
        StopScreens("Stop screens"),
    }

    /** How long before the wake time [time] falls in [sleep]'s night. */
    fun minutesBeforeWake(sleep: SleepSchedule, time: NightTime): Int =
        when (time) {
            NightTime.WakeUp -> 0
            NightTime.GoToBed -> sleep.sleepDurationMinutes
            NightTime.StopScreens -> sleep.sleepDurationMinutes + (beforeBedMillis(sleep) / MILLIS_PER_MINUTE).toInt()
        }

    /** [time] of [sleep]'s night, as a time of day. */
    fun nightTimeMinutes(sleep: SleepSchedule, time: NightTime): Int = onTheClock(sleep.wakeMinutes - minutesBeforeWake(sleep, time))

    /** The same of the night [sleep] drifts toward: its goal wake time, said as [time]. */
    fun goalNightTimeMinutes(sleep: SleepSchedule, time: NightTime): Int =
        onTheClock(sleep.goalWakeMinutes - minutesBeforeWake(sleep, time))

    /** [sleep] with [time] at [minutes] of the day: the whole night moves, both lengths as they were. */
    fun withNightTime(sleep: SleepSchedule, time: NightTime, minutes: Int): SleepSchedule =
        sleep.copy(wakeMinutes = onTheClock(minutes + minutesBeforeWake(sleep, time)))

    /**
     * [sleep] drifting toward a night whose [time] is at [minutes] of the day. The day stated for that time
     * ([goalNightEpochDay]) is kept: it is the field beside the one being typed in.
     */
    fun withGoalNightTime(sleep: SleepSchedule, time: NightTime, minutes: Int): SleepSchedule {
        val day = goalNightEpochDay(sleep, time)
        return withGoalNightDay(sleep.copy(goalWakeMinutes = onTheClock(minutes + minutesBeforeWake(sleep, time))), time, day)
    }

    /**
     * User rule 2026-10-13: **the day [time] of the GOAL night falls on** (*"If the user sets 13/10/2026 for go to
     * sleep goal field which is at 22PM, and sleep time is 7h45min, then the date field of the wake up goal field is
     * set to 14/10/2026"*) — one night, so one stored day ([SleepSchedule.goalWakeEpochDay], its wake's), said as the
     * day of whichever time is asked. Null = the goal has no date.
     */
    fun goalNightEpochDay(sleep: SleepSchedule, time: NightTime): Long? =
        sleep.goalWakeEpochDay?.let { (it * 24 * 60 + sleep.goalWakeMinutes - minutesBeforeWake(sleep, time)).floorDiv(24L * 60) }

    /** [sleep] with [time] of its goal night on [epochDay] (null = no date): the day its wake falls on is what is kept. */
    fun withGoalNightDay(sleep: SleepSchedule, time: NightTime, epochDay: Long?): SleepSchedule =
        sleep.copy(
            goalWakeEpochDay = epochDay?.let {
                (it * 24 * 60 + goalNightTimeMinutes(sleep, time) + minutesBeforeWake(sleep, time)).floorDiv(24L * 60)
            },
        )

    /** When [sleep] goes to bed, as a time of day: its wake time less its sleep time. */
    fun bedtimeMinutes(sleep: SleepSchedule): Int = nightTimeMinutes(sleep, NightTime.GoToBed)

    /** When [sleep] stops screens, as a time of day: its bedtime less its "no screen before bed" period. */
    fun screensStopMinutes(sleep: SleepSchedule): Int = nightTimeMinutes(sleep, NightTime.StopScreens)

    /** The title the §17 wind-down periods carry, so a caller can build the same period the fill builds. */
    /** The §17 wind-down band's title — [PeriodKinds.periodTitle]'s answer for the kind, never a second one. */
    val BEFORE_BED_PANEL_TITLE: String = PeriodKinds.periodTitle(PeriodKinds.BEFORE_BED)

    /**
     * The id prefix of a DERIVED §17 wind-down panel (`before-bed/{wake day}`) — the one place the fill's
     * `kept` filter and [isRegeneratedPanel] recognise it, exactly as `sleep/{day}` names the derived sleep
     * windows. It carries no authoritative state: it is re-derived from the sleep schedule on every fill.
     */
    const val BEFORE_BED_PANEL_ID_PREFIX: String = "before-bed/"

    /**
     * The id prefixes (`<prefix><start>/<kind>`) of **a period the user's rules put on the line** ([UserRules.Outputs]):
     * one the plan goes around (`"gym" → "quiet" on [r, r + 1h]`), and one that is there because of a run of the plan at the
     * same place (`"Read" → "quiet"`), which keeps nobody out.
     *
     * The generated script's, as a run is: laid again ahead of the chip at every plan, kept where the chip has passed.
     * Never stored as the user's nor synced ([isRegeneratedPanel]) and drawn as what a rule of theirs lays
     * ([PanelOutline.Pattern]); an edit by hand makes it the user's, under an id of its own ([isOfTheScript]).
     */
    const val RULE_PERIOD_ID_PREFIX: String = "rule/"
    const val RULE_COMPANY_ID_PREFIX: String = "rule-with/"

    /** Whether the user's rules put [panel] on the line. */
    fun isRuleLaid(panel: TaskPanel): Boolean = panel.id.startsWith(RULE_PERIOD_ID_PREFIX) || isBroughtByRules(panel)

    /** Whether they put it there because of a run of the plan at the same place. */
    fun isBroughtByRules(panel: TaskPanel): Boolean = panel.id.startsWith(RULE_COMPANY_ID_PREFIX)

    /** Whether the generated script placed [panel], under an id that is its own: what an edit by hand gives another to. */
    fun isOfTheScript(panel: TaskPanel): Boolean = panel.auto || isRuleLaid(panel)

    /** How many of the periods the rules laid are kept behind the chip, the latest first, and for how long. */
    private const val RULE_LAID_KEPT: Int = 1_000
    private const val RULE_LAID_KEPT_MILLIS: Long = TimelineLevels.HIDDEN_KEEP_MILLIS

    /**
     * [panels] less what is laid again wherever the line is read from [nowMillis] on: the nights and the hour before them,
     * and, of what the user's rules put there, the part ahead.
     */
    private fun withoutLaidAgain(panels: List<TaskPanel>, nowMillis: Long): List<TaskPanel> =
        panels.mapNotNull { p ->
            when {
                isDerivedNight(p) -> null
                isRuleLaid(p) -> livedOf(p, nowMillis)
                else -> p
            }
        }

    /** The part of [panel] behind [nowMillis]; null where there is none. */
    private fun livedOf(panel: TaskPanel, nowMillis: Long): TaskPanel? =
        when {
            panel.endEpochMillis <= nowMillis -> panel
            panel.startEpochMillis < nowMillis -> panel.copy(endEpochMillis = nowMillis)
            else -> null
        }

    /**
     * [panels] — a plan, what the rules put on the line behind [nowMillis] included — with what they put there ahead
     * ([read], each before [untilMillis]): a period going on from what was lived is one block.
     */
    private fun withRuleLaid(panels: List<TaskPanel>, read: UserRules.Outputs, nowMillis: Long, untilMillis: Long): List<TaskPanel> {
        fun laid(periods: List<RestrictivePeriod>, prefix: String) =
            periods.filter { it.endMillis - it.startMillis >= SHORTEST_RULE_LAID_MILLIS && it.startMillis < untilMillis }.map { ruleLaidPanel(it, prefix) }
        val ahead = laid(read.firm, RULE_PERIOD_ID_PREFIX) + laid(read.brought, RULE_COMPANY_ID_PREFIX)
        val (behind, rest) = panels.partition(::isRuleLaid)
        if (ahead.isEmpty() && behind.isEmpty()) return panels
        val kept = behind.filter { it.endEpochMillis > nowMillis - RULE_LAID_KEPT_MILLIS }.sortedBy { it.startEpochMillis }.takeLast(RULE_LAID_KEPT)
        return (rest + joinedRuleLaid(kept + ahead)).sortedBy { it.startEpochMillis }
    }

    /** Under this, a period the rules put on the line is a rounding of theirs, and no block. */
    private const val SHORTEST_RULE_LAID_MILLIS: Long = 1_000L

    /**
     * What the rules put behind the chip changed by an edit there: [panels] without what they put because of what was
     * there ([was]) and no longer do, with what they now do ([now]) and did not. The rest stays as it was lived.
     */
    fun withRuleLaidBehind(panels: List<TaskPanel>, was: List<TaskPanel>, now: List<TaskPanel>): List<TaskPanel> {
        fun kindOf(p: TaskPanel) = listOf(p.taskId, p.restrictiveKind, isBroughtByRules(p), p.presence)
        fun spans(of: List<TaskPanel>) = mergeOccupied(of.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) })
        val before = was.groupBy(::kindOf)
        val after = now.groupBy(::kindOf)
        var out = panels
        for (kind in before.keys + after.keys) {
            val a = spans(before[kind].orEmpty())
            val b = spans(after[kind].orEmpty())
            val gone = subtractRegions(a, b)
            val come = subtractRegions(b, a).filter { it.endEpochMillis - it.startEpochMillis >= SHORTEST_RULE_LAID_MILLIS }
            if (gone.isEmpty() && come.isEmpty()) continue
            val (own, rest) = out.partition { isRuleLaid(it) && kindOf(it) == kind }
            val kept = own.flatMap { p -> piecesOf(p, subtractRegions(listOf(TaskTimeRange(p.startEpochMillis, p.endEpochMillis)), gone)) }
            val new = come.map { at -> movedTo(after.getValue(kind).first(), at) }
            if (kept == own && new.isEmpty()) continue
            out = rest + joinedRuleLaid(kept + new)
        }
        return if (out === panels) panels else out.sortedBy { it.startEpochMillis }
    }

    /** [panel], the rules', cut to [spans] of it. */
    private fun piecesOf(panel: TaskPanel, spans: List<TaskTimeRange>): List<TaskPanel> =
        spans.map { at -> if (at.startEpochMillis == panel.startEpochMillis) panel.copy(endEpochMillis = at.endEpochMillis) else movedTo(panel, at) }

    /** [panel], the rules', on [span], under the id of that place. */
    private fun movedTo(panel: TaskPanel, span: TaskTimeRange): TaskPanel =
        panel.copy(
            id = panel.id.substringBefore('/') + "/" + span.startEpochMillis + "/" + panel.id.substringAfter('/').substringAfter('/'),
            startEpochMillis = span.startEpochMillis, endEpochMillis = span.endEpochMillis,
        )

    /**
     * [panels] with what the rules put behind the chip giving way to the user's blocks over [windows]: a period of theirs is
     * not where a block of a task it refuses is, nor under a period of the user's of its kind or one that refuses it, nor is a
     * task of theirs where the user has another.
     */
    fun withRuleLaidUnderEdits(state: SchedulerState, panels: List<TaskPanel>, windows: List<TaskTimeRange>): List<TaskPanel> {
        val laid = panels.filter { p -> isRuleLaid(p) && windows.any { it.startEpochMillis < p.endEpochMillis && p.startEpochMillis < it.endEpochMillis } }
        if (laid.isEmpty()) return panels
        val tasks = TreeConstraints.tasksInPeriods(state)
        val edits =
            PanelRepeats.expand(state, windows.minOf { it.startEpochMillis }, windows.maxOf { it.endEpochMillis }, TimeZone.currentSystemDefault(), panels)
                .filter { (TimelineLevels.participates(it) || PanelRepeats.isOccurrence(it)) && windows.any { w -> w.startEpochMillis < it.endEpochMillis && it.startEpochMillis < w.endEpochMillis } }
        fun keepsOut(edit: TaskPanel, p: TaskPanel): Boolean =
            when {
                p.taskId != null && edit.isRestrictivePeriod -> periodRefuses(tasks, p.taskId, edit.restrictiveKind, state.periodKindConfig)
                p.taskId != null -> takesTheWidth(edit) && (edit.taskId == p.taskId || TreeConstraints.apart(state, edit.taskId, p.taskId))
                edit.isRestrictivePeriod -> edit.restrictiveKind == p.restrictiveKind || removalRefusesKind(edit.restrictiveKind, p.restrictiveKind, state.periodKindConfig)
                else -> periodRefuses(tasks, edit.taskId, p.restrictiveKind, state.periodKindConfig)
            }
        val cut = HashMap<String, List<TaskPanel>>()
        for (p in laid) {
            val span = listOf(TaskTimeRange(p.startEpochMillis, p.endEpochMillis))
            val left = subtractRegions(span, edits.filter { keepsOut(it, p) }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) })
            if (left != span) cut[p.id] = piecesOf(p, left)
        }
        return if (cut.isEmpty()) panels else panels.flatMap { cut[it.id] ?: listOf(it) }
    }

    /** Whether nobody else has room beside [panel], a task's block: neither placed to share the width nor at less than all of it. */
    fun takesTheWidth(panel: TaskPanel): Boolean = !panel.tmShare && (panel.presence ?: 1.0) >= 1.0

    /** A task the rules put behind the chip because of what the user placed there: its block, under an id of theirs. */
    internal fun ruleLaidRun(taskId: TaskId, title: String, startMillis: Long, endMillis: Long, presence: Double?): TaskPanel =
        TaskPanel(id = "$RULE_PERIOD_ID_PREFIX$startMillis/${taskId.value}", taskId = taskId, title = title, startEpochMillis = startMillis, endEpochMillis = endMillis, presence = presence)

    internal fun ruleLaidPanel(period: RestrictivePeriod, prefix: String): TaskPanel =
        TaskPanel(
            id = "$prefix${period.startMillis}/${period.kind}",
            taskId = null,
            title = PeriodKinds.periodTitle(period.kind),
            startEpochMillis = period.startMillis,
            endEpochMillis = period.endMillis,
            noScreen = PeriodKinds.legacyNoScreenFlag(period.kind),
            inactivity = PeriodKinds.legacyInactivityFlag(period.kind),
            periodKind = period.kind,
            // (nobody pinned it: the box reads unchecked until an edit by hand makes it the user's)
            periodUnpinned = true,
        )

    /** [laid], all of the rules' ([isRuleLaid]), with those of one kind that touch in one block: the first's, going on. */
    fun joinedRuleLaid(laid: List<TaskPanel>): List<TaskPanel> =
        laid.groupBy { listOf(it.taskId, it.restrictiveKind, isBroughtByRules(it), it.presence) }.values.flatMap { same ->
            val out = ArrayList<TaskPanel>()
            for (p in same.sortedBy { it.startEpochMillis }) {
                val last = out.lastOrNull()
                if (last == null || p.startEpochMillis > last.endEpochMillis) out += p
                else if (p.endEpochMillis > last.endEpochMillis) out[out.size - 1] = last.copy(endEpochMillis = p.endEpochMillis)
            }
            out
        }

    /**
     * The wake time (minutes since local midnight) for the local day [dateEpochDay], after applying the
     * 15-min-per-2-days drift toward [SleepSchedule.goalWakeMinutes]. Returns the plain
     * [SleepSchedule.wakeMinutes] when there is no anchor or it is already at the goal. Pure.
     *
     * User rule 2026-10-13: **a goal with a DATE** ([SleepSchedule.goalWakeEpochDay]) is reached on that day — the
     * wake time goes evenly from the anchor day's to the goal's, a whole minute at a time and never past it, and is
     * the goal's from then on (at once where the date is not after the anchor).
     */
    fun effectiveWakeMinutes(sleep: SleepSchedule, dateEpochDay: Long): Int {
        val anchor = sleep.anchorEpochDay ?: return sleep.wakeMinutes
        if (sleep.goalWakeMinutes == sleep.wakeMinutes) return sleep.wakeMinutes
        val goalDay = sleep.goalWakeEpochDay
        if (goalDay != null) {
            val span = goalDay - anchor
            if (span <= 0 || dateEpochDay >= goalDay) return sleep.goalWakeMinutes
            val done = (dateEpochDay - anchor).coerceAtLeast(0)
            return sleep.wakeMinutes + ((sleep.goalWakeMinutes - sleep.wakeMinutes).toLong() * done / span).toInt()
        }
        val steps = ((dateEpochDay - anchor) / 2).coerceAtLeast(0)
        val maxShift = abs(sleep.goalWakeMinutes - sleep.wakeMinutes).toLong()
        val shift = (steps * 15).coerceIn(0, maxShift).toInt()
        val direction = if (sleep.goalWakeMinutes > sleep.wakeMinutes) 1 else -1
        return sleep.wakeMinutes + direction * shift
    }

    /**
     * The next scheduled wake instant strictly after [nowMillis] — the first local day's
     * `startOfDay + effectiveWakeMinutes` that is still in the future. Used by the Sleep/Work toggle to decide
     * how long a "Sleep" press keeps the account in sleeping mode (the button auto-resets to "Sleep" once this
     * instant passes). Falls back to `now + 24h` when [sleep] is null (no schedule to derive a wake time from).
     */
    fun nextWakeInstantMillis(sleep: SleepSchedule?, nowMillis: Long, timeZone: TimeZone): Long {
        if (sleep == null) return nowMillis + 24L * 60 * MILLIS_PER_MINUTE
        var date = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(timeZone).date
        repeat(2) {
            val wakeMillis =
                date.atStartOfDayIn(timeZone).toEpochMilliseconds() +
                    effectiveWakeMinutes(sleep, date.toEpochDays().toLong()).toLong() * MILLIS_PER_MINUTE
            if (wakeMillis > nowMillis) return wakeMillis
            date = date.plus(DatePeriod(days = 1))
        }
        // Both today's and tomorrow's wake already passed relative to `now` (only possible at a day boundary
        // corner); one more day is always in the future.
        return date.atStartOfDayIn(timeZone).toEpochMilliseconds() +
            effectiveWakeMinutes(sleep, date.toEpochDays().toLong()).toLong() * MILLIS_PER_MINUTE
    }

    /**
     * The nightly sleep windows `[wake(day) − duration, wake(day))` (one per local day whose window
     * intersects `[fromMillis, toMillis)`) as obstacle panels (`sleep = true`, null taskId, "Sleep").
     * The wake time per day follows [effectiveWakeMinutes] so the window drifts with the goal. Empty when
     * [sleep] is null or has a non-positive duration.
     */
    fun sleepPanels(
        sleep: SleepSchedule?,
        fromMillis: Long,
        toMillis: Long,
        timeZone: TimeZone,
    ): List<TaskPanel> {
        if (sleep == null || sleep.sleepDurationMinutes <= 0 || toMillis <= fromMillis) return emptyList()
        val durationMillis = sleep.sleepDurationMinutes.toLong() * MILLIS_PER_MINUTE
        val fromDate = Instant.fromEpochMilliseconds(fromMillis).toLocalDateTime(timeZone).date
        val toDate = Instant.fromEpochMilliseconds(toMillis).toLocalDateTime(timeZone).date
        val result = mutableListOf<TaskPanel>()
        // A window is indexed by its wake day; the window starts the previous evening, so begin one day
        // early to catch a window already in progress at [fromMillis].
        var date = fromDate.minus(DatePeriod(days = 1))
        val lastDate = toDate.plus(DatePeriod(days = 1))
        while (date <= lastDate) {
            val epochDay = date.toEpochDays().toLong()
            val wakeMillis =
                date.atStartOfDayIn(timeZone).toEpochMilliseconds() +
                    effectiveWakeMinutes(sleep, epochDay).toLong() * MILLIS_PER_MINUTE
            val sleepStart = wakeMillis - durationMillis
            // A night whose window the user dragged away is a period of its own on the calendar, not the schedule's.
            if (epochDay !in sleep.skippedWakeEpochDays && wakeMillis > fromMillis && sleepStart < toMillis) {
                result.add(
                    TaskPanel(
                        id = "sleep/$epochDay",
                        taskId = null,
                        title = "Sleep",
                        startEpochMillis = sleepStart,
                        endEpochMillis = wakeMillis,
                        sleep = true,
                    ),
                )
            }
            date = date.plus(DatePeriod(days = 1))
        }
        return result
    }

    /** The sleep windows from [sleepPanels] as occupied time ranges, for scheduler obstacle math. */
    fun sleepRegions(sleep: SleepSchedule?, fromMillis: Long, toMillis: Long, timeZone: TimeZone): List<TaskTimeRange> =
        sleepPanels(sleep, fromMillis, toMillis, timeZone).map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }

    /**
     * PRD §17 **the hour before bed, as the period it is**: `[bedtime − [BEFORE_BED_MILLIS], bedtime)` for
     * every §17 sleep window intersecting `[fromMillis, toMillis)`, laid as a restrictive period of
     * [PeriodKinds.BEFORE_BED].
     *
     * Derived from [sleepPanels], never from a second reading of the schedule, so the wind-down cannot drift
     * away from the bedtime it is measured back from — the wake time drifts toward its goal
     * ([effectiveWakeMinutes]) and the hour drifts with it. The window is asked one [BEFORE_BED_MILLIS] wider
     * on the right, because a sleep window that starts just past [toMillis] still has an hour inside it.
     *
     * **This is the whole of the rule.** No task that needs the eyes is scheduled here because of what the kind brings
     * ([PeriodKinds.DEFAULT_COMBINATIONS]), and there is nothing else anywhere that says so. The panel carries the KIND and
     * no legacy flag — it is not an `inactivity` period wearing a different name — and the calendar draws it
     * as the empty orange-outlined box every period a repeating rule lays is drawn as.
     *
     * **A night whose Sleep window was dragged keeps its hour, before the window where it now stands** (anomaly
     * 2026-10-16: dragging a window's start later made the hour vanish instead of following it). [movedWindowStarts]
     * maps such a night's wake day to the start of the period the hand made of its window ([movedSleepWindowStarts]);
     * the hour keeps the night's id, so it is dragged away from the moved window exactly as from a scheduled one.
     */
    fun beforeBedPanels(
        sleep: SleepSchedule?,
        fromMillis: Long,
        toMillis: Long,
        timeZone: TimeZone,
        movedWindowStarts: Map<Long, Long> = emptyMap(),
    ): List<TaskPanel> {
        // Its length is the schedule's ([beforeBedMillis], user rule 2026-10-09); a schedule that asks for none has none.
        val length = beforeBedMillis(sleep)
        if (toMillis <= fromMillis || length <= 0L) return emptyList()
        val moved =
            movedWindowStarts.mapNotNull { (day, bedtime) ->
                val start = bedtime - length
                if (sleep == null || day !in sleep.skippedWakeEpochDays || day in sleep.skippedBeforeBedEpochDays ||
                    bedtime <= fromMillis || start >= toMillis
                ) {
                    null
                } else {
                    TaskPanel(
                        id = BEFORE_BED_PANEL_ID_PREFIX + day,
                        taskId = null,
                        title = BEFORE_BED_PANEL_TITLE,
                        startEpochMillis = start,
                        endEpochMillis = bedtime,
                        periodKind = PeriodKinds.BEFORE_BED,
                    )
                }
            }
        val scheduled = sleepPanels(sleep, fromMillis, toMillis + length, timeZone).mapNotNull { window ->
            val start = window.startEpochMillis - length
            val end = window.startEpochMillis
            val dragged = window.id.removePrefix("sleep/").toLongOrNull() in sleep?.skippedBeforeBedEpochDays.orEmpty()
            if (end <= fromMillis || start >= toMillis || dragged) {
                null
            } else {
                TaskPanel(
                    id = BEFORE_BED_PANEL_ID_PREFIX + window.id.removePrefix("sleep/"),
                    taskId = null,
                    title = BEFORE_BED_PANEL_TITLE,
                    startEpochMillis = start,
                    endEpochMillis = end,
                    periodKind = PeriodKinds.BEFORE_BED,
                )
            }
        }
        return if (moved.isEmpty()) scheduled else (moved + scheduled).sortedBy { it.startEpochMillis }
    }

    /**
     * [beforeBedPanels] of [state]'s schedule, the nights whose window was dragged included — and **the hour before
     * each stretch of a night that resumes after a block the user placed in it** (`default constraints and optimization goals.md`:
     * `"sleep" → "1h before bed" on [l − 1h, l) where possible`). The night gives way to the block
     * ([placedRefusing], R96: *"edits from the user win over what is on the line"*), so where it resumes is a left
     * edge `l` of "sleep" like its bedtime is. Where the block itself stands the hour cannot be chosen; the readers
     * cut it there as they cut the night ([projectedSleepPeriods], the calendar's [giveWayToPlacedTasks]).
     *
     * Nor where the user's rules leave no place for it ([hoursKeptOut], the chip in [mode]): cut there, its pieces keep its id.
     */
    fun beforeBedPanels(state: SchedulerState, fromMillis: Long, toMillis: Long, timeZone: TimeZone, mode: Int = DynamicPeriods.MODE_AT_SCREEN): List<TaskPanel> {
        val hours = beforeBedPanelsUnderTheRules(state, fromMillis, toMillis, timeZone)
        if (hours.isEmpty() || !UserRules.canKeepOut(state, listOf(PeriodKinds.BEFORE_BED))) return hours
        val keptOut = hoursKeptOut(state, hours.minOf { it.startEpochMillis }, hours.maxOf { it.endEpochMillis }, timeZone, mode)
        if (keptOut.isEmpty()) return hours
        return hours.flatMap { hour ->
            subtractRegions(listOf(TaskTimeRange(hour.startEpochMillis, hour.endEpochMillis)), keptOut).map { hour.copy(startEpochMillis = it.startEpochMillis, endEpochMillis = it.endEpochMillis) }
        }
    }

    private class HoursKeptOut(val read: List<Any?>, val fromMillis: Long, val untilMillis: Long, val keptOut: List<TaskTimeRange>)

    /** The last few answers of [hoursKeptOut]: the plan, the breaks and the calendar ask for the same nights in turn. */
    @kotlin.concurrent.Volatile
    private var hoursKeptOut: List<HoursKeptOut> = emptyList()

    /**
     * Where the user's rules leave no place for the hour before bed between [fromMillis] and [toMillis] (*""sleep" → "1h before bed" [-1h, 0] at l where it
     * is possible, with a bigger priority than optimization goals"*): read on what the user put there and the nights, whatever the plan and its breaks.
     */
    private fun hoursKeptOut(state: SchedulerState, fromMillis: Long, toMillis: Long, timeZone: TimeZone, mode: Int): List<TaskTimeRange> {
        // (whole days, so that a chip moving on asks for the same)
        val from = fromMillis / MILLIS_PER_DAY * MILLIS_PER_DAY
        // (and the day after: what a rule says of what is there can reach back over the hour)
        val until = (toMillis / MILLIS_PER_DAY + 2) * MILLIS_PER_DAY
        val users = state.panels.filter { it.isRestrictivePeriod && !it.screenBreak && !isRuleLaid(it) && !isDerivedNight(it) || !it.isRestrictivePeriod && isUsersEdit(it) }
        val on = LineModes.onAt(state.modeSwitches, Long.MAX_VALUE)
        val read =
            listOf(
                users, on, mode, timeZone, state.userRules, state.hiddenPanels, state.periodCrossings, state.sleep, state.tasks, state.lists, state.cells, state.categories,
                state.periodKinds, state.periodKindStyles, state.periodCombinations,
            )
        hoursKeptOut.firstOrNull { it.fromMillis <= from && it.untilMillis >= until && it.read == read }?.let { return it.keptOut }
        val panels = PanelRepeats.expand(state.copy(panels = users), from - MILLIS_PER_DAY, until, timeZone, afterCrossings(users, state.periodCrossings, state.periodKindConfig))
        val standing = restrictivePeriodsOf(panels, state.periodKindConfig) + nightPeriods(state, from - MILLIS_PER_DAY, until, timeZone)
        val hours =
            subtractRegions(
                beforeBedPanelsUnderTheRules(state, from, until, timeZone).map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) },
                placedRefusing(state, PeriodKinds.BEFORE_BED, from - MILLIS_PER_DAY, until, timeZone),
            )
        fun items(periods: List<RestrictivePeriod>) = userRulesItems(state, panels, periods, from, until)
        val without = items(standing)
        // (as the breaks: one that would ask what cannot be begins later, and asks again from there)
        var unfit = emptyList<TaskTimeRange>()
        var keptOut: List<TaskTimeRange>
        var left = HOURS_READ_AGAIN
        while (true) {
            val there = subtractRegions(hours, unfit)
            val asked =
                UserRules.outputs(
                    state, if (there.isEmpty()) without else items(standing + there.map { RestrictivePeriod(it.startEpochMillis, it.endEpochMillis, PeriodKinds.BEFORE_BED) }),
                    from, until, mode, on = on, withoutBreaks = if (there.isEmpty()) null else without, kinds = listOf(PeriodKinds.BEFORE_BED),
                )
            keptOut = mergeOccupied((asked.underTheBreaks ?: asked).keptOut[PeriodKinds.BEFORE_BED].orEmpty() + unfit)
            if (asked.unfit.isEmpty() || there.isEmpty()) break
            // (still none that fits: there is no hour)
            val more = if (--left == 0) there else asked.unfit.map { TaskTimeRange(it.startMillis, it.endMillis) }
            unfit = mergeOccupied(unfit + more)
        }
        hoursKeptOut = (listOf(HoursKeptOut(read, from, until, keptOut)) + hoursKeptOut).take(4)
        return keptOut
    }

    /** How many times the rules are read again for an hour before bed that begins later ([hoursKeptOut]). */
    private const val HOURS_READ_AGAIN: Int = 20

    /** Whether [panel] is a night of the schedule, or the hour before one: what it lays again wherever it is asked. */
    private fun isDerivedNight(panel: TaskPanel): Boolean = (panel.sleep && panel.id.startsWith("sleep/")) || panel.id.startsWith(BEFORE_BED_PANEL_ID_PREFIX)

    private fun beforeBedPanelsUnderTheRules(state: SchedulerState, fromMillis: Long, toMillis: Long, timeZone: TimeZone): List<TaskPanel> {
        val hours = beforeBedPanels(state.sleep, fromMillis, toMillis, timeZone, movedSleepWindowStarts(state))
        val length = beforeBedMillis(state.sleep)
        if (length <= 0L || toMillis <= fromMillis) return hours
        val placed = placedRefusing(state, PeriodKinds.SLEEP, fromMillis - MILLIS_PER_DAY, toMillis + length + MILLIS_PER_DAY, timeZone)
        if (placed.isEmpty()) return hours
        // A night whose bedtime a block covers starts where the block ends: its hour is read from there, not from the
        // bedtime (no "sleep" starts at the bedtime any more).
        val windows = sleepPanels(state.sleep, fromMillis, toMillis + length, timeZone)
        val covered =
            windows.filter { w -> placed.any { it.startEpochMillis <= w.startEpochMillis && w.startEpochMillis < it.endEpochMillis } }
                .map { BEFORE_BED_PANEL_ID_PREFIX + it.id.removePrefix("sleep/") }.toSet()
        val resumed =
            windows.flatMap { window ->
                if (placed.none { it.startEpochMillis < window.endEpochMillis && window.startEpochMillis < it.endEpochMillis }) return@flatMap emptyList()
                subtractRegions(listOf(TaskTimeRange(window.startEpochMillis, window.endEpochMillis)), placed)
                    .filter { it.startEpochMillis > window.startEpochMillis && it.startEpochMillis > fromMillis && it.startEpochMillis - length < toMillis }
                    .map {
                        TaskPanel(
                            id = BEFORE_BED_PANEL_ID_PREFIX + window.id.removePrefix("sleep/") + "@" + it.startEpochMillis,
                            taskId = null,
                            title = BEFORE_BED_PANEL_TITLE,
                            startEpochMillis = it.startEpochMillis - length,
                            endEpochMillis = it.startEpochMillis,
                            periodKind = PeriodKinds.BEFORE_BED,
                        )
                    }
            }
        if (resumed.isEmpty() && covered.isEmpty()) return hours
        return (hours.filter { it.id !in covered } + resumed).sortedBy { it.startEpochMillis }
    }

    /**
     * **Where a period of [kind] the rules lay gives way to the user** (R96: *"edits from the user win over what is on
     * the line"*): the blocks the user placed ([isUserPlaced]) whose task refuses [kind] ([periodRefuses]) — its tree
     * rules say `task >0% → no [kind]`, and the block is the user's edit, the period a rule's. The night and its hour
     * ([projectedSleepPeriods], [beforeBedPanels]) are cut there, as the calendar cuts them
     * ([giveWayToPlacedTasks]).
     */
    fun placedRefusing(state: SchedulerState, kind: String, fromMillis: Long, toMillis: Long, timeZone: TimeZone): List<TaskTimeRange> =
        mergeOccupied(
            PanelRepeats.expand(state, fromMillis, toMillis, timeZone).filter {
                it.endEpochMillis > it.startEpochMillis && it.endEpochMillis > fromMillis && it.startEpochMillis < toMillis &&
                    !it.chore && isUsersEdit(it) &&
                    if (it.isRestrictivePeriod) removalRefusesKind(it.restrictiveKind, kind, state.periodKindConfig)
                    else it.taskId != null && periodRefuses(TreeConstraints.tasksInPeriods(state), it.taskId, kind, state.periodKindConfig)
            }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) },
        )

    /**
     * Whether a period of [removalKind] — the "x -> no B" of a period B removed ([PeriodKinds.noPeriodKind],
     * `docs/scheduler/calendar requirements.md`), or a "no break" ([PeriodKinds.periodsKeptOutBy]) — refuses an element of [kind]:
     * B's own kind, and every kind that brings it (*""sleep" → "looking 20 feet away""*, *""looking 20 feet away" → no "exhausting
     * the eyes""*: a night there would bring back the "no screen" the user removed). A "no break" says nothing of a night: *"the
     * placement of "sleep" has a higher priority than the constraints"*.
     */
    fun removalRefusesKind(removalKind: String, kind: String, config: PeriodKindConfig): Boolean {
        val refused = PeriodKinds.periodsKeptOutBy(removalKind)
        if (refused.isEmpty() || removalKind == PeriodKinds.NO_BREAK && kind == PeriodKinds.SLEEP) return false
        return kind in refused || config.kindsOf(kind).any { it in refused }
    }

    /**
     * The nights whose Sleep window the hand moved out of the schedule, by wake day, to where the period it became
     * starts now (its earliest piece, [TaskPanel.patternOrigin] `sleep/<wake day>`). Empty while no night was dragged.
     */
    fun movedSleepWindowStarts(state: SchedulerState): Map<Long, Long> {
        val skipped = state.sleep?.skippedWakeEpochDays.orEmpty()
        if (skipped.isEmpty()) return emptyMap()
        val out = HashMap<Long, Long>()
        for (p in state.panels) {
            if (!p.patternOrigin.startsWith(SLEEP_ORIGIN_PREFIX) || p.restrictiveKind != PeriodKinds.SLEEP) continue
            val day = p.patternOrigin.removePrefix(SLEEP_ORIGIN_PREFIX).toLongOrNull() ?: continue
            if (day !in skipped) continue
            out[day] = minOf(out[day] ?: Long.MAX_VALUE, p.startEpochMillis)
        }
        return out
    }

    /** The id prefix of a Sleep schedule's night ([sleepPanels]), as a moved window's [TaskPanel.patternOrigin] names it. */
    private const val SLEEP_ORIGIN_PREFIX: String = "sleep/"

    /**
     * PRD §15: a screen break that **happened** — the object the "what serves a break" rules are written
     * against. [range] is the span it occupied, so its `end` is the rest instant a shorter break anchors to.
     */
    data class PastScreenBreak(val title: String, val key: String, val range: TaskTimeRange)

    /**
     * `side-dev/README.md` § *Restrictive Period* + the period edit window: **the COMPANION periods [periods]
     * carry** — for every period, one period of each kind the account says is *"always present when this period
     * is present"* ([PeriodKindConfig.impliedKinds], transitive), over the same span. By default that is the
     * no-screen period every `sleep` window and every `before bed` hour carries (PRD §17,
     * [PeriodKinds.defaultStyle]).
     *
     * Plus the account's **combination rules** ([PeriodKindConfig.closeRegions]): where periods of every kind of a
     * rule overlap, the kinds it implies are present over the overlap — by default, **where a period asserting a
     * computer layer (real or fake) overlaps one asserting a phone layer, the stretch is a [PeriodKinds.NO_SCREEN]
     * period** ([PeriodKinds.DEFAULT_COMBINATIONS]; [assertedNoScreenRanges] reads the same closure).
     *
     * Per kind, the spans a period of that very kind already covers are SUBTRACTED, and overlapping companions
     * are merged, because the plan multiplies the resiliences of every covering period
     * ([PeriodKinds.multiplier]): handing it the same stretch twice would square a task's resilience to the kind
     * and silently halve the share of anybody sitting between 0 and 1. A `0` and a `1` would not have noticed,
     * which is exactly why this is written down.
     *
     * An implication, never a panel: nothing is laid, so there is nothing to drift, edit or sync. **Whoever
     * builds periods outside `state.panels` must hand them in here** (the fill's `dynamicBase`, the calendar's
     * projected wind-down hours) — mapping a period by hand drops its companions.
     */
    fun companionPeriods(periods: List<RestrictivePeriod>, config: PeriodKindConfig): List<RestrictivePeriod> {
        val own = LinkedHashMap<String, MutableList<TaskTimeRange>>()
        val manual = LinkedHashMap<String, MutableList<TaskTimeRange>>()
        for (period in periods) {
            if (period.kind.isEmpty() || period.endMillis <= period.startMillis) continue
            val span = TaskTimeRange(period.startMillis, period.endMillis)
            own.getOrPut(period.kind) { ArrayList() } += span
            if (period.manual) manual.getOrPut(period.kind) { ArrayList() } += span
        }
        if (own.isEmpty()) return emptyList()
        val closed = config.closeRegions(own, manual)
        return closed.flatMap { (kind, spans) ->
            val explicit = own[kind]?.let(::mergeOccupied).orEmpty()
            subtractRegions(spans, explicit).map {
                RestrictivePeriod(
                    startMillis = it.startEpochMillis,
                    endMillis = it.endEpochMillis,
                    kind = kind,
                    label = PeriodKinds.periodTitle(kind),
                )
            }
        }
    }

    /** Whether [panel] is a period the user placed that an older build's crossings ([PeriodCrossing]) are read for. */
    fun retractsAtScreen(panel: TaskPanel, config: PeriodKindConfig): Boolean =
        panel.isRestrictivePeriod && isUserPlaced(panel) && config.isOrImpliesNoScreen(panel.restrictiveKind)

    /**
     * **the periods less what the line of an earlier build crossed of them at a screen** ([crossings], and [live]) —
     * each period the user stated that is or carries "no screen" ([retractsAtScreen]). No line crosses one any more: the
     * mode at the chip and the user's actions are read beside the period ([EyeBreaks]). The ONE reading of it: the plan,
     * the break machine, the calendar and the Search window all take their periods through here.
     *
     * A piece under a minute is no period ([MIN_MANUAL_ENTRY_MILLIS]). Where the line crossed the middle of a period, it
     * stands in two pieces; the first keeps the panel's id.
     */
    fun afterCrossings(
        panels: List<TaskPanel>,
        crossings: Map<String, org.example.project.scheduler.state.PeriodCrossing>,
        config: PeriodKindConfig,
        live: TaskTimeRange? = null,
    ): List<TaskPanel> {
        if (crossings.isEmpty() && live == null) return panels
        return panels.flatMap { panel ->
            if (!retractsAtScreen(panel, config)) return@flatMap listOf(panel)
            val crossing = crossings[panel.id]
            val walking =
                live?.let { TaskTimeRange(maxOf(it.startEpochMillis, crossing?.sinceMillis ?: Long.MIN_VALUE), it.endEpochMillis) }
                    ?.takeIf { it.endEpochMillis > it.startEpochMillis }
            val crossed = crossing?.ranges.orEmpty() + listOfNotNull(walking)
            if (crossed.none { it.startEpochMillis < panel.endEpochMillis && panel.startEpochMillis < it.endEpochMillis }) {
                return@flatMap listOf(panel)
            }
            subtractRegions(listOf(TaskTimeRange(panel.startEpochMillis, panel.endEpochMillis)), crossed)
                .filter { it.endEpochMillis - it.startEpochMillis >= MIN_MANUAL_ENTRY_MILLIS }
                .mapIndexed { i, piece ->
                    panel.copy(
                        id = if (i == 0) panel.id else panel.id + CROSSED_PIECE_SEPARATOR + i,
                        startEpochMillis = piece.startEpochMillis,
                        endEpochMillis = piece.endEpochMillis,
                    )
                }
        }
    }

    /** What the id of a later piece of a crossed period carries after the panel's own ([afterCrossings]). */
    const val CROSSED_PIECE_SEPARATOR: String = "~"

    /** [state]'s panels as they stand once the line has crossed them ([afterCrossings]). */
    fun statedPanels(state: SchedulerState): List<TaskPanel> =
        afterCrossings(state.panels, state.periodCrossings, state.periodKindConfig)








    /**
     * Everything a placement reads, as one value: the periods, the pre-placed blocks, the tasks (who may run where,
     * for the check at the line), and the banked record with the break machine the line carries.
     */
    data class BreakEnvironment(
        val periods: List<RestrictivePeriod>,
        val blocks: List<PlanBlock>,
        val tasks: List<PlanTask>,
        val frozen: FrozenScreenBreaks?,
        /** Where the user's rules say who may be there, and who may not ([UserRules.Outputs.periods]). */
        val whoMayBe: List<RestrictivePeriod> = emptyList(),
        /** The periods, breaks included, as they are before the plan lays any run: for the user's rules that ask ([UserRules.outputs]). */
        val unplanned: List<RestrictivePeriod>? = null,
        /**
         * Out of a break the user's rules read, who needs the eyes, where they and that break could not agree: with it, they ask what
         * moves it, and without that it is back (`"5min break" → no "S0" on [l - 30min, l]`, "S0" the only task there is: the rest that
         * makes is where the break goes back to). Nobody there, there is no break to read. Of [whoMayBe].
         */
        val paused: List<RestrictivePeriod> = emptyList(),
    )

    /**
     * `side-dev/README.md` § *3 Dynamic Restrictive Period*: **THE environment the three are placed over — the one
     * funnel the fill, the calendar, the cue sweep, the published pause-cue due and the banking all ask**, so a
     * break the calendar draws is the break the plan was built around and the break the app announces, however
     * far ahead the calendar is looking.
     *
     * - **periods**: every standing period the panels hold ([restrictivePeriodsOf] — the user's own, a break the app
     *   conducted, the materialized past sleep), the §17 windows and wind-down hours PROJECTED from [nowMillis] to
     *   [untilMillis] ([projectedSleepPeriods]; the fill's own derived `sleep/…` and `before-bed/…` panels are left
     *   out and re-projected, so a caller looking further than the last fill is not handed a timeline that stops at
     *   its horizon), and what the user's rules put on the line, read again from [nowMillis] on ([withoutLaidAgain]).
     *   And where nothing puts "exhausting the eyes" ([eyesRests]).
     * - **blocks**: the pre-placed tasks ([isSchedulerFixed]).
     * - **tasks**: the rule state at the line ([planTasksOf]).
     */
    fun breakEnvironment(
        state: SchedulerState,
        nowMillis: Long,
        untilMillis: Long,
        timeZone: TimeZone,
        mode: Int = DynamicPeriods.MODE_AT_SCREEN,
        frozen: FrozenScreenBreaks? = null,
        tasks: List<PlanTask> = planTasksOf(state, nowMillis),
        /** The runs and the breaks the user's rules read ahead of the line, instead of [state]'s: the plan a fill is making ([fillSchedule]). */
        planned: List<TaskPanel>? = null,
        /** Who that plan keeps out, and where, whatever the rules say of it ([heldToUserRules], [heldToItsBreaks]): nobody is there. */
        held: List<RestrictivePeriod> = emptyList(),
    ): BreakEnvironment {
        // (a break of the window's last minutes is placed by the rest it would be in, which goes on past them)
        val seenUntil = maxOf(nowMillis, untilMillis) + SEEN_PAST_WINDOW_MILLIS
        // Every occurrence of a repeating period or block over what the machine reads, from the lookback on.
        val panels = PanelRepeats.expand(state, nowMillis - DYNAMIC_PLACEMENT_LOOKBACK_MILLIS, seenUntil, timeZone, statedPanels(state))
        // (from where the machine stands: a line that leaps over a night, or over its hour, meets no break in it)
        val machineAt = minOf(nowMillis, frozen?.machine?.atMillis ?: nowMillis)
        val base = periodsUnderTheBreaks(state, withoutLaidAgain(panels, nowMillis), nowMillis, machineAt, seenUntil, timeZone, frozen, mode)
        fun withRests(periods: List<RestrictivePeriod>, whoMayBe: List<RestrictivePeriod> = emptyList()) =
            periods + eyesRests(state, panels, periods, whoMayBe, planned, frozen, machineAt - DYNAMIC_PLACEMENT_LOOKBACK_MILLIS, nowMillis, seenUntil, mode)
        // What the rules say is read from the chip on: on the way the machine has still to go to it, what they refused there.
        var onTheWay = emptyList<RestrictivePeriod>()
        // The user's rules hold with the default ones (R43): what they place is on the line the machine reads, with the
        // companions its kind carries, as a period drawn there would be; and where they leave no place for a break, none is chosen.
        // It is read without the breaks ahead: *"This check ignores screen breaks placed by the constraints"*.
        fun periodsWith(read: RuledBreaks): List<RestrictivePeriod> {
            val laid = read.under.laid
            for (k in read.under.keptAround) {
                read.keeps += RestrictivePeriod(nowMillis, seenUntil, PeriodKinds.breakKeepsKind(breakLabelOfKind(k.by) ?: continue, breakLabelOfKind(k.kind) ?: continue, k.fromMillis, k.toMillis), "the rules")
            }
            // (whom a break itself asks for is no rest it could be put in: it would follow its own demand)
            val itsOwn =
                if (read.ruled.underTheBreaks == null) emptyList()
                else {
                    fun only(of: UserRules.Outputs) = mergeOccupied(of.periods.filter { it.kind == PeriodKinds.ONLY_TASKS }.map { TaskTimeRange(it.startMillis, it.endMillis) })
                    subtractRegions(only(read.ruled), only(read.under)).flatMap { t ->
                        dynamicPeriodSpecs(state.screenBreaks).map { RestrictivePeriod(t.startEpochMillis, t.endEpochMillis, PeriodKinds.breakPausedKind(it.label), "the rules") }
                    }
                }
            val refused = breaksKeptOut(read.under.keptOut) + read.unfit + read.keeps + onTheWay + itsOwn
            // (one of a break's own kind is that break: the machine enters it there, as it does the user's, [breakRefusals])
            val placed = laid.mapNotNull { p -> breakLabelOfKind(p.kind)?.let { RestrictivePeriod(p.startMillis, p.endMillis, PeriodKinds.breakPlacedKind(it), p.label) } }
            return withRests(
                if (laid.isEmpty() && refused.isEmpty()) base else base + laid + companionPeriods(laid, state.periodKindConfig) + placed + refused,
                read.under.periods - laid.toSet() + held + read.paused,
            )
        }
        if (state.userRules.isBlank()) return BreakEnvironment(withRests(base, held), preplacedBlocks(panels), tasks, frozen)
        onTheWay = if (frozen?.continuesAt(nowMillis) == true) refusedBehind(state, panels, base, frozen, machineAt, nowMillis, mode) else emptyList()
        val readsBreaks = UserRules.readsBreaks(state)
        fun breaksOn(read: RuledBreaks) =
            screenBreakPanels(state.screenBreaks, nowMillis, untilMillis, periodsWith(read), mode, frozen).filterNot(::isDraggedScreenBreak)
        // The first break that is in one of two readings only — a 20s one comes after what the others do — as a pause: [BreakEnvironment.paused].
        fun pauseAt(a: List<TaskPanel>, b: List<TaskPanel>): RestrictivePeriod? {
            fun said(breaks: List<TaskPanel>) = breaks.filter { it.restrictiveKind != PeriodKinds.BREAK_KINDS.first() }.map { Triple(it.restrictiveKind, it.startEpochMillis, it.endEpochMillis) }
            val (kind, start, _) = ((said(a) - said(b).toSet()) + (said(b) - said(a).toSet())).minByOrNull { it.second } ?: return null
            val length = dynamicPeriodSpecs(state.screenBreaks).firstOrNull { DynamicPeriods.breakKind(it.label) == kind }?.durationMillis ?: return null
            return RestrictivePeriod(start, start + length, PeriodKinds.NO_TASKS, "the rules", without = leavesOnScreen(state).mapTo(LinkedHashSet()) { it.id })
        }
        // The rules read on [line], and — asked for, or read by one of them — the breaks that fall with what they ask.
        fun readOn(line: List<TaskPanel>, unplanned: List<RestrictivePeriod>?): RuledBreaks {
            val (breaks, others) = line.partition { it.screenBreak }
            val (lived, ahead) = breaks.filterNot(::isDraggedScreenBreak).partition { it.endEpochMillis <= nowMillis }
            fun itemsWith(ahead: List<TaskPanel>) = userRulesItems(state, others, base + (lived + ahead).map(::screenBreakPeriod), nowMillis, untilMillis, frozen)
            fun read(ahead: List<TaskPanel>) =
                UserRules.outputs(
                    state, itemsWith(ahead), nowMillis, untilMillis, mode,
                    unplanned = unplanned?.let { userRulesItems(state, emptyList(), it, nowMillis, untilMillis) },
                    withoutBreaks = if (ahead.isEmpty()) null else itemsWith(emptyList()), kinds = PeriodKinds.BREAK_KINDS,
                )
            // Where a rule reads the breaks, what it asks because of them is what they are placed by: each is read with
            // the other until they agree, from the breaks known — a reading settles at least the first one that moved. Breaks read
            // before would come back for ever: nobody is left where the first of them turns.
            var on = if (readsBreaks) ahead else emptyList()
            val out = RuledBreaks(read(on), lived)
            if (readsBreaks) {
                val seen = HashSet<List<Triple<String, Long, Long>>>()
                var left = BREAKS_READ_AGAIN
                while (true) {
                    if (out.moreUnfit(settled = false)) seen.clear()
                    val next = breaksOn(out)
                    if (sameBreaks(next, on)) {
                        if (!out.moreUnfit(settled = true)) break
                        seen.clear()
                    } else {
                        val pause = if (seen.add(next.map { Triple(it.restrictiveKind, it.startEpochMillis, it.endEpochMillis) })) null else pauseAt(on, next)
                        if (pause != null && pause !in out.paused) {
                            out.paused += pause
                            seen.clear()
                        }
                        on = next
                        out.ruled = read(on)
                    }
                    if (--left == 0) {
                        org.example.project.scheduler.platform.Diagnostics.log("user rules: they and the breaks did not agree in $BREAKS_READ_AGAIN readings")
                        break
                    }
                }
            }
            out.breaks = lived + on
            return out
        }
        val settled = panels.filterNot { (isScheduledRun(it) || it.screenBreak) && it.endEpochMillis > nowMillis }
        // (the same for every plan made at this instant: what a run would make them ask is weighed against it)
        val unplanned =
            if (!UserRules.placesPeriodsAfar(state)) null
            else {
                val read = readOn(settled + panels.filter { it.screenBreak && it.endEpochMillis > nowMillis && readsBreaks }, null)
                val laid = read.ruled.laid
                base + laid + companionPeriods(laid, state.periodKindConfig) + (if (readsBreaks) read.breaks else read.breaks + breaksOn(read)).map(::screenBreakPeriod)
            }
        val read = readOn(if (planned == null) panels else settled + planned, unplanned)
        return BreakEnvironment(
            periodsWith(read), preplacedBlocks(panels), tasks, frozen,
            whoMayBe = read.ruled.periods - read.ruled.laid.toSet() + read.paused, unplanned = unplanned, paused = read.paused,
        )
    }

    /** What the user's rules say of a line ([ruled]), with the breaks that fall with it ([breakEnvironment]). */
    private class RuledBreaks(var ruled: UserRules.Outputs, var breaks: List<TaskPanel>) {
        /** What the breaks are placed by. */
        val under: UserRules.Outputs get() = ruled.underTheBreaks ?: ruled

        /** [BreakEnvironment.paused]. */
        val paused = ArrayList<RestrictivePeriod>()

        /** What each break keeps out around it, as the machine reads it: said by one that is on the line, true of all. */
        val keeps = LinkedHashSet<RestrictivePeriod>()

        /** Where a break cannot begin, for what it would ask from there: as the machine reads it. */
        val unfit = ArrayList<RestrictivePeriod>()

        /**
         * Whether [ruled] says more of that. What is kept out by another break is said of the first of them alone, where they are [settled]: one that
         * comes before it moves no more.
         */
        fun moreUnfit(settled: Boolean): Boolean {
            val told = if (settled) listOfNotNull(ruled.unfit.minByOrNull { it.startMillis }) else ruled.unfit.filter { !it.beforeIt }
            return unfit.addAll(
                told.mapNotNull { u -> breakLabelOfKind(u.kind)?.let { RestrictivePeriod(u.startMillis, u.endMillis, PeriodKinds.breakNotFromKind(it), "the rules") } }.filter { it !in unfit },
            )
        }
    }

    /**
     * The holes of [rests] a 20s break makes, [pauseMillis] long at most, [eyes] being nowhere in them: the user's rules say who may be
     * where on a line that has its breaks, and nothing of the time under one. (The edge a run they keep has at its end is no rest.)
     */
    private fun underPauses(rests: List<TaskTimeRange>, eyes: List<TaskTimeRange>, pauseMillis: Long, runs: List<TaskTimeRange> = emptyList()): List<TaskTimeRange> =
        mergeOccupied(mergeOccupied(rests).filter { it.endEpochMillis - it.startEpochMillis > UserRules.EDGE_MILLIS } + runs).zipWithNext()
            .map { (a, b) -> TaskTimeRange(a.endEpochMillis, b.startEpochMillis) }
            .filter { hole -> hole.endEpochMillis - hole.startEpochMillis < pauseMillis }
            .let { holes ->
                if (holes.isEmpty()) return holes
                val taken = mergeOccupied(eyes)
                var k = 0
                holes.filter { hole ->
                    while (k < taken.size && taken[k].endEpochMillis <= hole.startEpochMillis) k++
                    k == taken.size || taken[k].startEpochMillis >= hole.endEpochMillis
                }
            }

    /**
     * What [breakEnvironment] reads of [state]: while it is the same, so is what it says at an instant, and who holds an answer keeps
     * it. A task's title is in it only where the user wrote rules, which name the tasks by theirs: typing one moves no break.
     */
    fun breaksReadOf(state: SchedulerState): List<Any?> =
        listOf(
            state.panels, state.periodCrossings, state.periodKindStyles, state.periodCombinations, state.sleep, state.screenBreaks,
            state.automaticSchedule, state.plannedIdle, state.script.leftEmpty, state.lists, state.cells,
            state.tasks.values.map { listOf(it.id, it.resilience, it.record) },
            // (a pattern whose first occurrence is covered, [TimelineLevels.isPattern])
            state.hiddenPanels.filter { !it.record && it.panel.repeat != null },
            if (state.userRules.isBlank()) null
            else listOf(state.userRules, state.modeSwitches, state.tasks, state.categories, state.periodKinds, state.hiddenPanels),
        )

    /** How far past its window [breakEnvironment] reads: what tells a rest of 15 minutes, and a break of as many in it. */
    private const val SEEN_PAST_WINDOW_MILLIS: Long = 2 * DynamicPeriods.STRETCH_LONG_MILLIS

    /**
     * **Where nothing puts "exhausting the eyes"** over `[fromMillis, untilMillis)`, the breaks and what the modes do left aside
     * (`docs/scheduler/default constraints and optimization goals.md`: *"task A >0% → "exhausting the eyes""*, and the first startup of the
     * program puts none): what the breaks are placed by ([BreakMachine.aroundOf]), as periods of [PeriodKinds.EYES_REST].
     *
     *  - Behind the chip at [nowMillis]: where no work that needs the eyes is. What is missing of it because of a break
     *    ([frozen]) is that break, which says so itself: moved, it leaves no rest there.
     *  - Ahead of it: where nobody who needs them will be. *"Minimize "inactivity" as much as possible"* comes before every other
     *    goal, so where one of them may be by [periods] and [whoMayBe] somebody is — one of them, but where the plan ([planned], else
     *    [state]'s) holds another, or holds nobody between two others who may be there (a break it paused for: *"This check ignores
     *    screen breaks"*) or for a 20s break beside one who refuses it, and where the user left the script empty. A block they
     *    placed is what is there.
     *  - Not where they took "no screen" away, nor in a "no break".
     *
     * For a plan in the making ([planned]): with it, where a task that does not need the eyes would be in a break
     * ([PeriodKinds.breakFilledKind], [InTheBreaks]) — not said of the runs of [planned] that are only that —, and nobody needs
     * them ahead in a [mode] that keeps them out of the chip.
     */
    private fun eyesRests(
        state: SchedulerState, panels: List<TaskPanel>, periods: List<RestrictivePeriod>, whoMayBe: List<RestrictivePeriod>, planned: List<TaskPanel>?,
        frozen: FrozenScreenBreaks?, fromMillis: Long, nowMillis: Long, untilMillis: Long, mode: Int = DynamicPeriods.MODE_AT_SCREEN,
    ): List<RestrictivePeriod> {
        val until = maxOf(nowMillis, untilMillis)
        if (until <= fromMillis) return emptyList()
        val eyes = ArrayList<TaskTimeRange>()
        val marks = ArrayList<RestrictivePeriod>()
        fun put(startMillis: Long, endMillis: Long) {
            if (endMillis > startMillis) eyes += TaskTimeRange(startMillis, endMillis)
        }
        val named = TreeConstraints.tasksInPeriods(state)
        fun onScreen(id: TaskId): Boolean = (named[id] ?: state.tasks[id])?.onScreen ?: true
        val blocks = panels.filter { it.taskId != null && !it.chore && !it.isRestrictivePeriod && it.endEpochMillis > fromMillis && it.startEpochMillis < until }
        // Behind the chip.
        for (task in state.tasks.values) {
            if (task.record.isEmpty() || !onScreen(task.id)) continue
            for (r in task.record) if (r.endEpochMillis > fromMillis && r.startEpochMillis < nowMillis) put(maxOf(r.startEpochMillis, fromMillis), minOf(r.endEpochMillis, nowMillis))
        }
        for (p in blocks) if (onScreen(p.taskId!!)) put(maxOf(p.startEpochMillis, fromMillis), minOf(p.endEpochMillis, nowMillis))
        val work = mergeOccupied(eyes)
        for (gap in mergeOccupied(frozen?.breaks.orEmpty().filter { it.endMillis > fromMillis && it.startMillis < nowMillis }.map { TaskTimeRange(it.startMillis, it.endMillis) })) {
            if (work.any { it.startEpochMillis <= gap.endEpochMillis + 1 && it.endEpochMillis >= gap.startEpochMillis - 1 }) put(gap.startEpochMillis, minOf(gap.endEpochMillis, nowMillis))
        }
        // Ahead of it.
        if (until > nowMillis) {
            // (a block of a task that has sub-tasks asks for one of them there, laid by the plan like any run: [TreeConstraints])
            val (placed, parents) = blocks.filter { isSchedulerFixed(it) && it.endEpochMillis > nowMillis }.partition { isLeafTask(state, it.taskId!!) }
            for (p in placed) if (onScreen(p.taskId!!)) put(maxOf(p.startEpochMillis, nowMillis), minOf(p.endEpochMillis, until))
            val leaves = if (state.automaticSchedule) leavesOnScreen(state) else emptyList()
            val restful = if (state.automaticSchedule) leavesByScreen(state).offScreen else emptyList()
            val offScreen = if (planned == null) emptyList() else restful
            if (leaves.isNotEmpty() && !(offScreen.isNotEmpty() && plannedWithoutEyes(mode))) {
                val asking =
                    (periods + whoMayBe).filter { !it.locked && it.endMillis > nowMillis && !PeriodKinds.isBreakMark(it.kind) }.let { standing ->
                        standing + companionPeriods(whoMayBe, state.periodKindConfig) + TreeConstraints.refusalsUnder(state, standing) +
                            parents.map { p ->
                                RestrictivePeriod(p.startEpochMillis, p.endEpochMillis, PeriodKinds.ONLY_TASKS, p.title, only = OnlyTasks(TreeConstraints.leavesUnder(state, p.taskId!!)))
                            }
                    }
                // (who may be where is a function of the resilience alone, but where a period names tasks)
                val asked = if (asking.any { PeriodKinds.namesTasks(it.kind) || PeriodKinds.refusedTaskOf(it.kind) != null }) leaves else leaves.distinctBy { it.resilience }
                val plan = (planned?.filterNot(::isBreakFiller) ?: panels).filter { isPlanRun(it) && it.endEpochMillis > nowMillis }
                val whereOneMayBe = HashMap<List<PlanTask>, List<TaskTimeRange>>()
                fun whereOneMayBe(may: List<PlanTask>): List<TaskTimeRange> =
                    whereOneMayBe.getOrPut(may) {
                        val without = ScheduleFill.windowsFor(asking, may, nowMillis, until).filter { w -> may.none { w.allows(it.id) } }.map { TaskTimeRange(it.startMillis, it.endMillis ?: until) }
                        subtractRegions(listOf(TaskTimeRange(nowMillis, until)), mergeOccupied(without))
                    }
                fun mark(may: List<PlanTask>, kind: String) {
                    if (may.isNotEmpty()) marks += whereOneMayBe(may).map { RestrictivePeriod(it.startEpochMillis, it.endEpochMillis, kind) }
                }
                for (label in DYNAMIC_BAR_LABELS) {
                    val brought = state.periodKindConfig.kindsOf(DynamicPeriods.breakKind(label))
                    mark(offScreen.filter { t -> brought.all { t.resilienceFor(it) > 0.0 } }, PeriodKinds.breakFilledKind(label))
                }
                val runs = plan.sortedBy { it.startEpochMillis }
                val shortest = dynamicPeriodSpecs(state.screenBreaks).firstOrNull()
                fun pausesForIt(run: TaskPanel) =
                    !onScreen(run.taskId!!) && shortest != null && periodRefuses(named[run.taskId] ?: state.tasks[run.taskId], DynamicPeriods.breakKind(shortest.label), state.periodKindConfig)
                val between = ArrayList<TaskTimeRange>()
                val breaksOfIt = (planned ?: panels).filter { it.screenBreak && it.endEpochMillis > nowMillis }
                val breaks = mergeOccupied(breaksOfIt.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) })
                val rounding = InTheBreaks.LEAST_MILLIS + if (whoMayBe.isEmpty()) 0L else 2 * UserRules.EDGE_MILLIS
                // (a break that plan has is all that is between them, and with none one of the two would be there: else somebody who needs the eyes would)
                fun wouldGoOn(a: TaskPanel, b: TaskPanel, fromMillis: Long, untilMillis: Long): Boolean {
                    if (subtractRegions(listOf(TaskTimeRange(fromMillis, untilMillis)), breaks).any { it.endEpochMillis - it.startEpochMillis > rounding }) return false
                    val may = whereOneMayBe(restful.filter { it.id == a.taskId || it.id == b.taskId })
                    val at = may.binarySearchBy(fromMillis) { it.startEpochMillis }.let { if (it < 0) -it - 2 else it }
                    return at >= 0 && may[at].endEpochMillis >= untilMillis
                }
                // What the plan leaves empty is nobody's, whoever might have been there — its breaks too, but where they are in the place of
                // work that needs the eyes: beside some, one after another.
                val leftByThePlan =
                    if (planned != null || runs.isEmpty()) emptyList()
                    else {
                        val taken = mergeOccupied((runs + placed).map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) })
                        val withEyes = mergeOccupied((runs + placed).filter { onScreen(it.taskId!!) }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) })
                        var k = 0
                        val inTheirPlace = breaks.filter { b ->
                            while (k < withEyes.size && withEyes[k].endEpochMillis < b.startEpochMillis - 1) k++
                            k < withEyes.size && withEyes[k].startEpochMillis <= b.endEpochMillis + 1
                        }
                        subtractRegions(listOf(TaskTimeRange(nowMillis, minOf(until, runs.maxOf { it.endEpochMillis }))), mergeOccupied(taken + inTheirPlace))
                            .filter { it.endEpochMillis - it.startEpochMillis > rounding }
                    }
                val nobody =
                    ScheduleFill.windowsFor(asking, asked, nowMillis, until).filter { w -> asked.none { w.allows(it.id) } }.map { TaskTimeRange(it.startMillis, it.endMillis ?: until) } +
                        (if (planned == null) state.plannedIdle + state.script.leftEmpty + leftByThePlan else emptyList())
                val ruled = state.userRules.isNotBlank()
                if (runs.any { !onScreen(it.taskId!!) } || ruled && nobody.isNotEmpty()) {
                    val taken = (runs + placed).sortedBy { it.startEpochMillis }
                    var last: TaskPanel? = null
                    for (p in taken) {
                        val left = last
                        if (left != null && p.startEpochMillis > left.endEpochMillis && isPlanRun(left) && isPlanRun(p) && !onScreen(left.taskId!!) && !onScreen(p.taskId!!) &&
                            wouldGoOn(left, p, left.endEpochMillis, p.startEpochMillis)
                        ) between += TaskTimeRange(left.endEpochMillis, p.startEpochMillis)
                        if (left == null || p.endEpochMillis >= left.endEpochMillis) last = p
                    }
                    val pausing = if (shortest == null) emptyList() else runs.filter(::pausesForIt)
                    // (up to who is there before and after it: a second beside a run that is nobody's is rounding, or what a rule of the user's keeps free)
                    if (pausing.isNotEmpty()) for ((i, r) in taken.withIndex()) {
                        if (!isPlanRun(r) || !pausesForIt(r)) continue
                        val before = taken.getOrNull(i - 1)?.endEpochMillis ?: nowMillis
                        val after = taken.getOrNull(i + 1)?.startEpochMillis ?: until
                        val from = maxOf(minOf(before, r.startEpochMillis), r.startEpochMillis - UserRules.EDGE_MILLIS, nowMillis)
                        val to = minOf(maxOf(after, r.endEpochMillis), r.endEpochMillis + UserRules.EDGE_MILLIS)
                        marks += RestrictivePeriod(from, to, PeriodKinds.breakPausedKind(shortest!!.label))
                    }
                    if (shortest != null && (pausing.isNotEmpty() || ruled)) {
                        // (with what a rule of the user's keeps free at each end of the run)
                        val pause = shortest.durationMillis + InTheBreaks.LEAST_MILLIS + if (whoMayBe.isEmpty()) 0L else 2 * UserRules.EDGE_MILLIS
                        val ends = pausing.mapTo(HashSet()) { it.endEpochMillis }
                        val starts = pausing.mapTo(HashSet()) { it.startEpochMillis }
                        val short = DynamicPeriods.breakKind(shortest.label)
                        val shortOnes = breaksOfIt.filter { it.restrictiveKind == short }.sortedBy { it.startEpochMillis }
                        fun underOne(hole: TaskTimeRange): Boolean {
                            val i = shortOnes.binarySearchBy(hole.endEpochMillis) { it.startEpochMillis }.let { if (it < 0) -it - 2 else it - 1 }
                            return i >= 0 && shortOnes[i].endEpochMillis > hole.startEpochMillis
                        }
                        val holes = ArrayList<TaskTimeRange>()
                        var from = nowMillis
                        for (r in mergeOccupied(taken.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) } + nobody)) {
                            if (r.startEpochMillis > from && r.startEpochMillis - from < pause && (from in ends || r.startEpochMillis in starts)) holes += TaskTimeRange(from, r.startEpochMillis)
                            from = maxOf(from, r.endEpochMillis)
                        }
                        if (ruled) {
                            val (eyesful, restful) = taken.partition { onScreen(it.taskId!!) }.let { (a, b) -> a.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) } to b.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) } }
                            holes += underPauses(nobody, eyesful, pause, runs = restful)
                        }
                        between += holes.filter(::underOne)
                    }
                }
                val others =
                    nobody + placed.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) } +
                        runs.filterNot { onScreen(it.taskId!!) }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) } + between
                eyes += subtractRegions(listOf(TaskTimeRange(nowMillis, until)), mergeOccupied(others))
            }
        }
        for (p in periods + whoMayBe) if (p.kind == PeriodKinds.NO_BREAK || PeriodKinds.refusedPeriodOf(p.kind) == PeriodKinds.NO_SCREEN) put(maxOf(p.startMillis, fromMillis), minOf(p.endMillis, until))
        val lessIntensive = lessIntensiveWhere(state, blocks, planned, fromMillis, nowMillis, until)
        // (and before what is read, nobody is known to have been at a screen: no break is due for it)
        return marks + lessIntensive + subtractRegions(listOf(TaskTimeRange(BEFORE_ANY_WORK_MILLIS, until)), mergeOccupied(eyes)).map { RestrictivePeriod(it.startEpochMillis, it.endEpochMillis, PeriodKinds.EYES_REST) }
    }

    /** (where the walk of the breaks starts from when none is known, [EyeBreaks]) */
    private const val BEFORE_ANY_WORK_MILLIS: Long = Long.MIN_VALUE / 4

    /** *"light eye-strain"*: the category that makes a task's screen time that, instead of the default "high eye-strain". */
    const val LESS_INTENSIVE_CATEGORY: String = "light eye-strain"

    /** What the documents called it until later on 2026-12-27: a category the user made under that name is it still. */
    private const val FORMER_LESS_INTENSIVE_CATEGORY: String = "less intensive screen tasks"

    /** Whether a category titled [title] is [LESS_INTENSIVE_CATEGORY]. */
    fun isLightEyeStrain(title: String): Boolean =
        title.trim().let { it.equals(LESS_INTENSIVE_CATEGORY, ignoreCase = true) || it.equals(FORMER_LESS_INTENSIVE_CATEGORY, ignoreCase = true) }

    /** The tasks in [LESS_INTENSIVE_CATEGORY], by the category's title: the user may make it like any other. */
    fun lessIntensiveTasks(state: SchedulerState): Set<TaskId> {
        val ids = state.categories.filter { isLightEyeStrain(it.title) }.mapTo(HashSet()) { it.id }
        return if (ids.isEmpty()) emptySet() else state.tasks.values.filter { t -> t.categoryIds.any { it in ids } }.mapTo(HashSet()) { it.id }
    }

    /**
     * The tasks one of which must be at the chip in [mode], or null for any: *"high eye-strain" → no "light
     * eye-strain"*, and a task is one or the other. Null too where the account has none it asks for: the plan ahead is then what comes when
     * the mode ends.
     */
    fun tasksOfMode(state: SchedulerState, mode: Int): Set<TaskId>? {
        if (!ChipMode.usesEyes(mode) || ChipMode.noTask(mode)) return null
        val less = lessIntensiveTasks(state).ifEmpty { return null }
        val (of, others) = schedulableLeaves(state).partition { it in less }
        if (of.isEmpty() || others.isEmpty()) return null
        return (if (ChipMode.lessIntensive(mode)) of else others).toSet()
    }

    /** Where such a task is over `[fromMillis, until)`: what was worked behind the chip, what is placed or planned ahead. */
    private fun lessIntensiveWhere(state: SchedulerState, blocks: List<TaskPanel>, planned: List<TaskPanel>?, fromMillis: Long, nowMillis: Long, until: Long): List<RestrictivePeriod> {
        val of = lessIntensiveTasks(state).ifEmpty { return emptyList() }
        val where = ArrayList<TaskTimeRange>()
        for (id in of) for (r in state.tasks[id]?.record.orEmpty()) if (r.endEpochMillis > fromMillis && r.startEpochMillis < nowMillis) where += r
        val ahead = blocks.filterNot(::isPlanRun) + (planned ?: blocks).filter(::isPlanRun)
        for (p in ahead) if (p.taskId in of) where += TaskTimeRange(maxOf(p.startEpochMillis, fromMillis), minOf(p.endEpochMillis, until))
        return mergeOccupied(where.filter { it.endEpochMillis > it.startEpochMillis }).map { RestrictivePeriod(it.startEpochMillis, it.endEpochMillis, PeriodKinds.EYES_LESS) }
    }

    /**
     * Whether a plan is made without the tasks that need the eyes: in a mode that keeps them out of the chip, as if it lasted — where
     * others may be there instead ([hasLeafOffScreen]: with none, the plan ahead is what comes at the return). It is made again when
     * the mode changes.
     */
    private fun plannedWithoutEyes(mode: Int): Boolean = ChipMode.restsEyes(mode) && !ChipMode.noTask(mode)

    private class LeavesByScreen(val tasks: Any, val lists: Any, val cells: Any, val rules: Any, val lanes: Any?, val onScreen: List<PlanTask>, val offScreen: List<PlanTask>)

    @kotlin.concurrent.Volatile
    private var leavesByScreen: LeavesByScreen? = null

    private fun leavesByScreen(state: SchedulerState): LeavesByScreen {
        val rules = UserRules.periodsOfTasks(state)
        val lanes = TaskLanes.of(state)
        leavesByScreen?.let { if (it.tasks === state.tasks && it.lists === state.lists && it.cells === state.cells && it.rules === rules && it.lanes === lanes) return it }
        val (on, off) =
            mainLeaves(state).map { withItsPeriods(PlanTask(it, 0.0, 0L, state.tasks[it]?.resilience.orEmpty()), state) }
                .partition { it.resilienceFor(PeriodKinds.NO_SCREEN) <= 0.0 }
        return LeavesByScreen(state.tasks, state.lists, state.cells, rules, lanes, on, off).also { leavesByScreen = it }
    }

    /** The tasks the plan may lay that need the eyes, each with what it is resilient to (its priority left out). */
    private fun leavesOnScreen(state: SchedulerState): List<PlanTask> = leavesByScreen(state).onScreen

    /** May the plan lay a task that does not need the eyes: one that may be where they rest? */
    fun hasLeafOffScreen(state: SchedulerState): Boolean = leavesByScreen(state).offScreen.isNotEmpty()

    /** The periods that stand on [fromMillis, untilMillis], [panels] being what does there ([RulesOnEdits]): theirs, the nights, the locks. */
    internal fun periodsStanding(
        state: SchedulerState, panels: List<TaskPanel>, fromMillis: Long, untilMillis: Long, nowMillis: Long, timeZone: TimeZone, frozen: FrozenScreenBreaks?,
    ): List<RestrictivePeriod> =
        periodsUnderTheBreaks(state, withoutLaidAgain(panels, nowMillis), fromMillis, fromMillis, untilMillis, timeZone, frozen)

    /** What the breaks from [nowMillis] on are placed by, but the user's rules: [panels], the nights from [nightsFrom] on, the locks. */
    private fun periodsUnderTheBreaks(
        state: SchedulerState, panels: List<TaskPanel>, nowMillis: Long, nightsFrom: Long, untilMillis: Long, timeZone: TimeZone, frozen: FrozenScreenBreaks?,
        mode: Int = DynamicPeriods.MODE_AT_SCREEN,
    ): List<RestrictivePeriod> =
        restrictivePeriodsOf(panels, state.periodKindConfig) +
            projectedSleepPeriods(state, nightsFrom, maxOf(nowMillis, untilMillis), timeZone, mode) +
            breakRefusals(panels, TreeConstraints.tasksInPeriods(state), state.periodKindConfig) +
            // Where the eyes rested behind the chip by the modes and the locks: for the user's rules (the break machine has its own).
            frozen?.passed.orEmpty().filter { it.endMillis > nowMillis - DYNAMIC_PLACEMENT_LOOKBACK_MILLIS && ChipMode.restsEyes(it.mode) }
                .map { RestrictivePeriod(it.startMillis, it.endMillis, PeriodKinds.NO_SCREEN, locked = true) }

    /**
     * What the breaks behind the chip, at [chipMillis], are placed by when they are walked again from [fromMillis]
     * ([replayScreenBreaks]): [breakEnvironment], but that what the user's rules put there was lived and stays, and that they
     * refuse a break there as the mode the line was in has it.
     */
    fun livedEnvironment(
        state: SchedulerState, fromMillis: Long, chipMillis: Long, timeZone: TimeZone, frozen: FrozenScreenBreaks?,
    ): List<RestrictivePeriod> {
        val panels = PanelRepeats.expand(state, fromMillis - DYNAMIC_PLACEMENT_LOOKBACK_MILLIS, chipMillis, timeZone, statedPanels(state))
        val base = periodsUnderTheBreaks(state, withoutLaidAgain(panels, chipMillis), fromMillis, fromMillis, chipMillis, timeZone, frozen)
        return base + refusedBehind(state, panels, base, frozen, fromMillis, chipMillis, mode = null) +
            eyesRests(state, panels, base, emptyList(), null, frozen, fromMillis - DYNAMIC_PLACEMENT_LOOKBACK_MILLIS, chipMillis, chipMillis)
    }

    /** Where the user's rules leave no place for each of the breaks ([UserRules.Outputs.keptOut]), as the machine reads it. */
    private fun breaksKeptOut(keptOut: Map<String, List<TaskTimeRange>>): List<RestrictivePeriod> =
        keptOut.flatMap { (kind, where) ->
            val label = breakLabelOfKind(kind) ?: return@flatMap emptyList()
            where.map { RestrictivePeriod(it.startEpochMillis, it.endEpochMillis, PeriodKinds.breakRefusedKind(label), "the rules") }
        }

    /**
     * The breaks the user's rules leave no place for between [fromMillis] and the chip at [chipMillis], read on what was lived there: in
     * [mode], or — null — in the ones the line was in ([FrozenScreenBreaks.passed], [SchedulerState.modeSwitches]).
     */
    private fun refusedBehind(
        state: SchedulerState, panels: List<TaskPanel>, periods: List<RestrictivePeriod>, frozen: FrozenScreenBreaks?,
        fromMillis: Long, chipMillis: Long, mode: Int?,
    ): List<RestrictivePeriod> {
        if (fromMillis >= chipMillis || !UserRules.canKeepOut(state, PeriodKinds.BREAK_KINDS)) return emptyList()
        val items = userRulesItems(state, panels.filterNot { it.screenBreak }, periods, fromMillis, chipMillis, frozen, livedUntilMillis = chipMillis)
        fun refusedIn(mode: Int, on: List<LineMode>) = breaksKeptOut(UserRules.outputs(state, items, fromMillis, chipMillis, mode, on = on, kinds = PeriodKinds.BREAK_KINDS).keptOut)
        if (mode != null || !UserRules.readTheMode(state)) return refusedIn(mode ?: DynamicPeriods.MODE_AT_SCREEN, LineModes.onAt(state.modeSwitches, chipMillis))
        val passed = frozen?.passed.orEmpty().filter { it.endMillis > fromMillis && it.startMillis < chipMillis }
        val edges =
            (listOf(fromMillis, chipMillis) + passed.flatMap { listOf(it.startMillis, it.endMillis) } + state.modeSwitches.map { it.atMillis })
                .filter { it in fromMillis..chipMillis }.distinct().sorted()
        return edges.zipWithNext()
            .groupBy({ (a, _) -> (passed.firstOrNull { it.startMillis <= a && a < it.endMillis }?.mode ?: DynamicPeriods.MODE_AT_SCREEN) to LineModes.onAt(state.modeSwitches, a) }) { (a, b) -> TaskTimeRange(a, b) }
            .flatMap { (asked, there) ->
                refusedIn(asked.first, asked.second).flatMap { p ->
                    intersectRegions(listOf(TaskTimeRange(p.startMillis, p.endMillis)), mergeOccupied(there)).map { p.copy(startMillis = it.startEpochMillis, endMillis = it.endEpochMillis) }
                }
            }
    }

    /**
     * What the user's rules read ahead of the line where a calendar shows further than the plan in force ([ScriptWindows]):
     * the runs and the breaks of what it shows ([shown]), and [state]'s before the first of them ([breakEnvironment]'s
     * `planned`). Null without rules.
     */
    fun plannedWith(state: SchedulerState, shown: List<TaskPanel>, nowMillis: Long): List<TaskPanel>? {
        if (state.userRules.isBlank()) return null
        fun ahead(p: TaskPanel) = (isPlanRun(p) || p.screenBreak) && p.endEpochMillis > nowMillis
        val later = shown.filter(::ahead)
        val from = later.minOfOrNull { it.startEpochMillis } ?: return null
        return state.panels.filter { ahead(it) && it.endEpochMillis <= from } + later
    }

    /** How many times at most the breaks and the user's rules that read them are read again ([breakEnvironment]). */
    private const val BREAKS_READ_AGAIN: Int = 200

    private fun sameBreaks(a: List<TaskPanel>, b: List<TaskPanel>): Boolean {
        fun said(breaks: List<TaskPanel>) = breaks.mapTo(HashSet()) { Triple(it.restrictiveKind, it.startEpochMillis, it.endEpochMillis) }
        return said(a) == said(b)
    }

    /**
     * **The plan at the line, checked against the rules there**: what the plan holds at [nowMillis] no longer
     * matches what the rules say is there — or null when it does. Two ways, and only these:
     *  - **idle**: no task at the line, no break the line is in, somebody may run here, and the plan did not DECIDE
     *    to leave this instant to nobody ([SchedulerState.plannedIdle] — `docs/scheduler/scheduler requirements.md` requires no
     *    task anywhere, so an empty stretch the score chose is the plan, not a mismatch) — so a break the plan was
     *    built around has moved on, or a period it planned around is gone;
     *  - **a task inside a break**: a break the line is in refuses the auto task the plan put here.
     *
     * The answer is a KEY describing the mismatch, so a caller re-planning on it can tell the same mismatch from a
     * new one and never re-plan twice for one (the fill is the authority; this only asks it again).
     *
     * The periods are the fill's own ([restrictivePeriodsOf], the §17 windows projected at the line, and what the [mode] says of
     * the chip: [ChipMode]); a stretch the plan does not reach yet is the extension's, not this.
     */
    fun planMismatchAtLine(state: SchedulerState, nowMillis: Long, mode: Int, env: BreakEnvironment, timeZone: TimeZone): List<Any?>? {
        if (!state.automaticSchedule || ChipMode.noTask(mode)) return null
        // (a block of a task that has sub-tasks is not one of them running: [TreeConstraints])
        val work = panelsWithABlock(state, state.panels).filter { it.taskId != null && !it.chore && !it.isRestrictivePeriod && !isLaneRun(it) }
        val nextAuto = work.filter { it.auto && it.endEpochMillis > nowMillis }.minOfOrNull { it.startEpochMillis } ?: return null
        val atLine = work.firstOrNull { it.startEpochMillis <= nowMillis && nowMillis < it.endEpochMillis }
        val breaksHere =
            breaksTheLineWillMeet(state.screenBreaks, nowMillis, nowMillis + 1, env.periods, mode, env.frozen)
                .filter { it.startEpochMillis <= nowMillis && nowMillis < it.endEpochMillis }
        val breakKey = breaksHere.map { it.title to it.startEpochMillis }
        if (atLine != null) {
            val task = atLine.taskId?.let { state.tasks[it] }
            val refused = atLine.auto && !atLine.pinned &&
                breaksHere.any { band -> breakRefusedRanges(band, task, state.periodKindConfig).any { it.startEpochMillis <= nowMillis && nowMillis < it.endEpochMillis } }
            return if (refused) listOf("task inside a break", atLine.id, breakKey) else null
        }
        if (breaksHere.isNotEmpty()) return null
        // (the last fill's, or — after a restart too — where the user left the script empty)
        if ((state.plannedIdle + state.script.leftEmpty).any { it.startEpochMillis <= nowMillis && nowMillis < it.endEpochMillis }) return null
        // (what the rules put there for a run that is not there keeps nobody out)
        val standingPanels =
            statedPanels(state).filterNot {
                it.screenBreak || isDerivedNight(it) || isBroughtByRules(it)
            }
        val standing =
            restrictivePeriodsOf(standingPanels, state.periodKindConfig) +
                projectedSleepPeriods(state, nowMillis, nowMillis + 1, timeZone) +
                (if (ChipMode.restsEyes(mode)) listOf(RestrictivePeriod(nowMillis, nowMillis + 1, PeriodKinds.NO_SCREEN)) else emptyList())
        val periods = standing
        val blocks = env.blocks.filter { b -> b.taskId == null || isLeafTask(state, b.taskId) }
        if (env.tasks.isEmpty() || !DynamicPeriods.Base(periods, blocks, env.tasks).anybodyAt(nowMillis)) return null
        // Nobody may be here by the user's own rules: the plan left it to nobody because of them.
        val here = env.whoMayBe.filter { it.startMillis <= nowMillis && nowMillis < it.endMillis }
        if (here.isNotEmpty()) {
            val windows = ScheduleFill.windowsFor(standing + here + TreeConstraints.refusalsUnder(state, here), env.tasks, nowMillis, nowMillis + 1)
            if (env.tasks.none { t -> windows.any { it.allows(t.id) } }) return null
        }
        return listOf("idle", nextAuto)
    }

    /**
     * **Where a screen break cannot be chosen** (`docs/scheduler/scheduler requirements.md` R42: *"first x … for R"* takes
     * only an R that *"can be chosen"*, *"without removing what a generated script must not remove"*; R78: what the user
     * added): over each block the user placed ([isUserPlaced]) of a task a break turns away ([periodRefuses]), a marker period of
     * [PeriodKinds.breakRefusedKind] for that break's label. The break machine reads them as [DynamicPeriods.Spec.refused]
     * ([dynamicPeriodSpecs]): a break due inside such a block starts at its end.
     */
    fun breakRefusals(panels: List<TaskPanel>, tasks: Map<TaskId, Task>, config: PeriodKindConfig): List<RestrictivePeriod> =
        panels.flatMap { p ->
            // `docs/scheduler/calendar requirements.md`: a period B removed leaves "x -> no B". Where B is a break's own
            // kind, that break is not chosen in x; where B is "looking 20 feet away" or "no screen" (no "exhausting the eyes"),
            // none of the three is, each being both.
            // `calendar requirements.md`: a period of a break's kind the user placed (added, or a break dragged) is that
            // break on the line — the machine enters it there ([DynamicPeriods.Spec.placed]). So is one a rule of theirs placed.
            if (p.isRestrictivePeriod && p.restrictiveKind in PeriodKinds.BREAK_KINDS && !p.screenBreak && p.endEpochMillis > p.startEpochMillis &&
                (isUsersEdit(p) || isRuleLaid(p))
            ) {
                return@flatMap listOfNotNull(
                    breakLabelOfKind(p.restrictiveKind)?.let { RestrictivePeriod(p.startEpochMillis, p.endEpochMillis, PeriodKinds.breakPlacedKind(it), p.title) },
                )
            }
            PeriodKinds.refusedPeriodOf(p.restrictiveKind)?.let { refused ->
                if (!p.isRestrictivePeriod || p.endEpochMillis <= p.startEpochMillis || !isUsersEdit(p)) return@flatMap emptyList()
                return@flatMap breaksRefusing(refused, p.startEpochMillis, p.endEpochMillis, p.title, config) +
                    // ("no B" of the break's own kind: a break banked there is no more — [DynamicPeriods.Spec.removed])
                    BREAK_LABELS.filter { refused == DynamicPeriods.breakKind(it) }
                        .map { RestrictivePeriod(p.startEpochMillis, p.endEpochMillis, PeriodKinds.breakRemovedKind(it), p.title) }
            }
            val task = p.taskId?.let { tasks[it] }
            if (task == null || p.chore || p.isRestrictivePeriod || p.endEpochMillis <= p.startEpochMillis || !isUsersEdit(p)) return@flatMap emptyList()
            BREAK_LABELS
                .filter { periodRefuses(task, DynamicPeriods.breakKind(it), config) }
                .map { RestrictivePeriod(p.startEpochMillis, p.endEpochMillis, PeriodKinds.breakRefusedKind(it), p.title) }
        }

    private val BREAK_LABELS = listOf(DynamicPeriods.LABEL_20S, DynamicPeriods.LABEL_5MIN, DynamicPeriods.LABEL_15MIN)

    /** The breaks "no [kind]" keeps out of a stretch — a removal's, or a rule's of the user's: those that are of [kind], or bring it. */
    private fun breaksRefusing(kind: String, startMillis: Long, endMillis: Long, label: String, config: PeriodKindConfig): List<RestrictivePeriod> =
        BREAK_LABELS.filter { kind in config.kindsOf(DynamicPeriods.breakKind(it)) }
            .map { RestrictivePeriod(startMillis, endMillis, PeriodKinds.breakRefusedKind(it), label) }

    /** The pre-placed tasks as the recurrence bars read them: every fixed task block ([isSchedulerFixed]). */
    fun preplacedBlocks(panels: List<TaskPanel>): List<PlanBlock> =
        panels.asSequence()
            .filter { it.taskId != null && !it.chore && !it.isRestrictivePeriod && isSchedulerFixed(it) }
            .map { PlanBlock(it.taskId, it.startEpochMillis, it.endEpochMillis) }
            .filter { it.endMillis > it.startMillis }
            .sortedBy { it.startMillis }
            .toList()

    /**
     * **What is asked of the chip at [nowMillis]** ([ChipMode]), and the one place it is decided: by the user's modes on there
     * ([SchedulerState.modeSwitches]) and whether a device of the account is unlocked ([LineModes.atChip]). It is not the
     * Sleep/Work toggle, which says something about the night and not about a screen.
     */
    fun tpMode(state: SchedulerState, anyDeviceUnlocked: Boolean, nowMillis: Long): Int =
        LineModes.atChip(LineModes.onAt(state.modeSwitches, nowMillis), anyDeviceUnlocked)

    /**
     * `side-dev/README.md` § *$now line$*: **the coarsest step the line may take without skipping a slot** —
     * the smallest minimum execution time the rules hold at the line, or `null` when no task has one.
     *
     * The line "moves continuously forward in time", so a caller that asks for a distant position is asking
     * for a JOURNEY, not a landing: it is walked there a step at a time
     * ([org.example.project.scheduler.engine.SchedulerEngine] sweeps it, `ProgressiveSchedule.advanceTo`
     * commits it). This is the granularity of that walk, and it is the reference's own
     * (`side-dev/scheduler.py`'s `Walk._sweep_step`): the finest thing the walk can place is one task's
     * minimum, so a line that never skips a whole minimum never skips a placement it should have entered.
     * Stepping on the placement edges instead is the tempting alternative and it is wrong — it never freezes a
     * partial slot, and it is ENTERING a placement, not landing on its edge, that settles the picks after it.
     *
     * An ordinary tick — a frame, a second — is far inside the first step and so costs exactly one commit:
     * nothing is spent except where a caller really does ask the line to cover ground (a wake from device
     * sleep, a debug time leap).
     */
    fun sweepStepMillis(state: SchedulerState, nowMillis: Long): Long? =
        planTasksOf(state, nowMillis).asSequence().map { it.minimumMillis }.filter { it > 0L }.minOrNull()

    /**
     * How long the DISPLAY may wait before it is re-derived — **the next instant the set of rules says the
     * picture changes SHAPE.**
     *
     * `docs/scheduler/scheduler requirements.md` says the scheduler returns *a set of rules*, and everything the
     * calendar draws is read out of that set. So the display is a **piecewise affine** function of the
     * now-line, and nothing about it is a reason to recompute on a timer:
     *
     *  • **Nothing in the past is a function of the line.** The past is frozen; a break the app conducted,
     *    a period the user drew and a banked record are facts, and only an EVENT (a "look away now", an edit)
     *    changes one.
     *  • **Nothing in the future is either, between two boundaries.** A panel says what happens from t1 to
     *    t2; the line crossing t1 is what changes the picture, and t1 is a number the rules already gave us.
     *  • **What does follow the line follows it AFFINELY** — a break the mode keeps out of the chip sits at
     *    `(t_p, t_p + d]`, the panel behind it grows at the line, a live band ends at it — so its motion is
     *    known from one reading, and the calendar draws it continuously without asking again (ADR 0009).
     *
     * Hence the terms. [bounds] is every FIXED instant the derived model is built out of, and the smallest one
     * still ahead of the line is a boundary: the model cannot change shape before it (plus the next local
     * midnight, which is the one boundary no panel carries — the day rollover). [lineOffsets] is every bound
     * that FOLLOWS the line, as its offset from it: such a bound changes the model's shape where it MEETS a
     * fixed one (`bound − offset`, e.g. a dragged pose reaching the next period) and where it crosses a
     * midnight into another day's column — both instants known now, so both are boundaries too.
     *
     * [millisPerPixel] survives for one case only: a FIXED bound sitting on the line (within
     * [NOW_LINE_ANCHOR_SLACK]). That is a pin whose motion was not read — the two readings of the derivation
     * straddled a boundary — so it is re-derived at the display's own resolution until the next reading
     * recovers its motion, exactly as every pin was before the motion was read at all.
     *
     * The answer is in the caller's own time base (sim millis under acceleration) and is at least 1; the
     * caller clamps it to a real-time floor and to a ceiling that bounds any mistake this makes.
     */
    fun displayResampleDelayMillis(
        bounds: List<Long>,
        nowMillis: Long,
        tz: TimeZone,
        millisPerPixel: Long,
        lineOffsets: List<Long> = emptyList(),
    ): Long {
        val nextMidnight = nextLocalMidnightAfter(nowMillis, tz)
        var next = nextMidnight
        var pinned = false
        for (bound in bounds) {
            // A bound sitting ON the line is a PIN, never a boundary ahead of it — and the distinction is
            // load-bearing, not bookkeeping: a dragged pose's own start is `t_p + 1`, so counting it as a
            // boundary would answer "one millisecond" and turn the sleep into a busy loop measuring a band
            // that has not moved.
            if (bound >= nowMillis - NOW_LINE_ANCHOR_SLACK && bound <= nowMillis + NOW_LINE_ANCHOR_SLACK) {
                pinned = true
            } else if (bound > nowMillis && bound < next) {
                next = bound
            }
        }
        for (offset in lineOffsets.distinct()) {
            // Where this moving bound meets each fixed one. Two moving bounds never meet: they share a slope.
            for (bound in bounds) {
                val meet = bound - offset
                if (meet > nowMillis && meet < next) next = meet
            }
            // ...and where it crosses into the next day's column, which draws it on another row.
            val position = nowMillis + offset
            val crossing = nowMillis + (nextLocalMidnightAfter(position, tz) - position)
            if (crossing > nowMillis && crossing < next) next = crossing
        }
        val toBoundary = next - nowMillis
        val delay = if (pinned) minOf(toBoundary, millisPerPixel) else toBoundary
        return maxOf(1L, delay)
    }

    private fun nextLocalMidnightAfter(millis: Long, tz: TimeZone): Long =
        Instant.fromEpochMilliseconds(millis)
            .toLocalDateTime(tz)
            .date
            .plus(DatePeriod(days = 1))
            .atStartOfDayIn(tz)
            .toEpochMilliseconds()

    /**
     * How far either side of the now-line a derived bound still counts as sitting ON it — see
     * [displayResampleDelayMillis].
     *
     * It is not slop: a period the line drags is the half-open `(t_p, t_p + d]`, so its start is literally
     * `t_p + 1` ([DynamicPeriods.Instance.coveredFromMillis]), and a "taken" break is drawn to `t_p - 1`. Two
     * milliseconds is those two cases and nothing else — a bound a whole frame away from the line is a
     * boundary ahead of it, not a pin on it.
     */
    const val NOW_LINE_ANCHOR_SLACK: Long = 2

    /**
     * Is any device of the account unlocked at [nowMillis]? — the input [tpMode] is a function of.
     *
     * It is read off the account-wide pause the calendar already draws ([displayInactivityGaps]): the derived
     * gaps, which are the complement of every device's active intervals (this device's own rows plus the
     * peers' the last reconcile pulled), plus the live tail of the pause this device is observing right now.
     * The now-line being inside one of those IS "no device is unlocked" — so the mode and the Inactivity band
     * can never say two different things, which is the property worth having: what the user sees is the mode.
     *
     * A pause ends where a device was unlocked again: that instant is out of it. The one this device is in goes on past the
     * line.
     *
     * The peers reach this with reconcile-bounded staleness, and the live tail is a local presumption that a
     * derive later shrinks over any peer activity — the same bound [displayInactivityGaps] documents for the
     * band itself. A host that cannot report a lock at all (a non-Windows JVM, iOS, a web page) simply never opens a tail,
     * so it stays "at a screen".
     */
    fun anyDeviceUnlockedAt(
        inactivityGaps: List<TaskTimeRange>,
        inactiveSinceMillis: Long?,
        activeSinceMillis: Long?,
        nowMillis: Long,
    ): Boolean {
        if (inactiveSinceMillis != null && inactiveSinceMillis <= nowMillis && nowMillis < (activeSinceMillis ?: Long.MAX_VALUE)) return false
        return inactivityGaps.none { it.startEpochMillis <= nowMillis && nowMillis < it.endEpochMillis }
    }

    /**
     * PRD §15 server-derived pauses: the account-wide pauses implied by every device's **active** intervals.
     * A pause is a window when NO device was active (app running + signed in + screen unlocked), so it is the
     * complement of the *union* of all devices' active intervals — computed here over `[sinceMillis, untilMillis]`.
     *
     * Each interval in [active] is clipped to the window and the overlapping/adjacent ones are merged into
     * maximal active spans; the pauses are **every** gap NOT covered by any span — leading (window start →
     * first activity: a freshly emptied account shows the whole window as a pause, a short-running device the
     * long stretch before it started), interior, AND trailing (last activity → `untilMillis` = now):
     * "inactivity unless a device reported activity". The caller keeps the trailing gap honest by freshening
     * the open session to `now` right before deriving (the engine's `freshenOpenSession` runs at every
     * refresh), so an active device's trailing gap is empty rather than a phantom sliver at the now-line; a
     * *finalized* last session leaves a genuine trailing pause, exactly as it should. (The server-side
     * `derive_pauses` gets the same property from the `closed` flag: only a fresh open session is presumed
     * active through `p_until`.)
     *
     * This is the reference the server SQL `derive_pauses` mirrors (the server is authoritative at runtime; this
     * exists so the algorithm is unit-tested and used as the offline/signed-out and RPC-unavailable fallback).
     * Pure and deterministic.
     *
     * A **zero-length** active interval is kept as a boundary *point* (the filter is `end >= start`, not `>`):
     * a session that has only just opened — e.g. the one this device opens right after waking from a sleep, or
     * right after the debug "simulate pause" carves a hole — reads as an active point that correctly bounds the
     * *preceding* pause so the band shows immediately instead of waiting for the session to grow.
     */
    fun derivePauses(active: List<TaskTimeRange>, sinceMillis: Long, untilMillis: Long): List<TaskTimeRange> {
        if (untilMillis <= sinceMillis) return emptyList()
        val clipped = active.asSequence()
            .map { TaskTimeRange(maxOf(it.startEpochMillis, sinceMillis), minOf(it.endEpochMillis, untilMillis)) }
            .filter { it.endEpochMillis >= it.startEpochMillis }
            .sortedBy { it.startEpochMillis }
            .toList()
        // No activity at all in the window: the whole window is one pause (a freshly emptied account where no
        // app was ever active).
        if (clipped.isEmpty()) return listOf(TaskTimeRange(sinceMillis, untilMillis))
        val pauses = mutableListOf<TaskTimeRange>()
        var cursor = sinceMillis
        for (span in clipped) {
            if (span.startEpochMillis > cursor) pauses += TaskTimeRange(cursor, span.startEpochMillis)
            cursor = maxOf(cursor, span.endEpochMillis)
        }
        // Trailing gap: time after the last recorded activity is a pause too (see docstring).
        if (untilMillis > cursor) pauses += TaskTimeRange(cursor, untilMillis)
        return pauses
    }

    /**
     * PRD §8 calendar layers: the two decorative layers the calendar draws over the timeline — the oblique-line
     * pattern for "no computer was unlocked" and the opposite-slope one for "no phone was unlocked". A stretch
     * carrying BOTH is exactly a **no-screen period** (the user's rule: no computer and no phone unlocked at the
     * same time), which is what §9 places the off-screen tasks in and what §15 counts as a pause.
     *
     * Each layer is read from the DEVICE's own history — its OS lock/unlock record, or its sleep/awake record
     * where the platform exposes no other (see `deviceLockedIntervals`) — never from the app's own activity
     * heartbeats, which only say when the app happened to be running. See [layerRegions].
     */
    enum class ActivityLayer(
        /** What the layer says, shown on hover / in the phone's contextual menu. */
        val calendarLabel: String,
    ) {
        NoComputerUnlocked("No computer unlocked"),
        NoPhoneUnlocked("No phone unlocked"),
    }

    /** PRD §8: which layer a device of [kind] speaks for — everything that is not a phone is a computer. */
    fun layerForDeviceKind(kind: DeviceKind): ActivityLayer =
        if (kind == DeviceKind.Phone) ActivityLayer.NoPhoneUnlocked else ActivityLayer.NoComputerUnlocked

    /**
     * PRD §8: the regions the calendar hatches for one [ActivityLayer].
     *
     * [lockedIntervals] is the OS lock/standby history of that layer's device kind over
     * `[sinceMillis, untilMillis]` (see `deviceLockedIntervals`), or **null when no device of that kind could
     * tell** — and null is the load-bearing case: a device whose history is unavailable is assumed to have
     * been LOCKED throughout, so running on a computer with no phone on the account hatches the whole asked
     * past with the phone layer (the user's own example: "if I run the app on a computer and the data of the
     * phone is not available because it is the first time I run the app, then it is considered that the phone
     * was always locked in the past"). This is the SAME default as the account-wide pause derivation
     * ([derivePauses], "no screen unless a device reported activity"): a device nobody can vouch for was not
     * being used.
     *
     * Null and an EMPTY list stay different answers, which is why the seam is nullable: an empty list is the
     * OS answering "this device was never locked over that window" and draws nothing at all. The window is
     * `[sinceMillis, untilMillis]` — never beyond the now-line the caller passes as [untilMillis], because
     * nothing ahead of it has been observed and only [assertedRegions] speak for the future.
     *
     * [assertedRegions] are the stretches the RULES promise nobody is unlocked in — the §17 sleep windows
     * ahead of the now-line, the §15 screen breaks, and the user's own no-screen periods. They hold whether
     * or not any history is available, so a device that cannot tell still shows those.
     *
     * Sub-minute slivers are dropped from the EVIDENCE (the seam rule, [MIN_INACTIVITY_BAND_MILLIS]): a
     * machine that dips in and out of standby for seconds would otherwise draw hairlines of hatch all day.
     * They are never dropped from [assertedRegions] — a 20-second look-away is a real claim and keeps its
     * hatch however short it is.
     */
    fun layerRegions(
        lockedIntervals: List<TaskTimeRange>?,
        assertedRegions: List<TaskTimeRange>,
        sinceMillis: Long,
        untilMillis: Long,
    ): List<TaskTimeRange> {
        // "Cannot be asked" ⇒ locked for the whole asked window. Not seam-filtered and not clipped further:
        // it is one span by construction. A degenerate window (nothing elapsed yet) asserts nothing.
        if (lockedIntervals == null) {
            val unaskable =
                if (untilMillis > sinceMillis) listOf(TaskTimeRange(sinceMillis, untilMillis)) else emptyList()
            return mergeOccupied(unaskable + assertedRegions)
        }
        return mergeOccupied(layerEvidence(lockedIntervals, sinceMillis, untilMillis) + assertedRegions)
    }

    /**
     * The past stretches the OS log KNOWS a device of one layer's kind was unlocked for: the asked window
     * `[sinceMillis, untilMillis]` minus what [layerRegions] reads as locked (the same seam rule). **Empty when the
     * history cannot be asked** ([lockedIntervals] null): a device nobody can vouch for is assumed locked, which is not
     * knowing it was unlocked. Fed to [PeriodKindConfig.closeRegions] as where the real layer kind is known absent, so a
     * derived "no computer unlocked or not on a computer" picks the fake side there (user rule, 2026-10-01).
     */
    fun knownUnlockedRegions(
        lockedIntervals: List<TaskTimeRange>?,
        sinceMillis: Long,
        untilMillis: Long,
    ): List<TaskTimeRange> {
        if (lockedIntervals == null || untilMillis <= sinceMillis) return emptyList()
        return subtractRegions(
            listOf(TaskTimeRange(sinceMillis, untilMillis)),
            layerRegions(lockedIntervals, emptyList(), sinceMillis, untilMillis),
        )
    }

    /**
     * The EVIDENCE half of one layer: that device kind'''s lock history clipped to the asked window, with the
     * sub-minute slivers dropped (the seam rule, [MIN_INACTIVITY_BAND_MILLIS]). Its own function because two
     * readings must agree on it — the hatch [layerRegions] draws, the seam rule the bank applies, and which
     * part of that hatch [declaredLayerRegions] dots.
     */
    private fun layerEvidence(
        lockedIntervals: List<TaskTimeRange>,
        sinceMillis: Long,
        untilMillis: Long,
    ): List<TaskTimeRange> =
        lockedIntervals
            .map {
                TaskTimeRange(
                    maxOf(it.startEpochMillis, sinceMillis),
                    minOf(it.endEpochMillis, untilMillis),
                )
            }
            .filter { it.endEpochMillis - it.startEpochMillis >= MIN_INACTIVITY_BAND_MILLIS }

    /**
     * PRD §8 + which sub-stretches of one layer's
     * [regions] are the user's word against the machine's — and so are **"not on a computer" / "not on a phone"**,
     * which IS the dotted oblique lines (user, 2026-10-01): `App.kt` draws them as the fake band, under the fake kind's
     * name and drawing, never as a dotted copy of the real layer. The rules that made them dotted: *"the oblique lines must be dotted if at
     * least one of the corresponding devices was unlocked but the I'm away button was clicked"*, and
     * *"when the user adds a no-screen period on a past time period where some computers were unlocked, the
     * oblique lines for the no computer unlocked restrictive period must be dotted there"* — for the
     * computer's slope and the phone's alike.
     *
     * **A hatch says *no device of this kind was unlocked*, and the dots say that sentence is the USER'S
     * WORD against the machine's.** Two things put a hatch somewhere the OS log contradicts, and they are
     * one rule and not two:
     *
     * - the **"I'm away" button** ([declaredAwayRegions]): the machine **stays unlocked** while it is on —
     *   that is the whole reason the button exists — so a device of this layer's kind really was sitting
     *   there unlocked;
     * - a **period the user DREW** asserting this layer ([assertedLayerRanges]) over a stretch already
     *   elapsed: the user is stating what the past was, and where the lock history disagrees, the hatch over
     *   it is that statement rather than a reading.
     *
     * Solid = nothing of the kind was unlocked. Dotted = one was, and the user said otherwise. The dots
     * change nothing else: same slope, same span, same bubble section.
     *
     * **The blue outline is not this answer in another guise**, which is why both exist. An outline says WHO
     * PUT THIS HERE and belongs to a PERIOD — the away button lays none at all, and a drawn no-screen period
     * wears one whether or not a device was unlocked inside it. The dots say the statement is CONTRADICTED.
     * So a declared-away stretch has dots and no outline; a no-screen period over a locked night has an
     * outline and no dots; one over an evening at the keyboard has both, and each mark answers its own
     * question. (The dots were deleted on 2026-09-12 for being the outline twice and restored the same day.)
     *
     * So the answer is [declaredRegions] MINUS this kind's lock evidence, intersected with the band actually
     * drawn:
     *
     * - the lock evidence wins wherever it overlaps — the button was pressed and the machine then locked or
     *   went to standby, or the drawn period covers hours the machine really was asleep for, and over that
     *   slice nothing of the kind was unlocked, so the hatch is a reading again. It is the SAME evidence
     *   [layerRegions] draws (same clipping, same sub-minute seam filter), or a standby flicker too short to
     *   hatch would still break a dotted band into pieces;
     * - **only the OBSERVED window can contradict anything**, so a declaration is clipped to
     *   `[sinceMillis, untilMillis]` (the caller's now-line) before the evidence is taken out of it. Nothing
     *   ahead of that line has been watched, so a period drawn over the future is not yet a claim about
     *   anything and draws solid — one straddling the line dots only its elapsed half;
     * - an ASSERTED region does NOT win. A sleep window or a screen break is a promise about every screen,
     *   and a promise cannot un-unlock the machine. Only lock EVIDENCE takes a slice back;
     * - and the app's own promises are not in [declaredRegions] either: a projected sleep window or a screen
     *   break is nobody's statement about what happened, and it wears the orange or grey outline that says
     *   so. The hand's statements are the away spells and the drawn periods;
     * - [lockedIntervals] `null` — "no device of this kind could be asked", hence assumed locked throughout
     *   ([layerRegions]) — dots nothing, for the same reason: nothing was read, so nothing is contradicted.
     *   That is every PEER layer's case.
     */
    fun declaredLayerRegions(
        regions: List<TaskTimeRange>,
        declaredRegions: List<TaskTimeRange>,
        lockedIntervals: List<TaskTimeRange>?,
        sinceMillis: Long,
        untilMillis: Long,
    ): List<TaskTimeRange> {
        if (regions.isEmpty() || declaredRegions.isEmpty() || untilMillis <= sinceMillis) return emptyList()
        // Assumed-locked leaves nothing unlocked to dot (see the docstring's last bullet).
        val locked = lockedIntervals ?: return emptyList()
        // Only what has been WATCHED can be contradicted: a period drawn ahead of the now-line makes no
        // claim about an observation yet, so it is no more dotted than an ordinary locked stretch is.
        val declaredAndObserved =
            intersectRegions(
                mergeOccupied(declaredRegions),
                listOf(TaskTimeRange(sinceMillis, untilMillis)),
            )
        if (declaredAndObserved.isEmpty()) return emptyList()
        val unlockedAndDeclared =
            subtractRegions(declaredAndObserved, layerEvidence(locked, sinceMillis, untilMillis))
        return intersectRegions(regions, unlockedAndDeclared)
    }

    /**
     * PRD §8: **the stretches a PERIOD asserts [layer] over** — the hand-drawn half of a layer, as opposed to
     * the OS lock history [layerEvidence] reads.
     *
     * One reading, the account's rules over the panels ([statedKindRegions]), so the places that care cannot
     * disagree: the hatch the calendar paints, the no-screen stretch [assertedNoScreenRanges] takes out of two of
     * these, and the record bank. Each one-sided kind appears in its own answer; a "No screen" period the user drew
     * brings both by default (`when no screen then (no computer unlocked or not on a computer) and (…)`), except where
     * the "or" already holds.
     */
    fun assertedLayerRanges(
        panels: List<TaskPanel>,
        layer: ActivityLayer,
        config: PeriodKindConfig,
        away: Map<String, List<TaskTimeRange>> = emptyMap(),
    ): List<TaskTimeRange> = statedKindRegions(panels, config, away)[PeriodKinds.layerKind(layer)].orEmpty()

    /**
     * PRD §8: **the stretches a PERIOD asserts [layer] was FAKED over** — a period of "not on a computer" (or
     * phone), or one carrying it. The hand-drawn half of the fake layer; the other half is the "I'm away" button
     * ([fakeLayerRegions]).
     */
    fun assertedFakeLayerRanges(
        panels: List<TaskPanel>,
        layer: ActivityLayer,
        config: PeriodKindConfig,
        away: Map<String, List<TaskTimeRange>> = emptyMap(),
    ): List<TaskTimeRange> = statedKindRegions(panels, config, away)[PeriodKinds.fakeLayerKind(layer)].orEmpty()

    /**
     * **Every kind in force over the periods [panels] hold**, through the account's rules ([PeriodKindConfig.closeRegions]),
     * the periods the user stated ([isUserStated]: drawn, or their Sleep schedule) being the ones a "then … or …" fires from. [away] adds stretches the
     * user stated outside the panels (the "I'm away" spells, as their fake layer kind), so a rule's "or" sees them as
     * already verified, and [knownAbsent] the kinds the OS log knows are NOT there ([knownUnlockedRegions], under the
     * real layer kind), so an "or" picks its other side there ([PeriodKindConfig.closeRegions]). The one reading
     * [assertedLayerRanges] and [assertedFakeLayerRanges] share.
     */
    fun statedKindRegions(
        panels: List<TaskPanel>,
        config: PeriodKindConfig,
        away: Map<String, List<TaskTimeRange>> = emptyMap(),
        knownAbsent: Map<String, List<TaskTimeRange>> = emptyMap(),
        /**
         * The screen breaks drawn on the calendar (user rule 2026-10-02): each is *"always accompanied by the 'no
         * screen' period"*, and that period counts as STATED — so the account's "when no screen then …" rule lays the
         * layers over it like over a period the user drew, "not on a …" where the OS saw the device unlocked (a
         * 20 s break worked at a screen). Display only: the scheduler never reads a materialized break.
         */
        breaks: List<TaskTimeRange> = emptyList(),
        /**
         * The task panels the user placed WHERE THEY STAND ([placedTasksOutsideBreaks]) — what a rule-laid period gives
         * way to ([giveWayToPlacedTasks]). Null: the placed panels among [panels], less the [breaks] (every one
         * taken as refusing them). Anomaly 2026-10-08: read over the panels' stored spans, the Sleep window's layers
         * were cut under the break a held panel had been retracted from, while the Sleep band itself still stood there.
         */
        placedTasks: List<TaskPanel>? = null,
    ): Map<String, List<TaskTimeRange>> {
        val own = LinkedHashMap<String, MutableList<TaskTimeRange>>()
        val manual = LinkedHashMap<String, MutableList<TaskTimeRange>>()
        for (span in breaks) {
            if (span.endEpochMillis <= span.startEpochMillis) continue
            own.getOrPut(PeriodKinds.NO_SCREEN) { ArrayList() } += span
            manual.getOrPut(PeriodKinds.NO_SCREEN) { ArrayList() } += span
        }
        val standing =
            placedTasks ?: panels.filter(::isPlacedTask).flatMap { panel ->
                if (breaks.isEmpty()) listOf(panel)
                else subtractRegions(listOf(TaskTimeRange(panel.startEpochMillis, panel.endEpochMillis)), mergeOccupied(breaks))
                    .map { panel.copy(startEpochMillis = it.startEpochMillis, endEpochMillis = it.endEpochMillis) }
            }
        for (panel in giveWayToPlacedTasks(panels, config, placedTasks = standing)) {
            val kind = panel.restrictiveKind
            if (kind.isEmpty() || panel.endEpochMillis <= panel.startEpochMillis) continue
            val span = TaskTimeRange(panel.startEpochMillis, panel.endEpochMillis)
            own.getOrPut(kind) { ArrayList() } += span
            if (isUserStated(panel) || isRuleLaid(panel)) manual.getOrPut(kind) { ArrayList() } += span
            // A look-away the app CONDUCTED is a screen break that happened, drawn as one: it is accompanied by its
            // "no screen" exactly as the [breaks] are (2026-10-03 — it laid no layer at all, being read as a period
            // of its kind alone, which carries nothing).
            if (panel.conductedBreak) {
                own.getOrPut(PeriodKinds.NO_SCREEN) { ArrayList() } += span
                manual.getOrPut(PeriodKinds.NO_SCREEN) { ArrayList() } += span
            }
        }
        for ((kind, spans) in away) own.getOrPut(kind) { ArrayList() } += spans
        if (own.isEmpty()) return emptyMap()
        return config.closeRegions(own, manual, knownAbsent)
    }

    /**
     * **The task panels the user placed, where they actually STAND** — each less the screen breaks that refuse its
     * task ([periodRefuses] of the break's own kind): a task that needs the eyes is in none, so a
     * panel put across one is retracted there (the calendar draws the hole, `layoutWithBreakHoles`). What a
     * rule-laid period gives way to ([giveWayToPlacedTasks]) is this, not the panel's stored span — or the Sleep
     * band drew back from a stretch where the panel is not (user, 2026-10-08: *"strangely the sleep block retracts
     * even though it is not replaced by the task panel"*).
     */
    fun placedTasksOutsideBreaks(
        panels: List<TaskPanel>, breaks: List<TaskPanel>, tasks: Map<TaskId, Task>, config: PeriodKindConfig = PeriodKindConfig.DEFAULT,
    ): List<TaskPanel> {
        val placed = panels.filter(::isPlacedTask)
        if (placed.isEmpty() || breaks.isEmpty()) return placed
        return placed.flatMap { panel ->
            val refusing =
                breaks.filter {
                    it.endEpochMillis > panel.startEpochMillis && it.startEpochMillis < panel.endEpochMillis &&
                        periodRefuses(tasks, panel.taskId, it.restrictiveKind.ifEmpty { PeriodKinds.INACTIVITY }, config)
                }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
            if (refusing.isEmpty()) listOf(panel)
            else subtractRegions(listOf(TaskTimeRange(panel.startEpochMillis, panel.endEpochMillis)), refusing)
                .map { panel.copy(startEpochMillis = it.startEpochMillis, endEpochMillis = it.endEpochMillis) }
        }
    }

    /**
     * **The periods a rule laid ([PanelOutline.Pattern]) — the nights, the hour before each, what is or carries "no screen" — less the task panels the user
     * placed that they refuse** — in as many pieces as are left; every other panel untouched. The one reading the Sleep
     * band, the hour before it and the layers they lay ([statedKindRegions]) share, so band and hatch cannot disagree.
     * What the user's own rules put on the line ([isRuleLaid]) is where they leave it, the user's blocks read. Any period a
     * rule laid is gone too where the user removed a period of what it is or carries ([removalRefusesKind]).
     */
    fun giveWayToPlacedTasks(
        panels: List<TaskPanel>,
        config: PeriodKindConfig,
        /**
         * Anomaly 2026-10-08 (*"the sleep block right after the $now line$ must retract to the task panel"*): **the
         * task panels the USER placed** ([isPlacedTask]) — a period a rule laid gives way to one it refuses: the panel is the user's word, the window is a rule's. So the
         * Sleep band starts where a task panel dragged onto the line ends. By default the ones among [panels];
         * a caller that hands in the rule's periods alone names them.
         */
        placedTasks: List<TaskPanel> = panels,
        /** The tasks, for what a period refuses ([periodRefuses]); with none, every task is refused — the default. */
        tasks: Map<TaskId, Task> = emptyMap(),
        /** Where the "no B" of the periods the user removed are looked for. */
        removals: List<TaskPanel> = panels,
    ): List<TaskPanel> {
        val placed = placedTasks.filter(::isPlacedTask)
        val removed = removals.filter { it.isRestrictivePeriod && PeriodKinds.periodsKeptOutBy(it.restrictiveKind).isNotEmpty() && isUsersEdit(it) }
        if (placed.isEmpty() && removed.isEmpty()) return panels
        return panels.flatMap { panel ->
            // (an occurrence of what the user set repeating is their block, cut where newer ones are already: [PanelRepeats])
            if (!panel.isRestrictivePeriod || panelOutline(panel) != PanelOutline.Pattern || isRuleLaid(panel) || PanelRepeats.isOccurrence(panel)) {
                listOf(panel)
            } else {
                val given =
                    (
                        (if (panel.restrictiveKind == PeriodKinds.SLEEP || panel.restrictiveKind == PeriodKinds.BEFORE_BED || config.isOrImpliesNoScreen(panel.restrictiveKind)) placed.filter { periodRefuses(tasks, it.taskId, panel.restrictiveKind, config) } else emptyList()) +
                            removed.filter { removalRefusesKind(it.restrictiveKind, panel.restrictiveKind, config) }
                        ).map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
                if (given.none { it.startEpochMillis < panel.endEpochMillis && panel.startEpochMillis < it.endEpochMillis }) {
                    listOf(panel)
                } else {
                    subtractRegions(listOf(TaskTimeRange(panel.startEpochMillis, panel.endEpochMillis)), given)
                        .map { panel.copy(startEpochMillis = it.startEpochMillis, endEpochMillis = it.endEpochMillis) }
                }
            }
        }
    }

    /**
     * PRD §8: **the no-screen stretches the user has DRAWN** — every period that is or carries a "no screen"
     * period ([PeriodKindConfig.isOrImpliesNoScreen]: a "No screen" period, a `sleep` window, a `before bed`
     * hour, or any kind the account gave that companion), plus wherever the account's combination rules put one
     * ([PeriodKindConfig.closeRegions]; by default where a computer layer and a phone layer overlap).
     *
     * The second half is the definition the whole app reads no-screen time by — "a no-screen period is where
     * BOTH layers fall" ([observedNoScreenRegions] takes the same intersection over the two layers' *evidence*)
     * — so the two one-sided kinds reach the record bank through the rule "no screen" already has instead of
     * growing one of their own. It is the same set [companionPeriods] hands the scheduler, read as spans.
     */
    fun assertedNoScreenRanges(panels: List<TaskPanel>, config: PeriodKindConfig): List<TaskTimeRange> =
        statedKindRegions(panels, config)[PeriodKinds.NO_SCREEN].orEmpty()

    /**
     * PRD §8/§9: the past stretches that were OBSERVED to be no-screen periods — the intersection of the two
     * layers' evidence halves, i.e. the times neither a computer nor a phone was unlocked.
     *
     * This is the same identity [layerRegions] draws ("a stretch carrying BOTH layers is a no-screen period"),
     * read for the SCHEDULER rather than for the calendar: §9's "assume nothing happened" rule must not bank an
     * on-screen task's record over a stretch the devices say nobody was at a screen for. Before this existed,
     * that rule keyed on hand-drawn "No screen" PANELS alone, so on an account where the user had never drawn
     * one it never fired at all — the app banked work straight through a machine the OS reported asleep.
     *
     * Only the EVIDENCE halves intersect here; [layerRegions]' asserted regions (sleep windows, screen breaks,
     * the user's own no-screen periods) are deliberately left out. A screen break SUSPENDS the chunk it lands
     * in rather than cutting it (PRD §15), so folding the assertions in would silently stop recording across
     * every break — a different rule from the one this answers. The hand-drawn periods reach the bank by their
     * own route (the reducer unions them in).
     *
     * [computerAway] / [phoneAway] are the ONE exception, and they are not an assertion in that sense: they
     * are the stretches the USER said they were away from a device of that kind for ([declaredAwayRegions]) —
     * that kind's **"not on a …"** layer ([fakeLayerRegions]: minus where the device really was locked, since
     * the two cannot coexist). The rules' promises are left out because a break is not time the user was absent
     * for; a declaration IS. Each belongs to its own device kind: an away press on the computer says nothing about
     * the phone.
     *
     * Which overlaps of the four layers are no-screen time is the account's combination rules ([config],
     * [PeriodKindConfig.closeRegions]) — by default every computer layer with every phone layer, real or fake.
     *
     * [computerLocked] / [phoneLocked] are the OS lock/standby histories of the two device kinds over
     * `[sinceMillis, untilMillis]`, each **null when no device of that kind could tell** — and null carries the
     * same assumed-LOCKED meaning it has in [layerRegions], which is what makes a phone-less account's whole
     * past turn on the computer's history alone. Both null ⇒ the whole window, matching [derivePauses]' own
     * "no screen unless a device reported activity" default.
     */
    fun observedNoScreenRegions(
        computerLocked: List<TaskTimeRange>?,
        phoneLocked: List<TaskTimeRange>?,
        sinceMillis: Long,
        untilMillis: Long,
        computerAway: List<TaskTimeRange> = emptyList(),
        phoneAway: List<TaskTimeRange> = emptyList(),
        config: PeriodKindConfig = PeriodKindConfig.DEFAULT,
    ): List<TaskTimeRange> {
        if (untilMillis <= sinceMillis) return emptyList()
        val computer = layerRegions(computerLocked, emptyList(), sinceMillis, untilMillis)
        val phone = layerRegions(phoneLocked, emptyList(), sinceMillis, untilMillis)
        val layers =
            mapOf(
                PeriodKinds.NO_COMPUTER_UNLOCKED to computer,
                PeriodKinds.NO_PHONE_UNLOCKED to phone,
                PeriodKinds.NOT_ON_A_COMPUTER to fakeLayerRegions(computerAway, computer),
                PeriodKinds.NOT_ON_A_PHONE to fakeLayerRegions(phoneAway, phone),
            )
        return config.closeRegions(layers)[PeriodKinds.NO_SCREEN].orEmpty()
    }

    /**
     * **a device kind's "not on a …" stretches** — what
     * the user declared away from it ([away], the "I'm away" button) where that device kind is not really locked
     * ([realLayer]): *"'not on a computer' can't be with 'no computer unlocked'"*, same with the phone. The real
     * layer wins wherever both would be said. Not seam-filtered: a declaration shorter than a minute is still one.
     */
    fun fakeLayerRegions(away: List<TaskTimeRange>, realLayer: List<TaskTimeRange>): List<TaskTimeRange> =
        if (away.isEmpty()) emptyList() else subtractRegions(mergeOccupied(away), realLayer)

    /**
     * PRD §8: the stretches the calendar draws as an **inactivity period it derived** — the timeline minus
     * everything already drawn over it ([coveredRegions]: the task panels, the §17 sleep bands, and the
     * user's own hand-added periods).
     *
     * The rule it implements is the user's: **the timeline is fully accounted for** — every stretch is either
     * a task panel or a restrictive period — and the ONE place that can fail to be true is past the instant
     * the scheduler has a definitive schedule for, where there is no answer yet to give. So the window is
     * `[sinceMillis, untilMillis]` with the far end at the **definitive-schedule front**, not at the now-line:
     * the future's empty stretches are as much "nothing is placed here" as the past's, they are simply
     * derived from the plan instead of from what happened.
     *
     * It stays DERIVED on both sides, and that is deliberate (ADR 0002): a band is recomputed every pass and
     * nothing about it is persisted or synced. `materializePastInactivity` wrote exactly this into
     * `state.panels` and was deleted for it — it grew without bound (218 panels on the release account) and
     * it turned an observation into a statement refusing the off-screen tasks too. **Editing one is what
     * materializes it** instead, in the period editor's Save, which is the only moment the user has actually
     * said something about the stretch.
     *
     * A no-screen period is deliberately NOT part of [coveredRegions]: it is not a task panel and it is not
     * grey — it is the period carrying both "nobody unlocked" layers — so a past no-screen stretch with no
     * work in it is idle time and reads as one. Neither is a screen break: its band draws over whatever is
     * underneath, and a break nothing was scheduled in is idle time too.
     *
     * Sub-minute remnants are dropped ([MIN_INACTIVITY_BAND_MILLIS]): the seam between two adjacent panels is
     * not a pause, and drawing it would litter the day with slivers.
     */
    /**
     * Anomaly 2026-10-10 (*"there is an Inactivity period stopping at 16:28:48 and another starting at this exact
     * time"*): **whether [panel] is Inactivity the hole rule laid** ([TaskPanel.tmFill], [vacatedPastFill]) — which the
     * calendar draws as the derived Inactivity it is part of, never as a box of its own. Where a dragged block left a
     * hole next to an idle stretch, the stored fill and the derived band beside it are ONE statement ("nothing here"),
     * and two boxes said it twice. So such a panel is left out of what covers the timeline
     * ([derivedInactivityBands]' `coveredRegions`) and out of the drawn records: the band runs through it. It stays
     * stored — the plan still reads it — and a hand that edits it makes it a period of the user's, drawn as one.
     */
    fun isDerivedInactivityFill(panel: TaskPanel): Boolean =
        panel.tmFill && panel.restrictiveKind == PeriodKinds.INACTIVITY

    fun derivedInactivityBands(
        coveredRegions: List<TaskTimeRange>,
        sinceMillis: Long,
        untilMillis: Long,
    ): List<TaskTimeRange> {
        if (untilMillis <= sinceMillis) return emptyList()
        return subtractRegions(listOf(TaskTimeRange(sinceMillis, untilMillis)), mergeOccupied(coveredRegions))
            .filter { it.endEpochMillis - it.startEpochMillis >= MIN_INACTIVITY_BAND_MILLIS }
    }

    /**
     * PRD §8 (user rule 2026-10-02): **the derived Inactivity [bands] as they would stand once a task block has
     * been moved** from [vacated] to [placed] — what the calendar draws while the block is being dragged, so
     * that the stretch it left reads as idle and the idle stretch it is carried into gives way, exactly as
     * [derivedInactivityBands] will answer after the release.
     *
     * It is that same rule, asked incrementally: what was uncovered stays uncovered except under [placed], and
     * what the block uncovers by leaving is idle wherever nothing else still covers it ([stillCovered] — the
     * other task panels and records, the sleep windows and the user's own non-screen periods). [vacated] is
     * null where the block lay outside the window the bands are derived over (past the definitive-schedule
     * front), since no band is ever drawn there. The sub-minute seam rule applies as it does at rest.
     */
    fun inactivityBandsAfterMove(
        bands: List<TaskTimeRange>,
        vacated: TaskTimeRange?,
        placed: TaskTimeRange,
        stillCovered: List<TaskTimeRange>,
    ): List<TaskTimeRange> {
        val freed = if (vacated == null) emptyList() else subtractRegions(listOf(vacated), stillCovered)
        return subtractRegions(mergeOccupied(bands + freed), listOf(placed))
            .filter { it.endEpochMillis - it.startEpochMillis >= MIN_INACTIVITY_BAND_MILLIS }
    }

    /** The title the §17 sleep windows carry, so a caller can build the same period the fill builds. */
    const val SLEEP_PANEL_TITLE: String = "Sleep"

    /**
     * `side-dev/README.md` § *Restrictive Period*: **the restrictive periods a set of panels holds** — every
     * panel that is one ([TaskPanel.isRestrictivePeriod]), read through the single reading of its kind
     * ([TaskPanel.restrictiveKind]).
     *
     * One function so the fill, the display and the recurrence bars cannot disagree about what a panel
     * restricts. Nothing is clipped here: the bars deliberately look BEHIND the now-line, because a rest that
     * has just happened bars the breaks that follow it.
     */
    fun restrictivePeriodsOf(panels: List<TaskPanel>, config: PeriodKindConfig): List<RestrictivePeriod> {
        val own = panels.mapNotNull { panel ->
            // A materialized DYNAMIC period is not an input to its own placement: the break machine places the three,
            // and feeding last fill's output back in would make each of them a "no screen" stretch that takes the next
            // one. They are derived; only what the user drew and what §17 schedules are the timeline.
            if (panel.screenBreak) return@mapNotNull null
            val kind = panel.restrictiveKind
            if (kind.isEmpty() || panel.endEpochMillis <= panel.startEpochMillis) null
            else
                RestrictivePeriod(
                    panel.startEpochMillis,
                    panel.endEpochMillis,
                    kind,
                    panel.title,
                    // A break the app CONDUCTED is a dynamic restrictive period that really happened, so it
                    // fires the README's first bar (no 20 s period for twenty minutes after it) exactly as a
                    // placed occurrence does. Nothing else about the panel says so - it is a recorded
                    // `no task allowed` span like any other.
                    dynamic = panel.conductedBreak,
                    manual = isUserStated(panel),
                )
        }
        // Each arrives WITH the companion periods its kind carries ([companionPeriods]).
        return own + companionPeriods(own, config)
    }

    /**
     * PRD §17: **the sleep windows and the wind-down hours over `[fromMillis, toMillis)`, as periods** — each
     * WITH the companion periods its kind carries ([companionPeriods]; by default a no-screen period over both).
     * For a caller projecting the §17 schedule past what `state.panels` holds (the calendar's visible span may
     * run past the fill's horizon): the grid the calendar draws and the one the fill places must see the same
     * rest, and a window mapped to a period by hand drops its companions.
     */
    fun projectedSleepPeriods(
        state: SchedulerState,
        fromMillis: Long,
        toMillis: Long,
        timeZone: TimeZone,
        /** The mode at the chip, for the user's rules that say where the hour cannot be ([beforeBedPanels]). */
        mode: Int = DynamicPeriods.MODE_AT_SCREEN,
    ): List<RestrictivePeriod> {
        val placed = placedRefusing(state, PeriodKinds.BEFORE_BED, fromMillis - MILLIS_PER_DAY, toMillis + MILLIS_PER_DAY, timeZone)
        val own =
            nightPeriods(state, fromMillis, toMillis, timeZone) +
                beforeBedPanels(state, fromMillis, toMillis, timeZone, mode).flatMap { hour ->
                    subtractRegions(listOf(TaskTimeRange(hour.startEpochMillis, hour.endEpochMillis)), placed).map {
                        RestrictivePeriod(it.startEpochMillis, it.endEpochMillis, hour.restrictiveKind, hour.title, manual = true)
                    }
                }
        return own + companionPeriods(own, state.periodKindConfig)
    }

    /**
     * The nights of [projectedSleepPeriods], each cut where a block the user placed refuses it ([placedRefusing], R96): the night is a rule's, the block
     * the user's edit. With its companions taken from what is left, the "no screen" goes with it.
     */
    private fun nightPeriods(state: SchedulerState, fromMillis: Long, toMillis: Long, timeZone: TimeZone): List<RestrictivePeriod> =
        subtractRegions(
            sleepRegions(state.sleep, fromMillis, toMillis, timeZone),
            placedRefusing(state, PeriodKinds.SLEEP, fromMillis - MILLIS_PER_DAY, toMillis + MILLIS_PER_DAY, timeZone),
        ).map {
            // The user's Sleep schedule, so `manual` ([isUserStated]: orange).
            RestrictivePeriod(it.startEpochMillis, it.endEpochMillis, PeriodKinds.SLEEP, SLEEP_PANEL_TITLE, manual = true)
        }

    /**
     * The schedulable leaves of [state] as the plan layer sees them at [nowMillis] — priority, minimum time
     * and, above all, the **resilience map** that says where each of them may run and at what share.
     *
     * The same list [fillSchedule] builds, exposed because the recurrence bars need it too: whether a stretch
     * is a REST (the README's "without any task") is a question about the tasks, not about the period.
     */
    fun planTasksOf(state: SchedulerState, nowMillis: Long): List<PlanTask> {
        val leaves = mainLeaves(state)
        if (leaves.isEmpty()) return emptyList()
        return ruleStateAt(state, leaves, nowMillis).map { it.copy(credits = emptyMap()) }
    }

    /**
     * How far behind the line the breaks' rules reach: the longest bar (two hours) and then some. The window a caller
     * asks behind the line in (the environment the machine starts from, the holes a conducted break leaves).
     */
    const val DYNAMIC_PLACEMENT_LOOKBACK_MILLIS: Long = 4L * 60L * 60L * 1000L

    /**
     * exception 2: **how long the banked screen breaks are
     * kept** ([FrozenScreenBreaks]). The same bound the frozen past is replayed over for the lags
     * ([SCHEDULE_PAST_LOOKBACK_CAP_MILLIS]): past it, neither the plan nor anything that reads the breaks looks.
     */
    const val SCREEN_BREAK_HISTORY_RETENTION_MILLIS: Long = 90L * 24L * 60L * 60L * 1000L

    /**
     * **The break machine at the line [nowMillis]**, in [mode] ([ChipMode]) from there on — the state every question
     * about the three breaks is asked of. Continued from the banked record's machine, in the mode it carries, where it can
     * be ([FrozenScreenBreaks.continuesAt]); otherwise made of what the record holds behind the line.
     *
     * Pure: a caller that predicts from it moves a copy. The machine the line itself carries is the engine's
     * ([stepScreenBreaks]).
     */
    fun breakMachineAt(
        screenBreaks: List<ScreenBreak>,
        frozen: FrozenScreenBreaks?,
        nowMillis: Long,
        basePeriods: List<RestrictivePeriod>,
        mode: Int,
        around: EyeBreaks.Around = BreakMachine.aroundOf(basePeriods),
    ): BreakMachine.State {
        val specs = dynamicPeriodSpecs(screenBreaks, basePeriods)
        // The machine the line carries, read at an instant a hair behind it (the engine moved it on a clock read a few
        // milliseconds later than the caller's) is still the line's: predicting from a fresh one there would place every
        // break a few milliseconds off the ones drawn and banked.
        val carried =
            frozen?.machine?.takeIf {
                it.lived != null &&
                    frozen.untilMillis >= nowMillis - FrozenScreenBreaks.STALE_AFTER_MILLIS &&
                    it.atMillis <= nowMillis + CARRIED_MACHINE_LEAD_MILLIS
            }
        val state = if (carried != null) BreakMachine.withSpecs(carried, specs) else startedMachine(specs, frozen, nowMillis, basePeriods, mode)
        return BreakMachine.switchMode(BreakMachine.advance(state, nowMillis, around, specs), mode)
    }

    /** How far ahead of the caller's instant the machine the line carries may be and still be the line's. */
    private const val CARRIED_MACHINE_LEAD_MILLIS: Long = 60_000L

    /**
     * A machine with none to continue from, at the line: the breaks the record holds and those the app conducted, and what the
     * modes left behind it. ([replayScreenBreaks] walks the stretch since the record, where there is one.)
     */
    private fun startedMachine(
        specs: List<DynamicPeriods.Spec>,
        frozen: FrozenScreenBreaks?,
        nowMillis: Long,
        basePeriods: List<RestrictivePeriod>,
        mode: Int,
    ): BreakMachine.State {
        val history =
            BreakMachine.absorbHistory(
                BreakMachine.initial(nowMillis, mode),
                specs,
                banked = frozen?.breaks.orEmpty(),
            )
        return BreakMachine.knowing(history, frozen?.passed.orEmpty(), specs)
    }

    /**
     * What one move of the line did to the three breaks ([stepScreenBreaks]): the record as it now stands, what was
     * banked and un-banked on the way (for the store), and the machine's [events] (for the cues).
     */
    data class BreakStep(
        val record: FrozenScreenBreaks,
        val events: List<BreakMachine.Event>,
        val added: List<BankedBreak>,
        val removed: List<BankedBreak>,
    )

    /**
     * **the line moves to [nowMillis]** — the runtime's one step of the break machine, and the one writer of what is
     * banked. Every break the line enters is banked whole, from its start; one cut by a "user action" or by a mode ends there
     * ([actScreenBreaks]). Nothing behind the line is placed or moved otherwise: the record IS the past.
     */
    fun stepScreenBreaks(
        screenBreaks: List<ScreenBreak>,
        frozen: FrozenScreenBreaks?,
        nowMillis: Long,
        basePeriods: List<RestrictivePeriod>,
        mode: Int,
        /** What [basePeriods] make of the line around the breaks, when the caller holds it compiled ([BreakMachine.aroundOf]). */
        around: EyeBreaks.Around = BreakMachine.aroundOf(basePeriods),
    ): BreakStep = moveScreenBreaks(screenBreaks, frozen, nowMillis, basePeriods, mode) { machine, specs, events ->
        BreakMachine.advance(machine, nowMillis, around, specs, events)
    }

    /**
     * **A "user action" at the line** ([BreakMachine.act]): the breaks the line is in end at [atMillis], and the rules
     * place them again right of it. Where the line is in no rest it changes nothing.
     */
    fun actScreenBreaks(
        screenBreaks: List<ScreenBreak>,
        frozen: FrozenScreenBreaks?,
        atMillis: Long,
        basePeriods: List<RestrictivePeriod>,
        mode: Int,
        around: EyeBreaks.Around = BreakMachine.aroundOf(basePeriods),
    ): BreakStep = moveScreenBreaks(screenBreaks, frozen, atMillis, basePeriods, mode) { machine, specs, events ->
        BreakMachine.act(machine, atMillis, around, specs, events)
    }

    private fun moveScreenBreaks(
        screenBreaks: List<ScreenBreak>,
        frozen: FrozenScreenBreaks?,
        nowMillis: Long,
        basePeriods: List<RestrictivePeriod>,
        mode: Int,
        move: (BreakMachine.State, List<DynamicPeriods.Spec>, MutableList<BreakMachine.Event>) -> BreakMachine.State,
    ): BreakStep {
        val specs = dynamicPeriodSpecs(screenBreaks, basePeriods)
        if (frozen != null && frozen.untilMillis > nowMillis && (frozen.machine?.atMillis ?: Long.MAX_VALUE) > nowMillis) {
            return BreakStep(frozen, emptyList(), emptyList(), emptyList())
        }
        val carried = frozen?.machine?.takeIf { it.lived != null && frozen.continuesAt(maxOf(nowMillis, frozen.untilMillis)) && it.atMillis <= nowMillis }
        val start = if (carried != null) BreakMachine.withSpecs(carried, specs) else startedMachine(specs, frozen, nowMillis, basePeriods, mode)
        val events = ArrayList<BreakMachine.Event>()
        val machine = BreakMachine.switchMode(move(start, specs, events), mode, events)
        return banked(frozen, machine, events, nowMillis, nowMillis - SCREEN_BREAK_HISTORY_RETENTION_MILLIS)
    }

    /**
     * `docs/scheduler/scheduler requirements.md`: *"one line per account"*, *"Delays in syncing between devices can modify
     * data retroactively"*. **The breaks from [fromMillis] to [nowMillis] placed again from what every device of the
     * account shares**: the periods of the state ([basePeriods]), what the modes asked of the chip with the devices locked and
     * unlocked as they were ([FrozenScreenBreaks.passed]) and the "user action" points. What was banked from [fromMillis] on is
     * replaced. Its events are history: none is announced.
     */
    fun replayScreenBreaks(
        screenBreaks: List<ScreenBreak>,
        frozen: FrozenScreenBreaks,
        fromMillis: Long,
        nowMillis: Long,
        basePeriods: List<RestrictivePeriod>,
        liveMode: Int,
        /** The seconds the user acted in on the devices of the account ([UserActions]), in order. */
        actionSeconds: List<Long> = emptyList(),
    ): BreakStep {
        val specs = dynamicPeriodSpecs(screenBreaks, basePeriods)
        val floor = nowMillis - SCREEN_BREAK_HISTORY_RETENTION_MILLIS
        // (a banked break the walk starts inside is walked again whole: the walk starts at its start)
        var from = maxOf(fromMillis, floor)
        while (true) from = frozen.breaks.filter { it.startMillis < from && from < it.endMillis }.minOfOrNull { it.startMillis } ?: break
        if (from >= nowMillis || specs.isEmpty()) return BreakStep(frozen, emptyList(), emptyList(), emptyList())
        val around = BreakMachine.aroundOf(basePeriods)
        val kept = frozen.breaks.filter { it.startMillis < from }
        val events = ArrayList<BreakMachine.Event>()
        // This device's own points, to the millisecond, where the account's seconds do not say them already.
        val inSeconds = actionSeconds.toHashSet()
        val own = frozen.machine?.actions.orEmpty()
        // One no whole break fits around says nothing the points beside it do not: hours at a keyboard are a few points a minute.
        val near = specs.minOf { it.durationMillis }
        val actions = ArrayList<Long>()
        val all = (own.filter { it.floorDiv(1000) !in inSeconds } + actionSeconds.map { it * 1000 }).sorted()
        for ((i, a) in all.withIndex()) {
            val after = all.getOrNull(i + 1)
            if (after == null || actions.isEmpty() || after - actions.last() >= near) actions += a
        }
        val passed = frozen.passed
        fun modeAt(t: Long): Int = passed.firstOrNull { it.startMillis <= t && t < it.endMillis }?.mode ?: ChipMode.NOTHING
        var machine =
            startedMachine(specs, FrozenScreenBreaks(kept, from, from, null, frozen.away, passed), from, basePeriods, modeAt(from))
                .copy(actions = BreakMachine.thinned(actions.filter { it <= from }, from))
        // The actions, and where what is asked of the chip changed: at one instant the action is first, as it is what unlocked
        // the device.
        val steps =
            (actions.map { it to true } + passed.flatMap { listOf(it.startMillis, it.endMillis) }.distinct().map { it to false })
                .filter { it.first in (from + 1)..nowMillis }.sortedWith(compareBy({ it.first }, { !it.second }))
        // Most points fall in no rest, where an action changes nothing: they cost a look, not a step of the machine.
        var next = Long.MIN_VALUE
        for ((a, acted) in steps) {
            if (!acted) machine = BreakMachine.switchMode(BreakMachine.advance(machine, a, around, specs, events), modeAt(a), events)
            else {
                if (a < next && !BreakMachine.restsAt(machine, a, around)) continue
                machine = BreakMachine.act(machine, a, around, specs, events)
            }
            next = BreakMachine.nextEventMillis(machine, around, specs) ?: Long.MIN_VALUE
        }
        machine = BreakMachine.switchMode(BreakMachine.advance(machine, nowMillis, around, specs, events), liveMode, events)
        val walked = banked(FrozenScreenBreaks(kept, frozen.untilMillis, frozen.lineMillis, null, frozen.away, passed), machine, events, nowMillis, floor).record
        // What the line banked from where the walk stops on is the line's: kept as it is.
        val record = walked.copy(breaks = (walked.breaks.filter { it.startMillis < nowMillis } + frozen.breaks.filter { it.startMillis >= nowMillis }).sortedBy { it.startMillis })
        val old = frozen.breaks.toSet()
        val now = record.breaks.toSet()
        return BreakStep(record, emptyList(), added = (now - old).toList(), removed = (old - now).toList())
    }

    /**
     * History was rewritten behind the line — a break the app conducted ([dynamic]), one the user removed: the machine
     * reads it again ([BreakMachine.absorbHistory]). A trigger of its own, never a tick.
     */
    fun absorbScreenBreakHistory(
        frozen: FrozenScreenBreaks?,
        specs: List<DynamicPeriods.Spec>,
    ): FrozenScreenBreaks? {
        val machine = frozen?.machine?.takeIf { it.lived != null } ?: return frozen
        val absorbed =
            BreakMachine.absorbHistory(BreakMachine.withSpecs(machine, specs), specs, banked = frozen.breaks)
        return if (absorbed == machine) frozen else frozen.copy(machine = absorbed)
    }

    /** The record after the machine moved: [events] banked, pruned, the front and the machine at the line. */
    private fun banked(
        frozen: FrozenScreenBreaks?,
        machine: BreakMachine.State,
        events: List<BreakMachine.Event>,
        nowMillis: Long,
        floor: Long,
    ): BreakStep {
        val breaks = frozen?.breaks.orEmpty().toMutableList()
        val added = ArrayList<BankedBreak>()
        val removed = ArrayList<BankedBreak>()
        // (keyed by start AND label, as the store is: breaks of two labels may start at one instant)
        fun unbankAt(start: Long, label: String) {
            val gone = breaks.filter { it.startMillis == start && it.label == label }
            breaks.removeAll(gone)
            removed += gone
            added.removeAll { it.startMillis == start && it.label == label }
        }
        fun bank(b: BankedBreak) {
            unbankAt(b.startMillis, b.label)
            breaks += b
            added += b
        }
        for (e in events) {
            when (e) {
                // (one the user placed is their period, drawn and synced as such: nothing to bank)
                is BreakMachine.Event.Started -> if (!e.conducted && !e.byUser) {
                    // Placed again right of a user action: the line stayed in the break but for that point, so it is one
                    // banked break, longer than its kind ([BreakMachine.absorbHistory] reads its last piece).
                    val cut = if (e.again) breaks.lastOrNull { it.label == e.label && it.endMillis == e.startMillis - 1 } else null
                    bank(cut?.copy(endMillis = e.endMillis) ?: BankedBreak(e.label, e.startMillis, e.endMillis))
                }
                is BreakMachine.Event.Cut -> {
                    val at = breaks.lastOrNull { it.label == e.label && it.startMillis <= e.startMillis && e.startMillis < it.endMillis }
                    if (at != null) {
                        if (e.atMillis > at.startMillis) bank(at.copy(endMillis = e.atMillis)) else unbankAt(at.startMillis, at.label)
                    }
                }
                else -> Unit
            }
        }
        // What the store is told to delete is what it held; a break banked and removed within one step never reached it.
        val stored = frozen?.breaks.orEmpty().toSet()
        val record =
            FrozenScreenBreaks(
                breaks.filter { it.endMillis > floor }.sortedBy { it.startMillis },
                maxOf(nowMillis, frozen?.untilMillis ?: nowMillis),
                maxOf(nowMillis, frozen?.lineMillis ?: nowMillis),
                machine,
                frozen?.away.orEmpty(),
                frozen?.passed.orEmpty(),
            )
        return BreakStep(record, events, added, removed.filter { it in stored })
    }

    /**
     * The suffix a dynamic period's panel id carries when the now-line is **DRAGGING** it — the half-open
     * `(t_p, t_p + d]` of a break that is due and that a mode refuses where the chip is ([ChipMode.refuses]).
     *
     * It is in the id and not in a field of its own because a dynamic period's panel is DERIVED: every fill
     * cuts the three and regenerates them ([fillSchedule]'s `kept` filter), so nothing persisted ever has to
     * carry it, and every reader already has the id in hand. Read it through [isDraggedScreenBreak].
     */
    const val DRAGGED_BREAK_ID_SUFFIX: String = "/dragged"


    /**
     * Whether [panel] is one of the three dynamic periods that the now-line is **dragging**, rather than one
     * simply placed where the machine put it.
     *
     * The distinction matters for exactly one reason, and it is a rule of the plan rather than of the
     * drawing: **a dragged period never happens** while the mode lasts: pushed to `(t_p, t_p + d]` at every position of the
     * line, it has the chip in it at none. So [fillSchedule] draws it and does not plan around it; the plan made when the mode
     * ends does.
     */
    fun isDraggedScreenBreak(panel: TaskPanel): Boolean =
        panel.screenBreak && panel.id.endsWith(DRAGGED_BREAK_ID_SUFFIX)

    /**
     * The mark a dynamic period's panel id carries when **the user put it where it stands** ([placeBreakByHand]) — in
     * the id for the reason [DRAGGED_BREAK_ID_SUFFIX] is. Read it through [isHandPlacedScreenBreak].
     */
    const val HAND_BREAK_ID_MARK: String = "/hand"

    /** Whether [panel] is one of the three dynamic periods standing where a hand put it: what its blue outline says. */
    fun isHandPlacedScreenBreak(panel: TaskPanel): Boolean =
        panel.screenBreak && panel.id.removeSuffix(DRAGGED_BREAK_ID_SUFFIX).endsWith(HAND_BREAK_ID_MARK)

    /** [placed] as the panels the calendar and the plan read, over `[fromMillis, toMillis]`. */
    private fun placedPanels(
        screenBreaks: List<ScreenBreak>,
        placed: List<BreakMachine.Placed>,
        fromMillis: Long,
        toMillis: Long,
        /** What is asked of the chip, at [fromMillis] ([isDraggedScreenBreak]). */
        mode: Int,
    ): List<TaskPanel> {
        val titleOfLabel = dynamicPeriodTitles(screenBreaks)
        val indexOfTitle = screenBreaks.withIndex().associate { (i, side) -> side.title to i }
        return placed
            .filter { it.endMillis > fromMillis && it.startMillis <= toMillis }
            .map { p ->
                val title = titleOfLabel[p.label] ?: p.label
                screenBreakPanel(
                    indexOfTitle[title] ?: 0, title, p.startMillis, p.endMillis,
                    dragged = ChipMode.refuses(mode, p.label) && p.startMillis <= fromMillis + 1,
                    kind = DynamicPeriods.breakKind(p.label),
                )
            }
            .sortedBy { it.startEpochMillis }
    }

    /**
     * **the three ahead of the line as they are
     * drawn** — the break the line is in, the one it drags (`]now line; now line + d]`, [isDraggedScreenBreak]), and every
     * one the machine places from there for a line that takes each break where it falls and is away in every known
     * no-screen period ([BreakMachine.predict]). What the calendar draws and what the server is told.
     *
     * [basePeriods] is the environment ([breakEnvironment]); [frozen] the record the line carries; [mode] the mode the
     * devices report.
     */
    fun screenBreakPanels(
        screenBreaks: List<ScreenBreak>,
        nowMillis: Long,
        horizonMillis: Long = nowMillis + SCHEDULE_HORIZON_MILLIS,
        basePeriods: List<RestrictivePeriod> = emptyList(),
        mode: Int = DynamicPeriods.MODE_AT_SCREEN,
        frozen: FrozenScreenBreaks? = null,
        /** Handed those of them a rest pulled back from where they were due. */
        pulledBack: MutableList<UserRules.PulledBack>? = null,
    ): List<TaskPanel> {
        val specs = dynamicPeriodSpecs(screenBreaks, basePeriods)
        if (specs.isEmpty() || horizonMillis < nowMillis) return emptyList()
        val around = BreakMachine.aroundOf(basePeriods)
        val machine = breakMachineAt(screenBreaks, frozen, nowMillis, basePeriods, mode, around)
        val placed = BreakMachine.predict(machine, horizonMillis + 1, around, specs)
        if (pulledBack != null) for (b in placed) b.pulledFromMillis?.let { pulledBack += UserRules.PulledBack(b.startMillis, b.endMillis, it) }
        return placedPanels(screenBreaks, placed, nowMillis, horizonMillis, mode)
    }

    /**
     * **The breaks the line will meet** — what a plan is built around: the breaks the calendar draws ([screenBreakPanels]) less
     * the one the line drags. A "user action" in one moves it and those after it: the engine asks for a new plan once the
     * break has ended.
     */
    fun breaksTheLineWillMeet(
        screenBreaks: List<ScreenBreak>,
        nowMillis: Long,
        horizonMillis: Long,
        basePeriods: List<RestrictivePeriod>,
        mode: Int,
        frozen: FrozenScreenBreaks?,
    ): List<TaskPanel> = screenBreakPanels(screenBreaks, nowMillis, horizonMillis, basePeriods, mode, frozen).filterNot(::isDraggedScreenBreak)

    /**
     * The breaks as they are drawn ([screenBreakPanels]) whose START falls in `[fromMillis, toMillis]` — the instants a
     * break begins, ahead of the line [nowMillis].
     */
    fun screenBreakOccurrencesBetween(
        screenBreaks: List<ScreenBreak>,
        fromMillis: Long,
        toMillis: Long,
        basePeriods: List<RestrictivePeriod> = emptyList(),
        nowMillis: Long = fromMillis,
        mode: Int = DynamicPeriods.MODE_AT_SCREEN,
        frozen: FrozenScreenBreaks? = null,
    ): List<TaskPanel> =
        screenBreakPanels(screenBreaks, nowMillis, toMillis, basePeriods, mode, frozen)
            .filter { it.startEpochMillis in fromMillis..toMillis }

    /**
     * the dynamic periods that fall in `[fromMillis, toMillis]`
     * **behind the now-line** — the calendar's past-side markers — **read off the banked record and nothing else**
     * ([FrozenScreenBreaks], written by [stepScreenBreaks] as the line enters each one).
     *
     * *"The schedule at t < $now line$ never changes as $now line$ increases."* A break the line is still inside is
     * banked whole and drawn whole. No record means no past breaks drawn — never a re-derivation.
     */
    fun takenScreenBreakPanels(
        screenBreaks: List<ScreenBreak>,
        fromMillis: Long,
        toMillis: Long,
        frozen: FrozenScreenBreaks?,
        /**
         * The panels over the window: a break banked under a user's "no B" of its own kind (the break dragged away —
         * `calendar requirements.md`) is no more, on every device whatever each banked ([breakRefusals]' removed markers).
         */
        panels: List<TaskPanel> = emptyList(),
    ): List<TaskPanel> {
        if (toMillis < fromMillis || frozen == null) return emptyList()
        val removals =
            breakRefusals(panels.filter { it.endEpochMillis > fromMillis && it.startEpochMillis <= toMillis && PeriodKinds.isRemovalKind(it.restrictiveKind) }, emptyMap(), PeriodKindConfig.DEFAULT)
                .filter { it.kind.startsWith(PeriodKinds.BREAK_REMOVED_PREFIX) }
        val titleOfLabel = dynamicPeriodTitles(screenBreaks)
        val indexOfTitle = screenBreaks.withIndex().associate { (i, side) -> side.title to i }
        // Asked on every display tick over a record of up to 90 days (`docs/invariants/display-hot-path.md`: bounded
        // by the visible window, never by the history): the record is kept sorted by start, and no break outlasts a
        // day, so bisect to the window and walk only what is in it.
        val breaks = frozen.breaks
        var lo = 0
        var hi = breaks.size
        val from = fromMillis - BANKED_BREAK_MAX_REACH_MILLIS
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (breaks[mid].startMillis < from) lo = mid + 1 else hi = mid
        }
        val inWindow = ArrayList<BankedBreak>()
        for (k in lo until breaks.size) {
            val b = breaks[k]
            if (b.startMillis > toMillis) break
            if (b.endMillis > fromMillis && b.endMillis > b.startMillis &&
                removals.none { it.kind == PeriodKinds.breakRemovedKind(b.label) && it.startMillis < b.endMillis && b.startMillis < it.endMillis }
            ) {
                inWindow += b
            }
        }
        return inWindow
            .map { banked ->
                val title = titleOfLabel[banked.label] ?: banked.label
                screenBreakPanel(
                    indexOfTitle[title] ?: 0, title, banked.startMillis, banked.endMillis, dragged = false,
                    kind = DynamicPeriods.breakKind(banked.label),
                    byHand = banked.byHand,
                )
            }
    }

    /** How far before a window a banked break may start and still reach into it: none lasts anywhere near a day. */
    private const val BANKED_BREAK_MAX_REACH_MILLIS: Long = 24L * 60L * 60L * 1000L

    /**
     * The three the README names, read off the account's [ScreenBreak] list: a label (its role among the
     * three), how long it lasts, and its own recurrence bar — which is exactly [ScreenBreak.intervalMillis],
     * already 20 min / 1 h / 2 h in [DEFAULT_SCREEN_BREAKS].
     *
     * The labels the bars key on are positional, not textual — the shortest of the three is the README's
     * "20s", the longest its "15min" — so the debug fast-break override (which retimes the durations and
     * nothing else) keeps working, and so does an account whose breaks were retitled.
     */
    fun dynamicPeriodSpecs(screenBreaks: List<ScreenBreak>, periods: List<RestrictivePeriod> = emptyList()): List<DynamicPeriods.Spec> {
        val valid = screenBreaks.filter { isValidScreenBreak(it) }
        if (valid.isEmpty()) return emptyList()
        return valid.sortedBy { it.durationMillis }.mapIndexed { i, side ->
            val label = barLabelOf(side, i)
            val kind = PeriodKinds.breakRefusedKind(label)
            // (a 15min one the user placed or removed in a build before 2026-12-27 was "eye rest and moving" too)
            val roles = if (label == DynamicPeriods.LABEL_5MIN) listOf(label, DynamicPeriods.LABEL_15MIN) else listOf(label)
            DynamicPeriods.Spec(
                label = label,
                durationMillis = side.durationMillis,
                cadenceMillis = side.intervalMillis,
                // Where it cannot be chosen ([breakRefusals]), merged and sorted.
                refused = BreakMachine.merged(periods.filter { it.kind == kind || it.kind == PeriodKinds.NO_BREAK }.map { DynamicPeriods.Span(it.startMillis, it.endMillis) }),
                notFrom = PeriodKinds.breakNotFromKind(label).let { notFromKind ->
                    BreakMachine.merged(periods.filter { it.kind == notFromKind }.map { DynamicPeriods.Span(it.startMillis, it.endMillis) })
                },
                // Where the user placed it, and removed it ([breakRefusals] too), merged and sorted.
                placed = roles.map(PeriodKinds::breakPlacedKind).let { placedKinds ->
                    BreakMachine.merged(periods.filter { it.kind in placedKinds }.map { DynamicPeriods.Span(it.startMillis, it.endMillis) })
                },
                removed = roles.map(PeriodKinds::breakRemovedKind).let { removedKinds ->
                    BreakMachine.merged(periods.filter { it.kind in removedKinds }.map { DynamicPeriods.Span(it.startMillis, it.endMillis) })
                },
                // Where somebody who does not need the eyes would be in it ([eyesRests]).
                filled = PeriodKinds.breakFilledKind(label).let { filledKind ->
                    BreakMachine.merged(periods.filter { it.kind == filledKind }.map { DynamicPeriods.Span(it.startMillis, it.endMillis) })
                },
                pausing = PeriodKinds.breakPausedKind(label).let { pausedKind ->
                    BreakMachine.merged(periods.filter { it.kind == pausedKind }.map { DynamicPeriods.Span(it.startMillis, it.endMillis) })
                },
                keeps = periods.mapNotNull { PeriodKinds.keptOutBy(label, it.kind) }.distinct(),
            )
        }
    }

    /** Which of the account's breaks each bar label stands for — the inverse of [dynamicPeriodSpecs]. */
    fun dynamicPeriodTitles(screenBreaks: List<ScreenBreak>): Map<String, String> {
        val valid = screenBreaks.filter { isValidScreenBreak(it) }.sortedBy { it.durationMillis }
        return valid.mapIndexed { i, side -> barLabelOf(side, i) to side.title }.toMap()
    }

    /** The role of [side], the [i]th by length: its key says it; one without (an account's of old) is told by its length, else its place. */
    private fun barLabelOf(side: ScreenBreak, i: Int): String =
        when (side.key) {
            LOOK_AWAY_KEY -> DynamicPeriods.LABEL_20S
            FIVE_MIN_BREAK_KEY -> DynamicPeriods.LABEL_5MIN
            FIFTEEN_MIN_BREAK_KEY -> DynamicPeriods.LABEL_15MIN
            else -> when (side.durationMillis) {
                5L * MILLIS_PER_MINUTE -> DynamicPeriods.LABEL_5MIN
                15L * MILLIS_PER_MINUTE -> DynamicPeriods.LABEL_15MIN
                else -> DYNAMIC_BAR_LABELS.getOrNull(i) ?: side.title
            }
        }

    /** The README's three, shortest first — the roles the recurrence bars are written against. */
    private val DYNAMIC_BAR_LABELS: List<String> =
        listOf(DynamicPeriods.LABEL_20S, DynamicPeriods.LABEL_5MIN, DynamicPeriods.LABEL_15MIN)

    /**
     * **the panels as the rules give them
     * at the line, with the breaks ahead of it** — [atLine], and a run does not hold where a break ahead of the line
     * refuses its task.
     *
     * A break the mode in force keeps out of the chip is right after it at every position of the chip, so no stored span could
     * say where it is — it is read here, with the rules, wherever the break stands when the question is asked. The
     * runs the fill itself placed under a break are laid line-bound ([TaskPanel.lineBound]); this covers what no fill
     * could know, the break the line has carried on to since.
     *
     * Refuses, not covers: what a break takes from a run is decided per TASK ([breakRefusedRanges]). One that does not need the
     * eyes, and was not kept out of this kind of break, keeps its run through it.
     *
     * It only ever reaches FORWARD: every refusing region begins at or after the line, so a run straddling it keeps
     * its elapsed head — the requirements' *"task panels in its passing"*. Only [isRegeneratedPanel] panels are
     * concerned: a pinned/manual block, each occurrence of one that repeats, and a chore are pre-placed blocks no period moves.
     * Each resumed piece takes a distinct id so two blocks never share one.
     */
    fun atLine(
        panels: List<TaskPanel>,
        breakPanels: List<TaskPanel>,
        nowMillis: Long,
        // What each task is resilient to: with none, a break turns every task away.
        tasks: Map<TaskId, Task> = emptyMap(),
        config: PeriodKindConfig = PeriodKindConfig.DEFAULT,
    ): List<TaskPanel> {
        // EVERY break ahead of the line, not only the one sitting on it: one the mode keeps out of the chip stays ahead of it, so
        // the plan runs straight through it, and this clip is the whole of what makes it read as the break it is on screen.
        // Every refusing region begins at or after the now-line (that one at `chip + 1`, the half-open
        // `(chip, chip + d]`), so the clip only ever reaches forward.
        val chain = breakPanels.filter { it.endEpochMillis > nowMillis }
        if (chain.isEmpty()) return atLine(panels, nowMillis)
        val end = chain.maxOf { it.endEpochMillis }
        // What the chain refuses THIS task: a break turns it away from end to end, or from none of it.
        val refusedByTask = HashMap<TaskId?, List<TaskTimeRange>>()
        fun refusedRegions(taskId: TaskId?): List<TaskTimeRange> = refusedByTask.getOrPut(taskId) {
            val task = taskId?.let { tasks[it] }
            val out = mutableListOf<TaskTimeRange>()
            for (band in chain) {
                for (r in breakRefusedRanges(band, task, config)) {
                    val from = maxOf(r.startEpochMillis, nowMillis)
                    val to = minOf(r.endEpochMillis, end)
                    if (to > from) out += TaskTimeRange(from, to)
                }
            }
            mergeOccupied(out)
        }
        return atLine(panels, nowMillis).flatMap { panel ->
            when {
                // Fixed blocks and the bands are not the plan; a period cannot move them. A restrictive
                // period is never cut at all — it is what the cut is made of (the §17 wind-down included).
                !isRegeneratedPanel(panel) || PanelRepeats.isOccurrence(panel) || panel.isRestrictivePeriod -> listOf(panel)
                // Wholly past, or already past the break: untouched.
                panel.endEpochMillis <= nowMillis || panel.startEpochMillis >= end -> listOf(panel)
                // Every refusing region starts at/after the now-line, so a straddling panel keeps its elapsed
                // head (that time really was worked) and what survives resumes under a distinct id.
                else -> panel.minus(refusedRegions(panel.taskId))
            }
        }
    }

    /**
     * **the panels as the rules give them at the line** — every panel as it is, and the stretches of a run held at the
     * line ([TaskPanel.heldAtLine]) with the line's extent: absent before the line reaches them, up to the line while it is
     * in one, whole once passed. What the calendar draws and locks on.
     *
     * Bounded by what it is handed (the visible span on the display path), and the same list when no run holds at
     * the line at all.
     */
    fun atLine(panels: List<TaskPanel>, nowMillis: Long): List<TaskPanel> {
        if (panels.none { it.lineBound }) return panels
        return panels.flatMap { panel ->
            // A block the user placed is a pre-placed block no period moves: it is whole wherever it stands. (Anomaly
            // 2026-10-08: a run laid at the line, dragged by hand, kept the stretches it held there — and dragged
            // back onto the line it was cut there. The reducer drops them now; one stored before is read so.)
            if (!isRegeneratedPanel(panel)) return@flatMap listOf(panel)
            // What of each held stretch the line has not reached yet: the rules give nothing there before it does.
            val ahead = panel.heldAtLine.mapNotNull { span ->
                TaskTimeRange(maxOf(span.startEpochMillis, nowMillis), span.endEpochMillis)
                    .takeIf { it.endEpochMillis > it.startEpochMillis }
            }
            if (ahead.isEmpty() || panel.endEpochMillis <= nowMillis) listOf(panel) else panel.minus(ahead)
        }
    }



    /**
     * This panel with [regions] (merged and sorted) cut out of it. The first surviving piece keeps the panel's
     * id and each later one takes a distinct `/resume` id, so two display blocks can never share one.
     */
    private fun TaskPanel.minus(regions: List<TaskTimeRange>): List<TaskPanel> {
        if (regions.isEmpty()) return listOf(this)
        return subtractRegions(listOf(TaskTimeRange(startEpochMillis, endEpochMillis)), regions)
            .mapIndexed { index, part -> piece(part.startEpochMillis, part.endEpochMillis, index) }
    }

    private fun TaskPanel.piece(start: Long, stop: Long, index: Int): TaskPanel =
        copy(
            id = if (index == 0) id else id + "/resume" + (if (index == 1) "" else index.toString()),
            startEpochMillis = start,
            endEpochMillis = stop,
        )

    /**
     * PRD §14/§15: a cue boundary the now-line crossed — the atom of the engine's single ordered cue sweep.
     *
     * [ReminderDue] is here rather than on the alarms' sweep on purpose: a reminder is **not** armed with the
     * OS (the one alarm slot a device has belongs to the alarms and the timers, `alarms-and-timers.md`), so it
     * is announced by the running app like the break cues are, and in the same boundary order as them.
     */
    enum class CueKind { LookAwayStart, RestPoseDue, ReminderDue, WindDown, PeriodNotice }

    /**
     * A single cue crossing: fire the [kind] cue for [title] at [instant]. [endInstant] is the look-away's
     * resume moment (`start + duration`) for [CueKind.LookAwayStart], else equal to [instant].
     *
     * [sourceId] names the thing that is due where the [title] cannot: a [CueKind.ReminderDue] carries its
     * **tag's panel id**, which is how the engine finds the reminder's own alert settings (PRD §11) and how it
     * de-dupes — the id is stable across a regeneration of the tags while the instant of a reminder with no
     * time of day is not. A [CueKind.PeriodNotice] carries [RuleProgram.PeriodNotice.id], its [title] is the
     * period's and its [endInstant] the period's START, its [periodKind] and [periodEndMillis] the period's kind and
     * end. Empty for the break cues, which are named by their title.
     */
    data class CueCrossing(
        val instant: Long,
        val kind: CueKind,
        val title: String,
        val endInstant: Long,
        val sourceId: String = "",
        val periodKind: String = "",
        val periodEndMillis: Long = endInstant,
    )

    /** PRD §14: the reminder tags among [panels] that are still to be announced — unchecked chore tags. */
    fun reminderTagsOf(panels: List<TaskPanel>): List<TaskPanel> = panels.filter { it.chore && !it.checked }

    /**
     * PRD §14: the **reminder tags** the now-line crossed in `(fromMillis, toMillis]`, as cue crossings.
     *
     * The occurrence source is the tag itself — the zero-duration panel the calendar draws, laid by
     * [choreScheduledPanels] and kept by the regeneration — rather than a second reading of the reminders'
     * recurrence arithmetic. A reminder's placement is not a formula per local day the way an alarm's is: it
     * is dispersed, constrained by another reminder, anchored on the last completion, and a manually placed
     * tag is a placement too. Announcing off a second derivation of that is how the app would come to say a
     * reminder is due at an instant the calendar does not draw it at.
     *
     * A **checked** tag is a completion, so it is not announced: the user has already done the thing. An
     * overdue unchecked one rides the now-line on the calendar but keeps the instant it was *for*, which is
     * the boundary that gets crossed exactly once.
     */
    fun reminderCueOccurrencesBetween(
        tags: List<TaskPanel>,
        fromMillis: Long,
        toMillis: Long,
    ): List<CueCrossing> =
        reminderTagsOf(tags).asSequence()
            .filter { it.startEpochMillis > fromMillis && it.startEpochMillis <= toMillis }
            .map {
                CueCrossing(
                    instant = it.startEpochMillis,
                    kind = CueKind.ReminderDue,
                    title = it.title,
                    endInstant = it.startEpochMillis,
                    sourceId = it.id,
                )
            }
            .toList()

    /**
     * PRD §15 / docs/invariants/screen-breaks.md "each fires exactly once, **in order**": the cue boundaries the line crossed, as a single list
     * sorted by their true boundary [CueCrossing.instant]. This is the pure core the engine's one cue sweep drives.
     *
     * **The breaks are the machine's own transitions** ([BreakMachine.Event], `docs/scheduler/scheduler requirements.md` §
     * *Rule Structure*): the line entering the 20 s break is its start ([CueKind.LookAwayStart], resumed at its end); a pose
     * where the line enters it. One an action cut and the rules placed again ([BreakMachine.Event.Started.again]) is not
     * announced twice (one that began behind a lock is, at the return: [BreakMachine.Event.Started.untold]), and a 20 s break in a rest that goes on after it ([BreakMachine.Event.Started.inRest]) not at all:
     * the user is told of that rest itself, and "resume work" would be wrong. Nothing here asks where a break falls: the
     * machine said so as the line moved.
     *
     * A pose due already in [alreadyNotifiedPoseDues] is omitted, so a sweep that revisits an instant announces once;
     * a look-away carries its resume instant as [CueCrossing.endInstant].
     *
     * **With every screen of the account locked a screen break is not announced** ([DynamicPeriods.breaksAreNotifiedAt], asked
     * with the [mode] the line crossed it in). The **wind-down** and the reminders are unaffected.
     *
     * Staleness (real age), the screen-active gate and the once-only de-dupe stay in the engine, which owns the clock
     * and the fired-boundary memory.
     */
    fun cueCrossings(
        screenBreaks: List<ScreenBreak>,
        breakEvents: List<BreakMachine.Event>,
        mode: Int,
        windDownInstants: List<Long>,
        automaticSchedule: Boolean,
        alreadyNotifiedPoseDues: Map<String, Long>,
        fromMillis: Long,
        toMillis: Long,
        /**
         * PRD §14: the reminder tags to announce off ([reminderCueOccurrencesBetween]) — the calendar's own. Empty asks
         * about no reminders.
         */
        reminderTags: List<TaskPanel> = emptyList(),
        /** User rule 2026-10-15: the periods' notices the rule cursor crossed ([RuleProgram.PeriodNotice]). */
        periodNotices: List<RuleProgram.PeriodNotice> = emptyList(),
    ): List<CueCrossing> {
        val out = mutableListOf<CueCrossing>()
        val titleOfLabel = dynamicPeriodTitles(screenBreaks)
        if (DynamicPeriods.breaksAreNotifiedAt(mode)) {
            fun pose(label: String, due: Long) {
                val title = titleOfLabel[label] ?: return
                if (automaticSchedule && alreadyNotifiedPoseDues[title] != due) {
                    out += CueCrossing(due, CueKind.RestPoseDue, title, due)
                }
            }
            for (e in breakEvents) {
                when (e) {
                    is BreakMachine.Event.Started ->
                        if (e.label == DynamicPeriods.LABEL_20S) {
                            val title = titleOfLabel[e.label]
                            // Inside a 5min or 15min break that is announced itself, "resume work" 20 s later would be wrong.
                            if (!e.conducted && (!e.again || e.untold) && !e.inRest && title != null && !(e.inLonger && automaticSchedule)) {
                                out += CueCrossing(e.startMillis, CueKind.LookAwayStart, title, e.endMillis)
                            }
                        } else if (!e.again || e.untold) {
                            pose(e.label, e.startMillis)
                        }
                    is BreakMachine.Event.Due -> pose(e.label, e.atMillis)
                    else -> Unit
                }
            }
        }
        // PRD §14: the reminder tags due in the window — announced in the same ordered sweep as the breaks, so a
        // reminder and a screen break crossed by one leap are said in the order they were due.
        out += reminderCueOccurrencesBetween(reminderTags, fromMillis, toMillis)
        for (wd in windDownInstants) {
            if (wd in fromMillis..toMillis) out += CueCrossing(wd, CueKind.WindDown, "", wd)
        }
        // Not a screen break: unaffected by the mode, like the wind-down and the reminders.
        for (n in periodNotices) {
            if (n.atMillis in fromMillis..toMillis) {
                out += CueCrossing(
                    n.atMillis, CueKind.PeriodNotice, n.title, n.periodStartMillis, sourceId = n.id,
                    periodKind = n.kind, periodEndMillis = n.periodEndMillis,
                )
            }
        }
        return out.sortedWith(compareBy({ it.instant }, { it.kind.ordinal }))
    }

    /**
     * User rule 2026-10-15: what a period's notice says under the period's title — when it starts, in how long and at
     * what time: "Starts in 20 min, at 21:40".
     */
    fun periodNoticeMessage(leadMillis: Long, periodStartMillis: Long, tz: TimeZone): String {
        val at = Instant.fromEpochMilliseconds(periodStartMillis).toLocalDateTime(tz)
        val clock = at.hour.toString().padStart(2, '0') + ":" + at.minute.toString().padStart(2, '0')
        return "Starts in " + SearchDomain.lengthText(leadMillis) + ", at " + clock
    }

    /**
     * User rule 2026-10-16 ([PeriodKindStyle.tellsTimeline]): **everything the timeline holds during a period of [kind]
     * over `[startMillis, endMillis)` and right after it**, one line each, in the order they begin — "at 16h11, task A".
     *
     * What is listed is what the calendar places there ([panels], with a repeating one's occurrences over the window and
     * [NEXT_BREAK_SEARCH_MILLIS] past it, [PanelRepeats.expand]): the tasks, the reminder tags still to do and the restrictive periods — never a screen
     * break (the notification is about one, and a 20 s look-away every 20 minutes would drown the list), never a grey
     * inactivity stretch, and never the period itself. A block already running when the period begins is said at the
     * period's start; consecutive blocks of one title are one line. "Right after" is what begins first at or after the
     * period's end (everything beginning at that same instant), looked for that far.
     */
    fun periodTimelineLines(
        panels: List<TaskPanel>,
        kind: String,
        startMillis: Long,
        endMillis: Long,
        tz: TimeZone,
    ): List<String> {
        if (endMillis < startMillis) return emptyList()
        val candidates =
            panels.filter { p ->
                val pKind = p.restrictiveKind
                when {
                    p.screenBreak || p.conductedBreak || pKind in PeriodKinds.BREAK_KINDS -> false
                    pKind == PeriodKinds.INACTIVITY -> false
                    // The period the notification is about, and any period of its kind it is made of.
                    pKind.isNotBlank() && pKind == kind && p.startEpochMillis < endMillis && p.endEpochMillis > startMillis -> false
                    p.chore -> !p.checked
                    else -> p.endEpochMillis > p.startEpochMillis
                }
            }
        val during =
            candidates.filter { p ->
                if (p.chore) p.startEpochMillis in startMillis until endMillis
                else p.startEpochMillis < endMillis && p.endEpochMillis > startMillis
            }
        val afterStart = candidates.filter { it.startEpochMillis >= endMillis }.minOfOrNull { it.startEpochMillis }
        val after = if (afterStart == null) emptyList() else candidates.filter { it.startEpochMillis == afterStart }
        val entries =
            (during + after).distinct()
                .map { maxOf(it.startEpochMillis, startMillis) to it }
                .sortedWith(compareBy({ it.first }, { it.second.endEpochMillis }))
        val lines = ArrayList<String>()
        // Title → where its last line's block ended: a block of the same title beginning there continues that line.
        val endOf = HashMap<String, Long>()
        for ((at, p) in entries) {
            val title = p.title.ifBlank { if (p.isRestrictivePeriod) PeriodKinds.periodTitle(p.restrictiveKind) else "(untitled)" }
            if (endOf[title] == at) {
                endOf[title] = p.endEpochMillis
                continue
            }
            endOf[title] = p.endEpochMillis
            val time = Instant.fromEpochMilliseconds(at).toLocalDateTime(tz)
            lines += "at ${time.hour}h${time.minute.toString().padStart(2, '0')}, $title"
        }
        return lines
    }

    /** [message] followed by [lines], one per line ([periodTimelineLines]); [message] alone when there are none. */
    fun withTimelineLines(message: String, lines: List<String>): String =
        if (lines.isEmpty()) message else (listOf(message) + lines).joinToString("\n")

    /**
     * The kind of the screen break titled [title] among [screenBreaks] ([DynamicPeriods.breakKind] of its role), or
     * null when no break is titled so.
     */
    fun screenBreakKindOf(screenBreaks: List<ScreenBreak>, title: String): String? =
        dynamicPeriodTitles(screenBreaks).entries.firstOrNull { it.value == title }?.key?.let(DynamicPeriods::breakKind)

    /**
     * The timeline a notification about a period of [kind] over `[startMillis, endMillis)` tells — empty unless the
     * account's settings ask it to ([PeriodKindConfig.tellsTimeline]). The engine's one question, for every such cue.
     */
    fun notificationTimelineLines(
        state: SchedulerState,
        kind: String?,
        startMillis: Long,
        endMillis: Long,
        tz: TimeZone,
    ): List<String> =
        if (kind == null || !state.periodKindConfig.tellsTimeline(kind)) emptyList()
        else periodTimelineLines(PanelRepeats.expand(state, startMillis, endMillis + NEXT_BREAK_SEARCH_MILLIS, tz), kind, startMillis, endMillis, tz)

    /**
     * PRD §15: **what the user is free to go on doing when a screen break ENDS** — the stretch the break runs
     * out into, when that stretch is one the break did not begin in.
     *
     * A break the user is told about is a break they have to come back from, so the one thing worth adding to
     * that sentence is that they do not: the break ends inside a period no on-screen work happens in anyway,
     * and it started outside it. Two things can say so and they are the two named cases —
     * [UserPeriod] (a restrictive period the user drew themselves) and [BeforeBed] (§17's wind-down hour).
     */
    enum class ScreenBreakFollowOn {
        /** A restrictive period the user drew — the break runs out into it. */
        UserPeriod,

        /** §17's `before bed` hour ([PeriodKinds.BEFORE_BED]) — the break runs out into the wind-down. */
        BeforeBed,
    }

    /**
     * The [ScreenBreakFollowOn] for a break occupying `[startMillis, endMillis]`, or `null` where there is
     * nothing to add.
     *
     * The rule, exactly: the break's START is covered by no qualifying period and its END is
     * (half-open coverage `start <= t < end`, so a period beginning at the break's own end instant IS the
     * stretch that follows it — the case this exists for). A break wholly inside such a period says nothing:
     * the user was already off the screen when it began.
     *
     * What qualifies is what the calendar already draws as a period the user is away from the screen for —
     * a period the USER drew (never a derived one) and the §17 wind-down hour. The three dynamic periods are
     * excluded because a break is not the freedom that follows a break, and a §17 **sleep window** because the
     * wind-down hour always precedes one: a break reaching a sleep window started inside `before bed` and is
     * already refused by the first clause. Where both qualify at the end instant the user's own period is
     * named first, being the one they asked for.
     */
    fun screenBreakFollowOn(
        panels: List<TaskPanel>,
        startMillis: Long,
        endMillis: Long,
    ): ScreenBreakFollowOn? {
        fun coveringAt(instant: Long): List<ScreenBreakFollowOn> =
            panels.mapNotNull { panel ->
                val kind = followOnKindOf(panel) ?: return@mapNotNull null
                if (instant >= panel.startEpochMillis && instant < panel.endEpochMillis) kind else null
            }
        if (coveringAt(startMillis).isNotEmpty()) return null
        val ending = coveringAt(endMillis)
        return when {
            ScreenBreakFollowOn.UserPeriod in ending -> ScreenBreakFollowOn.UserPeriod
            ScreenBreakFollowOn.BeforeBed in ending -> ScreenBreakFollowOn.BeforeBed
            else -> null
        }
    }

    /** Which side of [screenBreakFollowOn]'s qualifying set this panel is on, or `null` for neither. */
    private fun followOnKindOf(panel: TaskPanel): ScreenBreakFollowOn? = when {
        !panel.isRestrictivePeriod -> null
        // A dynamic period, taken or conducted, is a break — never the stretch a break runs out into.
        panel.screenBreak || panel.conductedBreak -> null
        panel.id.startsWith(BEFORE_BED_PANEL_ID_PREFIX) -> ScreenBreakFollowOn.BeforeBed
        // Derived §17 sleep, and the recorded sessions it materializes, are not what this announces (above).
        panel.sleep -> null
        // Nor is what a rule of the user's lays: it is no period they drew.
        isRuleLaid(panel) -> null
        else -> ScreenBreakFollowOn.UserPeriod
    }

    /**
     * PRD §15: the BODY of a screen break's start notification — the break's [title], plus what the break
     * runs out into where [screenBreakFollowOn] has something to say.
     *
     * One function, so the automatic cue sweep and the manual "Look away now" cannot word one break two ways.
     */
    fun screenBreakStartNotificationMessage(
        panels: List<TaskPanel>,
        title: String,
        startMillis: Long,
        endMillis: Long,
    ): String = when (screenBreakFollowOn(panels, startMillis, endMillis)) {
        ScreenBreakFollowOn.UserPeriod -> "$title — followed by a no screen period"
        ScreenBreakFollowOn.BeforeBed -> "$title — followed by no screen before bed"
        null -> title
    }

    /**
     * **When [title]'s break next begins** at or after [nowMillis], or null within [NEXT_BREAK_SEARCH_MILLIS] — as it is
     * drawn ([screenBreakPanels]), so the calendar, the cues and the pause-cue publication cannot disagree about when a
     * break happens.
     */
    fun nextScreenBreakStartMillis(
        screenBreaks: List<ScreenBreak>,
        title: String,
        nowMillis: Long,
        basePeriods: List<RestrictivePeriod> = emptyList(),
        mode: Int = DynamicPeriods.MODE_AT_SCREEN,
        frozen: FrozenScreenBreaks? = null,
    ): Long? =
        screenBreakPanels(screenBreaks, nowMillis, nowMillis + NEXT_BREAK_SEARCH_MILLIS, basePeriods, mode, frozen)
            .firstOrNull { it.title == title && it.startEpochMillis >= nowMillis }?.startEpochMillis

    /**
     * How far ahead [nextScreenBreakStartMillis] and [poseWindowsBetween] look. A day is far past every bar the
     * requirements state (the longest is two hours).
     */
    const val NEXT_BREAK_SEARCH_MILLIS: Long = 24L * 60L * 60L * 1000L

    /** One placed pose: `[startMillis, endMillis)`, named by its [ScreenBreak.key]. */
    data class PoseWindow(val key: String, val startMillis: Long, val endMillis: Long)

    /**
     * **THE SET OF RULES the scheduler returns for the two
     * poses** — where every 5- and 15-minute break falls over the next [NEXT_BREAK_SEARCH_MILLIS] for a line that takes
     * each break where it falls ([screenBreakPanels]), the pose the line owes right now included, from the line.
     *
     * This is the one query the server's whole copy of the schedule comes out of: the two **dues** are the first window
     * of each kind. A window straddling [nowMillis] is kept; one wholly elapsed is not.
     *
     * The 20 s look-away is excluded ([ScreenBreak.restBreak]): it is never cued by the server.
     */
    fun poseWindowsBetween(
        screenBreaks: List<ScreenBreak>,
        nowMillis: Long,
        basePeriods: List<RestrictivePeriod> = emptyList(),
        mode: Int = DynamicPeriods.MODE_AT_SCREEN,
        frozen: FrozenScreenBreaks? = null,
    ): List<PoseWindow> {
        val keyOfTitle =
            screenBreaks.filter {
                it.restBreak && it.intervalMillis > 0 && it.durationMillis > 0 &&
                    it.title.isNotBlank() && it.key.isNotBlank()
            }.associate { it.title to it.key }
        if (keyOfTitle.isEmpty()) return emptyList()
        val specs = dynamicPeriodSpecs(screenBreaks, basePeriods)
        val titleOfLabel = dynamicPeriodTitles(screenBreaks)
        val around = BreakMachine.aroundOf(basePeriods)
        val machine = breakMachineAt(screenBreaks, frozen, nowMillis, basePeriods, mode, around)
        val placed = BreakMachine.predict(machine, nowMillis + NEXT_BREAK_SEARCH_MILLIS, around, specs)
        return placed
            .mapNotNull { p ->
                val key = titleOfLabel[p.label]?.let { keyOfTitle[it] } ?: return@mapNotNull null
                if (p.endMillis <= nowMillis) return@mapNotNull null
                PoseWindow(key, p.startMillis, p.endMillis)
            }
            .sortedBy { it.startMillis }
    }

    private fun screenBreakPanel(
        index: Int,
        title: String,
        start: Long,
        end: Long,
        dragged: Boolean = false,
        kind: String = PeriodKinds.INACTIVITY,
        byHand: Boolean = false,
    ): TaskPanel =
        TaskPanel(
            id = "side/$index/$start" + (if (byHand) HAND_BREAK_ID_MARK else "") + if (dragged) DRAGGED_BREAK_ID_SUFFIX else "",
            taskId = null,
            title = title,
            startEpochMillis = start,
            endEpochMillis = end,
            pinned = false,
            auto = false,
            screenBreak = true,
            periodKind = kind,
        )

    /** **the restrictive period a screen-break panel is**: of its own kind ([DynamicPeriods.breakKind]) end to end. */
    fun screenBreakPeriod(panel: TaskPanel): RestrictivePeriod =
        RestrictivePeriod(panel.startEpochMillis, panel.endEpochMillis, panel.restrictiveKind, panel.title)

    /**
     * Where the break [band] turns [task] away: all of it, or nowhere ([periodRefuses]: one that needs the eyes, which rest in it, or
     * one given a resilience of `0` to it). The one reading the check at the line, the calendar clip and the record banking all ask.
     */
    fun breakRefusedRanges(band: TaskPanel, task: Task?, config: PeriodKindConfig = PeriodKindConfig.DEFAULT): List<TaskTimeRange> =
        if (band.endEpochMillis > band.startEpochMillis && periodRefuses(task, band.restrictiveKind, config)) listOf(TaskTimeRange(band.startEpochMillis, band.endEpochMillis)) else emptyList()

    /**
     * [state] with every task's recorded work taken out of what [breaks] refuse it ([breakRefusedRanges]) — the same
     * instance when nothing overlaps. The one cut for a break that became a fact after work was banked across it: the
     * look-away the app CONDUCTED, recorded when it ends (`RecordConductedBreak`), and one an older build recorded with
     * the work still through it (healed on decode, 2026-10-03).
     */
    fun withWorkOutOfBreaks(state: SchedulerState, breaks: List<TaskPanel>): SchedulerState {
        if (breaks.isEmpty()) return state
        var changed = false
        val tasks =
            state.tasks.mapValues { (_, task) ->
                if (task.record.isEmpty()) return@mapValues task
                val refused =
                    mergeOccupied(
                        breaks
                            .filter { b -> task.record.any { it.startEpochMillis < b.endEpochMillis && b.startEpochMillis < it.endEpochMillis } }
                            .flatMap { breakRefusedRanges(it, task, state.periodKindConfig) },
                    )
                if (refused.isEmpty()) return@mapValues task
                val cut = subtractRegions(task.record, refused)
                if (cut == task.record) task else task.copy(record = cut).also { changed = true }
            }
        return if (changed) state.copy(tasks = tasks) else state
    }

    /** [breakRefusedRanges] for a banked break, read off its role ([BankedBreak.label]). */
    fun breakRefusedRanges(banked: BankedBreak, task: Task?, config: PeriodKindConfig = PeriodKindConfig.DEFAULT): List<TaskTimeRange> =
        breakRefusedRanges(bankedBreakPanel(banked), task, config)

    /** A banked break as the panel [breakRefusedRanges] reads — its role ([BankedBreak.label]) says its kind. */
    private fun bankedBreakPanel(banked: BankedBreak): TaskPanel =
        TaskPanel("banked", null, banked.label, banked.startMillis, banked.endMillis, screenBreak = true,
            periodKind = DynamicPeriods.breakKind(banked.label))

    /** The role ([DynamicPeriods] label) of the break whose period kind is [kind], or null where it is none of the three. */
    fun breakLabelOfKind(kind: String): String? =
        listOf(DynamicPeriods.LABEL_20S, DynamicPeriods.LABEL_5MIN, DynamicPeriods.LABEL_15MIN)
            .firstOrNull { DynamicPeriods.breakKind(it) == kind }

    /** The panel whose `[start, end)` contains [nowMillis] (the "task to do now"), or null. */
    fun panelAt(panels: List<TaskPanel>, nowMillis: Long): TaskPanel? =
        panels.firstOrNull { it.startEpochMillis <= nowMillis && nowMillis < it.endEpochMillis && !isLaneRun(it) }
            // (what is laid over the plan is not the plan's answer, while it has one)
            ?: panels.firstOrNull { it.startEpochMillis <= nowMillis && nowMillis < it.endEpochMillis }

    /** The panel the line is in, if any. What the devices do changes it in no way (`default constraints and optimization goals.md`). */
    fun currentPanel(state: SchedulerState, nowMillis: Long): TaskPanel? = panelAt(state.panels, nowMillis)

    /**
     * PRD §7 **"Switch task"**: the task the now-line is actually **on** — the panel covering [nowMillis]
     * that stands for real work, or null when there is none.
     *
     * Everything else the calendar draws across the now-line is not a task and so is nothing to switch away
     * from: a screen break, a sleep band, a grey inactivity or a no-screen period (all of which carry no
     * [TaskPanel.taskId] anyway) and a zero-duration §14 reminder tag. Unlike [currentPanel] this is not "the
     * first panel here" but "the task here", so a task panel drawn under one of those overlays is still found.
     * Under a block of a task that has sub-tasks it is the sub-task the plan runs there ([TreeConstraints]).
     */
    fun taskAtNowLine(state: SchedulerState, nowMillis: Long): TaskId? {
        val here = state.panels.filter { isWorkPanel(it) && it.startEpochMillis <= nowMillis && nowMillis < it.endEpochMillis }.sortedBy(::isLaneRun)
        return (here.firstOrNull { p -> p.taskId?.let { isLeafTask(state, it) } == true } ?: here.firstOrNull())?.taskId
    }

    /**
     * PRD §7 / `side-dev/README.md` § *Restrictive Period*: **the kinds of every restrictive period that
     * actually restricts [nowMillis]** — what the timeline is inside right now, read off the panels the
     * calendar draws.
     *
     * The display's own reading of the question `fillSchedule` asks per window: a period is a start, an end
     * and a KIND ([TaskPanel.restrictiveKind] — never the four legacy flags, so a kind with no flag of its
     * own counts too), and everything a task may or may not do there follows from its resilience to those
     * kinds. Bounded by the panel list and asked at ONE instant, so it is cheap enough for a surface that
     * re-asks it whenever the now-line crosses a boundary.
     *
     * **A break the mode keeps out of the chip is not one of them** ([isDraggedScreenBreak],
     * `docs/invariants/screen-breaks.md`) — the same drop `fillSchedule` makes when it builds its
     * `restrictions`, and for the same reason: it is right after the chip at every position of the chip, so no instant
     * of the timeline is ever inside it. It is drawn and it still says a break is owed; it is no restriction on the
     * task running now. Asked without the drop, the §7 picker painted every task red: the panel is materialized as
     * `[t_p + 1, t_p + d + 1)` at the instant of the fill, and the line then sweeps into it before the next re-plan.
     */
    fun restrictiveKindsAt(state: SchedulerState, nowMillis: Long): Set<String> =
        state.panels.asSequence()
            .filter { it.startEpochMillis <= nowMillis && nowMillis < it.endEpochMillis }
            // (nor what the rules put with a run: where that run is not, neither is it)
            .filterNot { isDraggedScreenBreak(it) || isBroughtByRules(it) }
            .map { it.restrictiveKind }
            .filter { it.isNotEmpty() }
            .toSet()

    /**
     * The restrictive periods on the calendar, as [restrictiveKindsAt] reads them (a dragged screen break is not one a
     * question about the timeline is struck in) — what a quota's pace is weighted by
     * ([QuotaDomain.profile]). A scan of the panels: asked when they change, never per tick.
     */
    fun restrictivePeriods(state: SchedulerState): List<TaskPanel> =
        state.panels.filter { it.isRestrictivePeriod && !isDraggedScreenBreak(it) }

    /**
     * **The restrictive periods over `[fromMillis, toMillis)` a quota's pace is weighted by** — the whole of one of
     * its loops, the part already lived as much as the part to come ([QuotaDomain.profile]).
     *
     * Not [restrictivePeriods] alone: the panels hold the §17 sleep windows and wind-down hours only as the last fill
     * laid them, from the now-line on. Read off them, a loop's PAST had no night in it — it was counted at full rate
     * while the future had its nights taken out, so a quota five days into a week read 82 % elapsed where 71 % of its
     * waking time had gone (anomaly 2026-10-04: "claude limit" at 64.5 % of its second renewal instead of 43 %).
     *
     * So the nights and the wind-down hours are PROJECTED from the sleep schedule over the whole span
     * ([sleepPanels], [beforeBedPanels]) — the same on both sides of the line — and the fill's own copies are left
     * out. Everything else is the periods the user placed, their repeats expanded over the span
     * ([PanelRepeats.expand]).
     *
     * **The three screen breaks are NOT in it.** The panels hold them the way they hold the nights: the ones the
     * scheduler expects AHEAD of the line (and the few the app conducted behind it), so they too took time out of the
     * future alone — five hours of it on the same account, 7 points of the percentage. Where a break falls is not
     * known until it is taken, so there is nothing to project over a loop; a pace is measured against what is known
     * on both sides of the line or not at all. A period of a break's KIND that the user draws is theirs, and counts.
     * What a rule of the user's laid ([isRuleLaid]) is not in it either, for the same reason: it is known as far as the plan.
     * A scan, asked when the state or the loop changes, never per tick.
     */
    fun quotaPeriods(state: SchedulerState, fromMillis: Long, toMillis: Long, timeZone: TimeZone): List<TaskPanel> {
        if (toMillis <= fromMillis) return emptyList()
        val scheduled = setOf(PeriodKinds.SLEEP, PeriodKinds.BEFORE_BED)
        val held = PanelRepeats.expand(state, fromMillis, toMillis, timeZone).filter { panel ->
            panel.isRestrictivePeriod && !isDraggedScreenBreak(panel) && !isRuleLaid(panel) &&
                panel.startEpochMillis < toMillis && panel.endEpochMillis > fromMillis &&
                // A night or a wind-down hour the fill laid is the projection's, and a break the machine placed is
                // nobody's to count; one the user drew is their own.
                // (A look-away the app CONDUCTED is a record, kept behind the line only: one-sided too.)
                !panel.conductedBreak &&
                (isUserPlaced(panel) || PanelRepeats.isOccurrence(panel) || (panel.restrictiveKind !in scheduled && !panel.screenBreak))
        }
        return held + sleepPanels(state.sleep, fromMillis, toMillis, timeZone) + beforeBedPanels(state, fromMillis, toMillis, timeZone)
    }

    /**
     * A task's **resilience multiplier** inside [kinds] — `1` where nothing restricts it, `0` where it is
     * forbidden, and a fraction where its share is merely scaled. [PeriodKinds.multiplier] is the whole of
     * it — a kind the user's rules put the task in, or with it, aside ([UserRules.periodsOfTasks]); this overload
     * exists only so a caller asking it of many tasks reads the kinds once.
     */
    fun taskResilienceIn(state: SchedulerState, taskId: TaskId, kinds: Set<String>): Double {
        if (kinds.isEmpty()) return 1.0
        val with = UserRules.periodsOfTasks(state).whole[taskId]
        return PeriodKinds.multiplier(state.tasks[taskId]?.resilience.orEmpty(), if (with == null) kinds else kinds - with, taskId)
    }

    /**
     * A task's resilience multiplier **at the now-line** — [taskResilienceIn] over [restrictiveKindsAt].
     *
     * This is exactly the multiplier the score reads there ([ScoreModel]'s `μ_i`), which is
     * why the §7 task picker can colour its rows with it: a `0` row is a task the plan cannot place at this
     * instant however it is asked, and a fractional one is a task whose share is being scaled down while the
     * period lasts.
     */
    fun taskResilienceAt(state: SchedulerState, taskId: TaskId, nowMillis: Long): Double =
        taskResilienceIn(state, taskId, restrictiveKindsAt(state, nowMillis))

    /**
     * Whether [panel] stands for **real work on a task** — the one reading of that question.
     *
     * Everything else the calendar draws is not a task: a §14 reminder tag, and every **restrictive period**
     * — a screen break, a sleep band, a wind-down hour, a grey or no-screen period, one of a kind the account
     * defined (none of which carry a [TaskPanel.taskId] anyway). Asked through [TaskPanel.isRestrictivePeriod],
     * the single reading of a panel's kind, rather than through the four legacy flags: spelling those out said
     * the same thing for the four kinds that have one and nothing at all for a kind that has not. Both
     * questions the now-line asks about tasks go through it — what it is on right now ([taskAtNowLine]) and
     * what it was on before ([taskPickerEntries]) — so the two can never disagree about what counts.
     */
    private fun isWorkPanel(panel: TaskPanel): Boolean =
        panel.taskId != null && !panel.chore && !panel.isRestrictivePeriod

    /**
     * PRD §7 **"Switch task"**: [switch] if the refusal it records is still **outstanding** at [nowMillis],
     * else null — the value [fillSchedule] hands the search as `refusedFirst`, so the refused task is not the
     * one that starts here.
     *
     * A refusal is outstanding until some **other** task has actually been served past the instant it was made.
     * That is what granting it means, and reading it off [past] (the same recorded history the frozen past
     * is replayed from) is what keeps docs/invariants/scheduler.md's resume contract: a chain of re-plans over the refusal reaches
     * the same schedule as one long plan, because each of them asks the history the same question rather than
     * carrying a flag the next one cannot reconstruct. A marker stamped in the future (a peer's clock ahead of
     * ours) is not yet live.
     */
    internal fun liveForcedSwitchTask(
        switch: ForcedTaskSwitch?,
        past: List<PlanBlock>,
        nowMillis: Long,
    ): TaskId? {
        if (switch == null || switch.atMillis > nowMillis) return null
        val granted = past.any { it.taskId != null && it.taskId != switch.taskId && it.endMillis > switch.atMillis }
        return if (granted) null else switch.taskId
    }

    /**
     * PRD §13 **"start this task now"**: [start] if the request it records is still **outstanding** at
     * [nowMillis], else null — the task [fillSchedule] puts in the first slot it places.
     *
     * The liveness rule is [liveForcedSwitchTask]'s, unchanged: a marker is outstanding until some **other**
     * task has actually been served past the instant it was made. For a refusal that means "the plan started
     * something else, as asked"; for a request it means "the plan has moved on from the task I asked for" —
     * the same event ends both. While the named task is still the one running since [ForcedTaskStart.atMillis]
     * the request is unanswered, so a re-plan in between (a rule change, the hourly staleness refresh) keeps
     * the user on it instead of quietly picking somebody else. Reading it off [past] — the same recorded
     * history the frozen past is replayed from — is what keeps docs/invariants/scheduler.md's resume contract. A marker stamped
     * in the future (a peer's clock ahead of ours) is not yet live.
     */
    internal fun liveForcedStartTask(
        start: ForcedTaskStart?,
        past: List<PlanBlock>,
        nowMillis: Long,
    ): TaskId? {
        if (start == null || start.atMillis > nowMillis) return null
        val answered = past.any { it.taskId != null && it.taskId != start.taskId && it.endMillis > start.atMillis }
        return if (answered) null else start.taskId
    }

    // ----- PRD §7 the task picker -------------------------------------------------------------

    /**
     * One row of the PRD §7 **task picker** — the menu the "Choose the task to do now" chord opens at the
     * pointer ([org.example.project.scheduler.platform.GlobalShortcut.PickTask]).
     *
     * [label] is the row's own [changeTaskMenuLabel] — the task's shortest path in the tree, as every other
     * identity menu in the app labels a task, because two tasks may share a title and the user is choosing
     * between them by sight. [lastTouchedMillis] is the instant the now-line was last **on** this task, or
     * null for a task it has never been on; the list is sorted by it and the UI prints it.
     */
    data class TaskPickEntry(
        val taskId: TaskId,
        val label: String,
        val lastTouchedMillis: Long?,
    )

    /**
     * PRD §7 the task picker's list: every task the plan can be made to start
     * ([org.example.project.scheduler.state.SchedulerIntent.ForceTaskStart]), **most recently touched by the now-line first**.
     *
     * "Touched by the now-line" is read off the recorded past and nothing else — the task panels that stand
     * for real work ([isWorkPanel]) and the records banked from them — so a row's rank is a fact about what
     * the user has actually been doing, never about the plan's intentions ahead of the line. A panel
     * straddling the line counts at the line, not at its end: the future half has not happened.
     *
     * **The task the now-line is on right now is left out.** The list is what to switch *to*; leaving it in
     * would put it first (it is being touched at this very instant) and make Enter straight after the chord
     * re-ask for the task the user is trying to leave. With it gone the first row is the task worked before
     * this one, so chord-then-Enter means "back to what I was doing".
     *
     * Tasks the now-line has never been on are kept, after the touched ones, in the identity menus' own
     * order ([taskIdMenuSort]: shortest path first) — a task that has never run is exactly the one a user
     * may want to start, and the search field below the list is a *second* way to find one, not the only
     * one.
     *
     * O(records + panels + tasks), and asked **on a press** rather than on a tick — nothing here is on the
     * display hot path (`docs/invariants/display-hot-path.md`); the result is remembered for as long as the
     * menu stands.
     */
    fun taskPickerEntries(state: SchedulerState, nowMillis: Long): List<TaskPickEntry> {
        val current = taskAtNowLine(state, nowMillis)
        val eligible = schedulableLeaves(state).filterTo(HashSet()) { it != current }
        if (eligible.isEmpty()) return emptyList()

        val lastTouched = HashMap<TaskId, Long>(eligible.size)
        fun touch(taskId: TaskId, startMillis: Long, endMillis: Long) {
            if (taskId !in eligible || startMillis >= nowMillis) return
            val at = minOf(endMillis, nowMillis)
            val best = lastTouched[taskId]
            if (best == null || at > best) lastTouched[taskId] = at
        }
        // The two halves [pastPeriodsForTask] reads, in one pass over each: a task's banked records, and the
        // panels the schedule laid down (which is where a period the user is in the MIDDLE of comes from).
        for ((taskId, task) in state.tasks) {
            if (taskId !in eligible) continue
            for (record in task.record) touch(taskId, record.startEpochMillis, record.endEpochMillis)
        }
        for (panel in state.panels) {
            val taskId = panel.taskId ?: continue
            if (isWorkPanel(panel)) touch(taskId, panel.startEpochMillis, panel.endEpochMillis)
        }

        val paths = shortestTaskTreePaths(state)
        val neverTouchedOrder = eligible.sortedWith(taskIdMenuSort(state, paths))
        val rank = neverTouchedOrder.withIndex().associate { (index, taskId) -> taskId to index }
        return neverTouchedOrder
            .sortedWith(
                // Touched before untouched; then the later instant first; then the identity menus' order,
                // which is what keeps the untouched tail (and any two tasks last touched in the same
                // millisecond) in a stable, explicable order rather than the hash map's.
                compareBy<TaskId> { if (lastTouched.containsKey(it)) 0 else 1 }
                    .thenByDescending { lastTouched[it] ?: Long.MIN_VALUE }
                    .thenBy { rank[it] ?: 0 },
            )
            .map { taskId ->
                TaskPickEntry(
                    taskId = taskId,
                    label = changeTaskMenuLabel(state, taskId, paths),
                    lastTouchedMillis = lastTouched[taskId],
                )
            }
    }

    /**
     * PRD §7 the task picker's **id menu** — the "Tasks" rows under its search field: the placeable tasks
     * whose title IS what is typed, exactly as a cell's Change Task menu reads an exact title match
     * ([matchingUserTaskIds]), labelled and ordered the same way.
     *
     * There is deliberately **no "New task" row**, for the reason a weight table's optional row has none: a
     * brand-new task has no cell and no place in the tree, so nothing could be started — the picker names a
     * task that exists, or it names nothing.
     */
    fun taskPickerIdentityRows(state: SchedulerState, draftText: String): List<ChangeTaskMenuEntry> {
        val paths = shortestTaskTreePaths(state)
        return matchingUserTaskIds(state, draftText.trim(), paths)
            .filter { isPlaceableTask(state, it) }
            .map { ChangeTaskMenuEntry(taskId = it, label = changeTaskMenuLabel(state, it, paths)) }
    }

    /**
     * PRD §7 the task picker: **what Enter takes**, and the one place that rule is written.
     *
     * Two states, because the menu has two ways of naming a task and only one Enter:
     *  - the search field **empty** — the highlighted row of the list, which starts on the first row, so the
     *    chord followed by Enter is "back to the task I was on before this one";
     *  - the field **holding text** — the task that text NAMES, which is the first row of the field's own id
     *    menu ([taskPickerIdentityRows]): the same row the user can see, so Enter and a click agree. Text
     *    naming no task commits nothing (a title *suggestion* only fills the field, here as everywhere
     *    else — picking one is not choosing a task).
     */
    fun taskPickerCommit(
        state: SchedulerState,
        entries: List<TaskPickEntry>,
        draftText: String,
        highlighted: Int,
    ): TaskId? =
        if (draftText.isBlank()) {
            entries.getOrNull(highlighted)?.taskId
        } else {
            taskPickerIdentityRows(state, draftText).firstOrNull()?.taskId
        }

    // ----- §13 Schedule Unit ------------------------------------------------------------------

    /** PRD §13: total spanning time (minutes) of a schedule unit's entries. */
    fun scheduleUnitSumMinutes(entries: List<ScheduleUnitEntry>): Int =
        entries.sumOf { it.spanMinutes }

    /**
     * PRD §13 "Save button is not clickable" rule: the edit window may be saved only when the sum of
     * the schedule unit's spanning times does **not exceed** the task's minimum time. An empty unit
     * (the user cleared every step) is always saveable — it simply removes the schedule unit.
     */
    fun canSaveScheduleUnit(entries: List<ScheduleUnitEntry>, minimumMinutes: Int): Boolean =
        scheduleUnitSumMinutes(entries) <= minimumMinutes

    /**
     * PRD §13 Notification: the deadline of each schedule unit element, as `(title, deadlineEpochMillis)`
     * pairs. Walking the entries in order, each deadline is [startMillis] plus the running sum of this
     * entry's span and every preceding one (so the last entry's deadline is the task's end if the spans
     * fill the slot). Empty when the task has no schedule unit.
     */
    fun scheduleUnitDeadlines(
        entries: List<ScheduleUnitEntry>,
        startMillis: Long,
    ): List<Pair<String, Long>> {
        var cursor = startMillis
        return entries.map { entry ->
            cursor += entry.spanMinutes.toLong() * 60_000L
            entry.title to cursor
        }
    }

    /**
     * PRD §11/§13 Notification body for "the task to do now". Names the [taskId] (its title) and, when
     * the task carries a schedule unit (PRD §13), appends each element's deadline computed from
     * [startMillis] via [formatDeadline]. Returns null when the task is missing or blank-titled (nothing
     * worth notifying about). [formatDeadline] turns an epoch-millis deadline into a human label.
     */
    fun taskSwitchNotificationMessage(
        state: SchedulerState,
        taskId: TaskId,
        startMillis: Long,
        formatDeadline: (Long) -> String,
    ): String? {
        val title = state.tasks[taskId]?.title?.takeIf { it.isNotBlank() } ?: return null
        // Where the task sits: its shortest path below the tree's root (a top-level task has none), whole — user rule
        // 2026-11-04, no text of the app is cut by "…" (its start was dropped behind one when it ran long).
        val path =
            SearchDomain.shortestPathsInAnyTree(state)[taskId]?.drop(1)?.takeIf { it.isNotEmpty() }
                ?.let(SearchDomain::pathLabel)
        val head = if (path == null) title else "$title\n$path"
        val unit = state.tasks[taskId]?.scheduleUnit.orEmpty()
        if (unit.isEmpty()) return head
        val lines =
            scheduleUnitDeadlines(unit, startMillis).joinToString("\n") { (stepTitle, deadline) ->
                "• $stepTitle — ${formatDeadline(deadline)}"
            }
        return "$head\n$lines"
    }

    /**
     * PRD §9 "the first point in time there is no scheduled task": walking forward from [nowMillis]
     * over the contiguous chain of [panels] that cover it, the first instant left uncovered. With only
     * the kept (fixed) panels this is where the auto fill must resume — past a pinned/chore panel that
     * currently covers `now`.
     */
    fun firstFreeMoment(panels: List<TaskPanel>, nowMillis: Long): Long {
        var cursor = nowMillis
        while (true) {
            val covering = panelAt(panels, cursor) ?: break
            if (covering.endEpochMillis <= cursor) break // guard against a zero/negative-length panel
            cursor = covering.endEpochMillis
        }
        return cursor
    }

    /**
     * **Where what the script in force places ends**, from [nowMillis] on: [firstFreeMoment] over its plan, and over what
     * the user left empty in it ([GeneratedScript.leftEmpty]) — time the plan has decided, which an extension keeps as it is.
     * A block of a task that has sub-tasks is no plan: one of them is still to be planned in it ([TreeConstraints]).
     */
    fun planFrontMillis(state: SchedulerState, nowMillis: Long): Long {
        val panels = panelsWithABlock(state, state.panels)
        var cursor = firstFreeMoment(panels, nowMillis)
        while (true) {
            val empty = state.script.leftEmpty.firstOrNull { it.startEpochMillis <= cursor && cursor < it.endEpochMillis } ?: return cursor
            cursor = firstFreeMoment(panels, empty.endEpochMillis)
        }
    }

    /**
     * docs/invariants/persistence.md reconstructibility rule: true for a panel [fillSchedule] **regenerates** deterministically
     * from `now` + the tree + the sleep/screen-break config — the screen-break, sleep-obstacle and §17
     * wind-down ("before bed") panels and the
     * non-pinned auto-fill panels. These carry no authoritative user state, so a re-derive that only moves
     * them is not a syncable change. Pinned panels (user-fixed) and reminder tags (`chore`, which carry the
     * authoritative `checked` state) are NOT regenerated and so are never treated as derived. Mirrors the
     * `kept` filter in [fillSchedule] (screenBreak / derived sleep / `before-bed/{day}` always cut; everything
     * else kept when fixed or a reminder). Used by
     * [org.example.project.scheduler.persistence.SchedulerStateCodec.syncFingerprint] to
     * exclude derived panels from the sync fingerprint, so an engine-tick reschedule that only re-derives
     * them neither marks state dirty nor pushes ("known deviation" fix).
     */
    fun isRegeneratedPanel(panel: TaskPanel): Boolean =
        panel.screenBreak || panel.sleep || panel.id.startsWith(BEFORE_BED_PANEL_ID_PREFIX) || isRuleLaid(panel) ||
            // A repeating panel's later occurrences are derived from it wherever they are asked for.
            PanelRepeats.isOccurrence(panel) ||
            (panel.auto && !panel.pinned && !panel.chore)

    /**
     * PRD §8: **the panel the USER put there** — the one question the blue outline and the pin box on the
     * calendar answer, and the one reading of it.
     *
     * It is the complement of the two things the app lays down itself, so it is written as that complement
     * rather than as a list of what qualifies: a panel is the user's exactly when it is neither
     * scheduler-generated ([isRegeneratedPanel] — the auto fill's picks and the three period families a fill
     * re-lays wholesale: the screen breaks, the derived sleep windows and the §17 wind-down hours) nor a §14
     * reminder tag ([TaskPanel.chore], which carries its own check box and is drawn as a tag, not a panel).
     * Everything left is something the user placed: a task panel added from the menu, a scheduler panel the
     * user has since dragged or resized, and every restrictive period drawn by hand.
     *
     * It says **who placed it**, never whether the scheduler is bound by it — that is [isSchedulerFixed] for
     * a task panel and the period's own kind for a period.
     */
    fun isUserPlaced(panel: TaskPanel): Boolean =
        !panel.auto && !panel.chore && !isRegeneratedPanel(panel)

    /**
     * **An element the user added** (`scheduler requirements.md` R78: *"never … remove elements added by the user"*;
     * R96: *"edits from the user … win over what is on the line"*): a panel the user placed ([isUserPlaced]) or an
     * occurrence of one the user set repeating ([PanelRepeats.isOccurrence]) — the repeat is the user's edit, each
     * occurrence an element it adds. What the rules give way to and never choose a break inside ([breakRefusals],
     * [placedRefusing]); [isUserPlaced] stays the outline's and the pin box's question.
     */
    fun isUsersEdit(panel: TaskPanel): Boolean =
        isPinnedByUser(panel) &&
            (isUserPlaced(panel) || (PanelRepeats.isOccurrence(panel) && !panel.auto && !panel.chore && !panel.screenBreak && !panel.sleep))

    /** **A task's block the user put on the line**: one they placed ([isUserPlaced]), or an occurrence of one they set repeating. */
    fun isPlacedTask(panel: TaskPanel): Boolean =
        panel.taskId != null && !panel.isRestrictivePeriod && (isUserPlaced(panel) || PanelRepeats.isOccurrence(panel))

    /**
     * The pin box checked (`calendar requirements.md`: a block the user unpins is no longer outlined in blue and the
     * generated script can remove it): a task panel's [TaskPanel.pinned], its existence pin; a period's
     * [TaskPanel.periodUnpinned], the only pin a period carries.
     */
    fun isPinnedByUser(panel: TaskPanel): Boolean = if (panel.isRestrictivePeriod) !panel.periodUnpinned else panel.pinned

    /** The pins a panel SHOWS and an edit starts from: a period's existence pin is [isPinnedByUser]'s. */
    fun pinsOf(panel: TaskPanel): PanelPins =
        if (panel.isRestrictivePeriod) panel.pins.copy(existence = isPinnedByUser(panel)) else panel.pins

    /**
     * **A period the generated script may remove** (`calendar requirements.md`): one the user placed and then
     * unpinned. The fill cuts it ahead of the line like an unpinned task block ([fillSchedule]); every other period
     * is kept, whatever its kind.
     */
    fun isUnpinnedUsersPeriod(panel: TaskPanel): Boolean =
        panel.isRestrictivePeriod && panel.periodUnpinned && isUserPlaced(panel)

    /**
     * PRD §8: **what a block's outline says — WHERE THE USER SAID IT.** The one reading behind every outline
     * the calendar draws, so the drawing cannot answer it differently from a test.
     *
     * The user's own statement of the rule, and it is a rule about **which surface** the thing was stated on
     * rather than about who benefits from it: *"things placed by rules defined in windows accessible via the
     * left side menu of the app (Sleep schedule, Alarm) are outlined in ORANGE; the ones that are placed or
     * moved through a right-click menu in the calendar are outlined in BLUE."* Both surfaces are the user's
     * hand, which is why "who placed it" could not tell them apart — and reading it as "the user's" is what
     * put every daily alarm in blue.
     */
    enum class PanelOutline {
        /**
         * Nothing placed it: the §9 fill's own task panels, and the DERIVED bands (a past "Inactivity"
         * stretch, a layer region). A derived Inactivity band is drawn as **nothing but its title** — there
         * is no hand to name and nothing was stated, so there is nothing to outline.
         */
        None,

        /**
         * Stated **on the calendar**: added from its right-click menu, or an existing block the user has
         * since dragged or resized there ([isUserPlaced]) — plus the §14 reminder tag, which is added the
         * same way ([reminderTagOutline]). Drawn BLUE.
         */
        User,

        /**
         * Stated as a rule the app then applies wherever it falls: in a **window off the left menu**, the
         * §17 sleep schedule's windows and the wind-down hours it implies, and the §18 Alarms window's
         * alarms and timers ([ringOutline]); or as a block that repeats, whose later occurrences are
         * ([PanelRepeats]; user rule 2026-10-02: *"outlined in orange means it is created from an automatic pattern defined by
         * the user"*). Drawn ORANGE.
         */
        Pattern,

        /**
         * One of the three DYNAMIC restrictive periods (`side-dev/README.md` § *3 Dynamic Restrictive
         * Period*) — the 20 s look-away and the two rest poses the rules place ([TaskPanel.screenBreak]). A
         * look-away the user pressed for ([TaskPanel.conductedBreak]) is their edit, [User]. Drawn GREY.
         */
        Dynamic,
    }

    /**
     * PRD §8: **the outline [panel] wears**, asked once.
     *
     * **Three ways a period gets onto the timeline, and the colour names which one.** The DYNAMIC periods are
     * asked for first because they are the one family that is neither the user's hand nor a standing rule:
     * the recurrence bars place them against the timeline itself, and a break the app CONDUCTED is one of the
     * three that really happened — it is `auto = false` and so would otherwise read as something the user
     * drew. After that the two remaining answers are complements: a block the USER placed is blue whatever it
     * is (a task panel, a period of any kind), an occurrence of one they set repeating is orange, and what is left over is orange
     * exactly when it is a restrictive period — because the only periods the app lays by itself are the ones a rule stated in a window puts
     * there (the §17 sleep windows and the wind-down hours measured back from them; what the user's own rules place,
     * [isRuleLaid]). So there is no list of
     * families to keep in step with [isRegeneratedPanel]: add a fill-laid period family tomorrow and it is
     * orange for the same reason these are.
     *
     * A derived band ([derivedInactivityBands], a layer region) has no panel behind it to ask about, and that
     * is the same answer by the same route: nobody placed it, so it carries no outline — an "Inactivity"
     * stretch the past left uncovered is drawn as its title and nothing else.
     *
     * The two families that are neither a panel nor derived have their own answers beside this one, and for
     * the same reason a derived band has none — there is no [TaskPanel] to read: [ringOutline] for a §18
     * alarm/timer ring (orange, a rule off the left menu) and [reminderTagOutline] for a §14 tag (blue,
     * added from the calendar's own menu).
     */
    fun panelOutline(panel: TaskPanel): PanelOutline = when {
        isHandPlacedScreenBreak(panel) -> PanelOutline.User
        // "Look away now" is the user's edit (`calendar requirements.md`: *"When a user edits an interval of an element,
        // it becomes outlined in blue"*): the press adds a "20s break" on [press, press + 20 s], which nothing but the
        // user may place there (R73). Unpinned, it is no longer blue, like any block of the user's.
        panel.conductedBreak -> if (isPinnedByUser(panel)) PanelOutline.User else PanelOutline.None
        panel.screenBreak -> PanelOutline.Dynamic
        // What the hole rule laid where a dragged block had stood is nobody's statement: no outline (anomaly
        // 2026-10-10, *"an 'Inactivity' blue outlined block filling the vacated time interval"*).
        panel.tmFill -> PanelOutline.None
        // `calendar requirements.md`: *"If the user unpins a block outlined in blue, it is not outlined in blue anymore
        // and the generated script can remove it."*
        // (what a mode of theirs laid is a pattern's, not an edit by hand)
        ModesOverBlocks.isLaid(panel) -> PanelOutline.Pattern
        isUserPlaced(panel) -> if (isPinnedByUser(panel)) PanelOutline.User else PanelOutline.None
        PanelRepeats.isOccurrence(panel) -> if (isPinnedByUser(panel)) PanelOutline.Pattern else PanelOutline.None
        panel.isRestrictivePeriod -> PanelOutline.Pattern
        else -> PanelOutline.None
    }

    /**
     * **A period the USER stated** — on the calendar (blue, [PanelOutline.User]) or as a rule in a window off the left
     * menu (orange, [PanelOutline.Pattern]: the §17 sleep windows and wind-down hours, a repeating period's
     * occurrences) — as opposed to one the app placed by itself (the dynamic breaks, grey). These are the periods a
     * combination rule's "then … or …" fires from (`PeriodKindConfig.closeRegions`' `manual`): the user's rule was
     * *"when the user manually adds the period in the calendar"*, and a sleep window is the user's period too. What their
     * element rules put on the line is not: it is there as long as what asks for it is, and gives way to their edits.
     */
    fun isUserStated(panel: TaskPanel): Boolean =
        !isRuleLaid(panel) && when (panelOutline(panel)) {
            PanelOutline.User, PanelOutline.Pattern -> true
            PanelOutline.Dynamic, PanelOutline.None -> false
        }

    /**
     * PRD §8/§18: **the outline an alarm's or a timer's ring wears — ORANGE**, the same as a §17 sleep
     * window's, and for the identical reason: it is a rule the user stated in a window off the LEFT MENU,
     * which the app then applies wherever the rule falls. A daily alarm rings on days the user never
     * looked at, exactly as the sleep schedule lays a window on every one of them.
     *
     * It is asked here rather than at the drawing site because a ring has no [TaskPanel] behind it for
     * [panelOutline] to read — it is an INSTANT, drawn as a fixed-height marker — and that absence is what
     * made it the easy one to get wrong: on 2026-09-12 the ring was given the blue border under "the whole
     * added period/panel/reminder/alarm must be outlined in blue", read as *the user added it*. Every daily
     * alarm then drew as something placed on the calendar, which is the one thing an alarm can never be:
     * **the calendar's own menu cannot add an alarm or a timer at all** — it only EDITS one, by opening the
     * §18 window that owns it.
     *
     * The one blue case (user rule 2026-10-02): *"outlined in blue means this is an isolated block that got
     * edited by the user […] outlined in orange means it is created from an automatic pattern defined by the
     * user."* So a ring is blue when it is [isolated] — the ONE ring the user dragged on the calendar, which
     * left its rule for a row of its own (`AlarmEntry.onlyOnEpochDay`), or a timer's ring moved there
     * (`TimerEntry.calendarPlaced`; a timer rings once by nature).
     */
    fun ringOutline(isolated: Boolean = false): PanelOutline =
        if (isolated) PanelOutline.User else PanelOutline.Pattern

    /**
     * PRD §8/§14: **the outline a reminder tag wears — BLUE.** A reminder is added from the calendar's own
     * right-click menu ("add…" → reminder) and edited from its "edit…" chooser, so it is on the calendar
     * side of the rule, unlike the ring beside it.
     *
     * Its own answer for the same reason as [ringOutline]'s — a tag is a chip at an instant with its own
     * check box, not a panel, so [isUserPlaced] deliberately excludes it ([TaskPanel.chore]) and
     * [panelOutline] would say [PanelOutline.None]. The case that makes the outline load-bearing rather
     * than decorative is a **checked** tag: its fill goes muted, and the border is then the only thing left
     * saying whose it is.
     */
    fun reminderTagOutline(): PanelOutline = PanelOutline.User

    /**
     * PRD §8: the pins a block carries once the user has **put it where it is** — dragged it or dragged one
     * of its edges on the grid.
     *
     * Placing a block by hand IS the existence pin. The gesture says *this occurrence, here*, and a panel the
     * scheduler is still free to wipe cannot say that: dragging one of the fill's own panels used to hand the
     * reducer the panel's own (empty) pins, so the panel became user-authored and unpinned — which is
     * precisely the shape [fillSchedule] deletes, and the next re-plan silently undid the drag. The pin the
     * gesture sets is the same one the edit window's first switch holds, and the window is where the user says
     * otherwise; the calendar's own pin box is the third way to the same field.
     *
     * The other three pins are left exactly as they were: a drag is a statement about existence, not about
     * whether the position, the span or a distance is fixed from now on.
     */
    fun pinsAfterHandPlacement(pins: PanelPins): PanelPins =
        if (pins.existence) pins else pins.copy(existence = true)

    /**
     * `docs/scheduler/calendar requirements.md`: *"When a user edits an interval of an element, it becomes outlined in
     * blue"* — **the pins an edit of a block leaves it with**, out of the pins it had ([before]) and the ones the edit
     * states ([asked]): its existence pin on, whatever else is edited (its task, its repetition, another pin, a bound),
     * unless the existence pin is itself what the edit switches — *"If the user unpins a block outlined in blue, it is not
     * outlined in blue anymore"*. The one reading of it for every edit that is not a hand placement
     * ([pinsAfterHandPlacement]).
     */
    fun pinsAfterEdit(before: PanelPins, asked: PanelPins): PanelPins =
        if (asked.existence != before.existence) asked else asked.copy(existence = true)

    /**
     * PRD §9 Scheduling: regenerate the auto schedule — **the continuation with the best score**
     * (`docs/scheduler_score.md`), or as close to it as the budget allows.
     * Every **non-pinned** panel in the window `[now, horizonMillis]` is cut and replaced; the only panels
     * kept are the **fixed** ones (pinned + chore, [isSchedulerFixed]), any panel entirely **outside** the
     * window — already past (`end ≤ now`) or starting beyond the horizon — and, when this call is an
     * *extension* rather than a re-plan, the auto head already materialized ([keepExistingUntilMillis]).
     * On a full re-plan, cutting the in-progress non-pinned panel too means the current task is re-derived
     * from `now` each run, so a task added to the tree always reschedules immediately (no kept block can
     * swallow the window); the fill is deterministic, so a refill at the same instant reproduces the same
     * panels (the §9 no-op short-circuit still fires) and re-picks the same current task (notification
     * continuity, §11).
     *
     * ### This function is a *driver*, not a second copy of the rules
     * Every scheduling decision — which task, for how long — is the score's ([ScoreModel]) and its search's
     * ([ScheduleOptimizer], [ScheduleImprover]), reached through [ScheduleFill]. What this function adds is the
     * mapping from OmniApp's world onto the score's inputs, and the materialization of concrete [TaskPanel]s:
     * - **pre-placed tasks** = the user's pinned/manual panels, past and future;
     * - **the frozen past** = the already-served records and past panels (plus, on an extension, the kept head of
     *   the plan), replayed on the schedulable clock to give every task's lag and the run in progress at the line;
     * - **restrictive periods** = every panel that names a kind ([TaskPanel.restrictiveKind]), the §15 screen
     *   breaks included. A period is a start, an end and a **kind**, and who may run inside it is each task's
     *   **resilience** to that kind — a multiplier in `[0, 1]` on its priority percentage, `0` forbidding it
     *   outright ([PeriodKinds]). Overlapping periods multiply, so the strictest still forbids. A stretch nobody
     *   may run in is not on the score's schedulable clock at all, so it neither separates a panel nor creates any
     *   compensation — which is why a look-away, recurring every 20 minutes forever, does not distort the plan.
     *
     * A fixed block owned by another task and a period that bans a task are the *same* deprivation: the task kept
     * out gets a raised target share on both sides of it, decaying exponentially with the schedulable distance and
     * bounded whatever the length of the exclusion — a 17-hour block of A buys B a bounded compensation, not 17
     * hours of catch-up.
     *
     * PRD §15 Screen breaks: [SchedulerState.screenBreaks] are materialized as obstacle panels
     * ([screenBreakPanels]) and woven into the window as periods. They behave like a pinned obstacle with one
     * difference: when a task chunk meets a screen break, the chunk is **split** around it and the task
     * **resumes after** with its remaining work, so its minimum is never charged for the screen-break time (a
     * 45-min task crossing a 5-min screen break occupies a 50-min wall-clock span). A pinned obstacle, by
     * contrast, truncates the chunk (the minimum is cut). Screen-break panels regenerate every fill.
     *
     * PRD §9 merge: two consecutive auto panels of the same task are fused into one block
     * ([mergeSameTaskPanels]), so a sole task shows as a single continuous panel. Auto panels get
     * deterministic `auto/{i}` ids (regenerated each run, skipping ids held by kept panels).
     *
     * PRD §9 trigger: this runs when [schedulingSignature] moves, and never because time passed (the hourly
     * "staleness bound" was removed on 2026-09-17: a re-plan of unchanged rules rewrites a schedule the progressive
     * calculation had made definitive). The `SchedulerIntent.ExtendSchedule` path merely materializes more of the same
     * plan (see [keepExistingUntilMillis]).
     */
    fun fillSchedule(
        state: SchedulerState,
        nowMillis: Long,
        // Sleep is local wall-clock, so the otherwise tz-pure fill needs a zone to place the nightly
        // sleep windows. Defaults to the system zone for production; tests pass empty/explicit sleep.
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
        // The instant to materialize the plan out to — **the horizon follows what is displayed**, never a
        // fixed 168h. Live callers pass [scheduleHorizonEndMillis] of the displayed span (the reducer, via
        // `SchedulerReducer.scheduleHorizonEndMillis`), so a calendar showing today computes only up to its
        // end, and a closed one twenty minutes. A DISPLAY caller viewing a week past the 168h ceiling passes that week's end
        // directly. The work is O(horizon); a distant week is meant to be filled off the UI thread (it "takes
        // time to display", never freezes), and nothing beyond the requested horizon is retained, so
        // navigating back simply refills the nearer window. The default is the ceiling, for tests and for any
        // caller that genuinely wants the maximum span.
        horizonMillis: Long = nowMillis + SCHEDULE_HORIZON_MILLIS,
        // PRD §9 / docs/invariants/scheduler.md trigger rule: when non-null, this is an **extension**, not a re-plan — the auto
        // panels already materialized before this instant are KEPT (replayed as served time, exactly as if the
        // fill had just placed them) and only the tail past them is generated. The
        // rolling-horizon / calendar-navigation refills use it so that merely *displaying* more days never
        // rewrites the plan the user is already looking at; only a change to the scheduling rules
        // ([schedulingSignature]) re-plans from `now` (null).
        keepExistingUntilMillis: Long? = null,
        // What the user's modes ask of the chip, by the devices' state there ([ChipMode], [SchedulerDomain.tpMode]): where the
        // three breaks may be, whether the eyes rest, whether a task may be there. The engine injects it through
        // `SchedulerReducer.tpMode`; the default is what a shell with no device signal (tests, a headless host that
        // cannot read a lock) should assume — somebody is at a screen, in the modes on by default.
        tpMode: Int = DynamicPeriods.MODE_AT_SCREEN,
        // PRD §6/§9: where this fill reports what it read and what it ANSWERED — the two halves
        // `docs/scheduler/scheduler requirements.md` names separately and which must never be confused for each other
        // ([SchedulerRunRules]). Only the two plan reductions in `SchedulerReducer` pass one — the display
        // fills leave it null, and nothing is described then, so this costs a null check on the hot path.
        rulesSink: ((SchedulerRunRules) -> Unit)? = null,
        // `docs/scheduler_score.md` § *The rules repeat*: where the fill reports the repeating part of the rules it
        // returned (null: they do not repeat). An EXTENSION of a state holding one unrolls it where it still holds.
        cycleSink: ((org.example.project.scheduler.model.ScheduleCycle?) -> Unit)? = null,
        // Where the fill reports the stretches ahead of the line it left to NOBODY ([SchedulerState.plannedIdle]) —
        // an extension's kept head included. Not invoked when the fill returns before it plans anything.
        idleSink: ((List<TaskTimeRange>) -> Unit)? = null,
        // `docs/invariants/scheduler.md` § *One device plans*: the runs another device of the account placed for these
        // rules, laid instead of searched (and [adoptedCycle], the repeating part past them). Null: search here.
        adoptedPlacements: List<org.example.project.scheduler.model.RulePlacement>? = null,
        adoptedCycle: org.example.project.scheduler.model.ScheduleCycle? = null,
        /** Lay only the repetition of the rules already returned ([ScheduleFill.Input.unrollOnly]). */
        unrollOnly: Boolean = false,
        /** the instant schedule's decisions ([ScheduleFill.Input.instant]). */
        instant: Boolean = false,
        /** [adoptedPlacements] are the plan in force, for the rules in force ([ScheduleFill.Input.sameRules]). */
        sameRules: Boolean = false,
        // `docs/scheduler_score.md` § *Degradation*: the wall time this fill may spend past its step-bounded passes —
        // the exhaustive search that certifies the best continuation, and the platform's solver. NONE for every fill
        // that answers a display or a press.
        searchBudget: SearchBudget = SearchBudget.NONE,
        // Other devices' continuations for these rules, to compete on the score with this fill's own search
        // (`docs/invariants/scheduler.md` § *One device plans*). The plan this re-plan replaces always competes.
        extraSeeds: List<List<org.example.project.scheduler.model.RulePlacement>> = emptyList(),
        // What the extra passes did, and the score of the searched continuation (null: nothing was searched).
        searchSink: ((SearchReport, Double?) -> Unit)? = null,
        // How far the rules may be searched before they settle into a repetition (`docs/scheduler_score.md` § *The rules
        // repeat*, *The limit*): a week, unless the fill is a step of a run that goes further (§ *How far a run goes*:
        // the engine's run steps pass the year's ceiling through `SchedulerReducer.repeatBeyondMillis`).
        repeatBeyondMillis: Long = nowMillis + SCHEDULE_HORIZON_MILLIS,
        // the screen breaks the line has already banked
        // ([FrozenScreenBreaks]); the three are placed continuing from them. Null re-derives the past.
        frozenBreaks: FrozenScreenBreaks? = null,
        // Example 3: a DISPLAY fill of a stretch far past the definitive
        // front ([instantDisplayPlan]) starts at [nowMillis] with every lag at its target — no frozen past replayed, no
        // forced switch or start — so what it costs is bounded by the stretch, not by its distance from the line.
        noPast: Boolean = false,
    ): List<TaskPanel> {
        fillObserver?.invoke()
        // What is laid over the plan ([TaskLanes]) is laid once the plan is made, which knows nothing of it.
        val lanes = TaskLanes.of(state)?.takeIf { it.over.isNotEmpty() }
        val whole = state
        @Suppress("NAME_SHADOWING")
        val state =
            if (lanes == null && state.panels.none(::isLaneRun)) state
            else state.copy(
                panels = state.panels.filterNot { isLaneRun(it) },
                // Asked to start a task laid over others: what it needs there starts under it.
                forcedStart = state.forcedStart?.let { f -> if (lanes == null) f else lanes.standsFor(f.taskId, TaskLanes.MAIN)?.let { f.copy(taskId = it) } },
                forcedSwitch = state.forcedSwitch?.takeIf { lanes?.isOver(it.taskId) != true },
            )
        // Only the fill itself is measured: describing it is a diagnostic the two plan reductions ask for,
        // and folding its cost into `scheduler.fillSchedule` would misreport what a re-plan costs a user
        // (docs/PERFORMANCE.md — the section is how the re-plan cost is checked rather than assumed).
        val filled =
            Perf.measure("scheduler.fillSchedule") {
                val making = object : Making() {
                    override fun plan(
                        budget: SearchBudget, planned: List<TaskPanel>, held: List<RestrictivePeriod>, atOnce: Boolean,
                        again: List<org.example.project.scheduler.model.RulePlacement>?, read: ((UserRules.Outputs, List<RestrictivePeriod>) -> Boolean)?,
                    ): Filled {
                        val out = Filled()
                        val told = ArrayList<() -> Unit>()
                        out.told = told
                        out.panels =
                            fillScheduleUninstrumented(
                                state, nowMillis, timeZone, horizonMillis,
                                keepExistingUntilMillis, tpMode, if (rulesSink == null) null else ({ out.ruleState = it }),
                                cycleSink?.let { sink -> { cycle -> told += { sink(cycle) } } },
                                again ?: adoptedPlacements, adoptedCycle.takeIf { again == null }, searchBudget = budget, extraSeeds = extraSeeds,
                                searchSink = searchSink?.let { sink -> { report, cost -> out.toldOfSearch = { sink(report, cost) } } },
                                repeatBeyondMillis = repeatBeyondMillis, frozenBreaks = frozenBreaks,
                                idleSink = { idle ->
                                    out.idle = idle
                                    if (idleSink != null) told += { idleSink(idle()) }
                                },
                                unrollOnly = unrollOnly, instant = instant || atOnce || again != null, sameRules = sameRules || again != null,
                                noPast = noPast, userRulesPlanned = planned,
                                userRulesHeld = held, userRulesSink = read, leftEmpty = if (sameRules) state.script.leftEmpty else emptyList(),
                            )
                        return out
                    }

                    override fun drawn(plan: Filled): Drawn {
                        val line = breakEnvironment(state.copy(panels = plan.panels, plannedIdle = plan.idle()), nowMillis, horizonMillis, timeZone, tpMode, frozenBreaks)
                        return Drawn(
                            screenBreakPanels(state.screenBreaks, nowMillis, horizonMillis, line.periods, tpMode, line.frozen).filterNot(::isDraggedScreenBreak).map(::screenBreakPeriod),
                            line.periods.filter { it.kind == PeriodKinds.EYES_REST && it.endMillis > nowMillis },
                        )
                    }
                }
                val breaksFollow = !unrollOnly && state.screenBreaks.isNotEmpty() && hasLeafOffScreen(state)
                when {
                    UserRules.readTheLine(state) -> heldToUserRules(state, nowMillis, horizonMillis, instant, searchBudget, making, breaksFollow)
                    breaksFollow -> heldToItsBreaks(state, nowMillis, horizonMillis, instant, searchBudget, making)
                    else -> making.plan(searchBudget)
                }
            }
        // What the user's rules put on the line, read on the plan returned.
        val panels = withRuleLaid(filled.panels, filled.read, nowMillis, horizonMillis).let { main ->
            // (what is under way of a task that is laid over nothing any more was lived all the same)
            val lived = whole.panels.filter { p -> isLaneRun(p) && lanes?.over?.none { p.taskId in it.tasks } != false }.mapNotNull { livedOf(it, nowMillis) }
            val laid = if (lanes == null) main else Perf.measure("scheduler.layOver") {
                laidOver(whole, main, lanes, nowMillis, timeZone, horizonMillis, keepExistingUntilMillis, tpMode, frozenBreaks, noPast, again = adoptedPlacements != null, sameRules = sameRules)
            }
            if (lived.isEmpty()) laid else (laid + lived).sortedBy { it.startEpochMillis }
        }
        for (tell in filled.told) tell()
        filled.toldOfSearch?.invoke()
        val ruleState = filled.ruleState
        // The returned set of rules is read off what the fill RETURNED, here, rather than collected inside
        // it: the fill has several exits and a rule list assembled at one of them would be a second, partial
        // reading of the same answer (AGENTS.md *one rule, one funnel*).
        rulesSink?.invoke(
            SchedulerRunRules(
                ruleState = ruleState,
                rules = LazyLines { describeScheduleRules(panels, nowMillis, tpMode, state.tasks) },
            ),
        )
        return panels
    }

    /** One lane of [TaskLanes] for [fillScheduleUninstrumented] to lay: its tasks, the part of the time each is given, and where the fill starts. */
    private class LaneFill(val tasks: List<TaskId>, val shares: Map<TaskId, Double>, val startMillis: Long)

    /** Who has the time a lane leaves to nobody while it is laid: no task of the account's. */
    private val NOBODY = TaskId("auto/over/nobody")

    /** How far back a lane reads who was where, to give each task what it is owed. */
    private const val LANE_LOOKBACK_MILLIS: Long = 14L * 24 * 60 * 60 * 1000

    /** How many times a lane is laid again out of where the user's rules refuse what it did. */
    private const val LANE_PASSES: Int = 6

    /**
     * [main], the plan made of [state], with what goes on at the same time laid over it (`docs/general/DAG.md`, [TaskLanes]): lane after
     * lane, each by the instant schedule, where what it needs is and nothing else. A task that needs the eyes is laid where one of the plan's
     * own that needs them is: the breaks are placed on the plan alone, and none of its rests is taken away.
     */
    private fun laidOver(
        state: SchedulerState, main: List<TaskPanel>, lanes: TaskLanes.Lanes, nowMillis: Long, timeZone: TimeZone, horizonMillis: Long,
        keepExistingUntilMillis: Long?, tpMode: Int, frozenBreaks: FrozenScreenBreaks?, noPast: Boolean, again: Boolean, sameRules: Boolean,
    ): List<TaskPanel> {
        if (!state.automaticSchedule) return main + state.panels.filter(::isLaneRun).filter { it.endEpochMillis <= nowMillis }
        val from = nowMillis - LANE_LOOKBACK_MILLIS
        val until = maxOf(horizonMillis, nowMillis) + REPEAT_SEARCH_MARGIN_MILLIS
        val priorities = absoluteTaskPriorities(state, nowMillis)
        val named = TreeConstraints.tasksInPeriods(state)
        fun onScreen(id: TaskId): Boolean = (named[id] ?: state.tasks[id])?.onScreen ?: true
        // Where each task is, the ones laid included; a run held at the line is not ahead of it.
        val there = HashMap<TaskId, List<TaskTimeRange>>()
        fun put(panels: List<TaskPanel>, ids: Collection<TaskId>) {
            val blocks = panels.filter { !it.chore && !it.isRestrictivePeriod && it.endEpochMillis > from && it.startEpochMillis < until }.groupBy { it.taskId }
            for (id in ids) {
                there[id] = mergeOccupied(
                    state.tasks[id]?.record.orEmpty().filter { it.endEpochMillis > from } + blocks[id].orEmpty().flatMap { p ->
                        val span = listOf(TaskTimeRange(p.startEpochMillis, p.endEpochMillis))
                        if (p.heldAtLine.isEmpty()) span
                        else subtractRegions(span, mergeOccupied(p.heldAtLine.map { TaskTimeRange(maxOf(it.startEpochMillis, nowMillis), it.endEpochMillis) }.filter { it.endEpochMillis > it.startEpochMillis }))
                    },
                )
            }
        }
        put(main, state.tasks.keys.filter { lanes.laneOf(it) == TaskLanes.MAIN })
        fun together(ids: Collection<TaskId>) = mergeOccupied(ids.flatMap { there[it].orEmpty() })
        val eyes = together(there.keys.filter(::onScreen))
        val runs = main.filter { isPlanRun(it) && it.endEpochMillis > nowMillis }
        val start = if (keepExistingUntilMillis == null) nowMillis
        else maxOf(nowMillis, main.filter { isPlanRun(it) && it.startEpochMillis < keepExistingUntilMillis }.maxOfOrNull { minOf(it.endEpochMillis, keepExistingUntilMillis) } ?: nowMillis)
        val laid = ArrayList<TaskPanel>()
        val taken = state.panels.mapTo(HashSet()) { it.id }
        var counter = 0
        fun nextId(): String { while ("$LANE_ID_PREFIX$counter" in taken) counter++; return "$LANE_ID_PREFIX${counter++}" }
        for (lane in lanes.over) {
            val shares = lanes.sharesIn(lane, priorities)
            val rest = 1.0 - shares.values.sum()
            val withNobody = rest > 1e-3
            val nobody = if (withNobody) setOf(NOBODY) else emptySet()
            // Where each of its tasks may be.
            val may = lane.tasks.associateWith { t ->
                var where = listOf(TaskTimeRange(from, until))
                for (need in lanes.needs[t].orEmpty()) where = intersectRegions(where, there[need].orEmpty())
                if (lane.under.isNotEmpty() && lanes.needs[t].isNullOrEmpty()) where = intersectRegions(where, together(lane.under))
                if (onScreen(t)) intersectRegions(where, eyes) else where
            }
            val refusals = ArrayList<RestrictivePeriod>()
            val everyone = lane.tasks.toSet() + nobody
            refusals += RestrictivePeriod(from - SCHEDULE_PAST_LOOKBACK_CAP_MILLIS, from, PeriodKinds.NO_TASKS, without = everyone)
            val edges = (may.values.asSequence().flatten().flatMap { sequenceOf(it.startEpochMillis, it.endEpochMillis) } + sequenceOf(from, until)).distinct().sorted().toList()
            val at = HashMap<TaskId, Int>()
            for ((a, b) in edges.zipWithNext()) {
                val here = lane.tasks.filterTo(LinkedHashSet()) { t ->
                    val ranges = may.getValue(t)
                    var i = at[t] ?: 0
                    while (i < ranges.size && ranges[i].endEpochMillis <= a) i++
                    at[t] = i
                    i < ranges.size && ranges[i].startEpochMillis <= a
                }
                if (here.size == lane.tasks.size) continue
                val without = if (here.isEmpty()) everyone else lane.tasks.toSet() - here
                val last = refusals.last()
                if (last.endMillis == a && last.without == without) refusals[refusals.size - 1] = last.copy(endMillis = b)
                else refusals += RestrictivePeriod(a, b, PeriodKinds.NO_TASKS, without = without)
            }
            val own = state.panels.filter { isLaneRun(it) && it.taskId in shares }
            // The user's blocks of the plan's other tasks are where they are: no obstacle to this lane.
            val laneState = state.copy(
                panels = state.panels.filterNot { isScheduledRun(it) || it.screenBreak } + own.map { it.copy(presence = null) },
                screenBreaks = emptyList(),
                scheduleCycle = null,
                plannedIdle = emptyList(),
                forcedStart = state.forcedStart?.let { f -> lanes.standsFor(f.taskId, lane.id)?.let { f.copy(taskId = it) } },
                forcedSwitch = state.forcedSwitch?.takeIf { it.taskId in shares },
                tasks = if (!withNobody) state.tasks
                else state.tasks + (NOBODY to Task(NOBODY, "nobody", minimumMinutes = lane.tasks.minOf { state.tasks[it]?.minimumMinutes ?: 1 }, resilience = state.tasks[lane.tasks.first()]?.resilience.orEmpty())),
            )
            val fill = LaneFill(lane.tasks + nobody, shares + nobody.associateWith { rest }, start)
            val ruled = state.userRules.isNotBlank()
            // (each is there whole, whatever is there with it)
            val beside = if (ruled) (runs + laid.filter { it.endEpochMillis > nowMillis }).map { it.copy(presence = 1.0) } else emptyList()
            var held = emptyList<RestrictivePeriod>()
            fun lay(): List<TaskPanel> =
                fillScheduleUninstrumented(
                    laneState, nowMillis, timeZone, horizonMillis, keepExistingUntilMillis, tpMode,
                    adoptedPlacements = if (again) placements(own.filter { it.endEpochMillis > nowMillis }).takeIf { it.isNotEmpty() } else null,
                    instant = true, sameRules = sameRules, frozenBreaks = frozenBreaks, noPast = noPast,
                    userRulesPlanned = beside, userRulesLaid = beside.mapTo(HashSet()) { it.id }, userRulesHeld = refusals + held, lane = fill,
                ).filter { isScheduledRun(it) && it.taskId in shares }
            var over = lay()
            // *"The rules hold all at once"*: where what the user's rules ask because of the lane refuses it, or what is under it, it leaves.
            if (ruled) for (pass in 1..LANE_PASSES) {
                val against = refusedWith(state, laneState, beside, over, nowMillis, timeZone, horizonMillis, tpMode, frozenBreaks)
                val out = over.filter { p -> p.endEpochMillis > nowMillis && against.any { it.startEpochMillis < p.endEpochMillis && p.startEpochMillis < it.endEpochMillis } }
                if (out.isEmpty()) break
                held = held + out.map { RestrictivePeriod(maxOf(it.startEpochMillis, nowMillis), it.endEpochMillis, PeriodKinds.noTaskKind(it.taskId!!)) }
                over = if (pass < LANE_PASSES) lay() else over.mapNotNull { p -> if (p in out) livedOf(p, nowMillis) else p }
            }
            over = over.map { p ->
                p.copy(
                    id = if (p.id.startsWith(LANE_ID_PREFIX)) p.id else nextId(), alternativeTaskId = null, alternativeSpans = emptyList(), heldAtLine = emptyList(),
                    // (it is there whole, and so is what it is over)
                    presence = 1.0,
                )
            }
            laid += over
            put(main + laid, lane.tasks)
        }
        return (main + laid).sortedBy { it.startEpochMillis }
    }

    /** Where the user's rules, read on the plan ([beside]) with [over] on it, refuse a run of [over]. */
    private fun refusedWith(
        state: SchedulerState, laneState: SchedulerState, beside: List<TaskPanel>, over: List<TaskPanel>, nowMillis: Long, timeZone: TimeZone,
        horizonMillis: Long, tpMode: Int, frozenBreaks: FrozenScreenBreaks?,
    ): List<TaskTimeRange> {
        // (named apart from those of [beside]: the fill that laid them numbers its own from 0 too)
        val runs = over.filter { it.endEpochMillis > nowMillis }.mapIndexed { i, p -> p.copy(id = "${LANE_ID_PREFIX}read/$i", presence = 1.0) }
        val until = runs.maxOfOrNull { it.endEpochMillis } ?: return emptyList()
        var read: UserRules.Outputs? = null
        fillScheduleUninstrumented(
            laneState.copy(panels = laneState.panels.filterNot(::isScheduledRun)), nowMillis, timeZone, horizonMillis, null, tpMode,
            frozenBreaks = frozenBreaks, userRulesPlanned = beside + runs, userRulesLaid = beside.mapTo(HashSet()) { it.id }, userRulesSink = { asks, _ -> read = asks; true },
        )
        val asks = read?.periods.orEmpty().ifEmpty { return emptyList() }
        val asking = asks + TreeConstraints.refusalsUnder(state, asks) + companionPeriods(asks, state.periodKindConfig)
        val out = ArrayList<TaskTimeRange>()
        for (run in runs) {
            val task = withItsPeriods(PlanTask(run.taskId!!, 1.0, 0L, state.tasks[run.taskId]?.resilience.orEmpty()), state)
            for (w in ScheduleFill.windowsFor(asking, listOf(task), maxOf(run.startEpochMillis, nowMillis), run.endEpochMillis)) {
                if (!w.allows(task.id)) out += TaskTimeRange(w.startMillis, w.endMillis ?: until)
            }
        }
        return mergeOccupied(out)
    }

    /**
     * **the instant schedule the calendar shows over the displayed span
     * `[windowStartMillis, windowEndMillis)` past the definitive front** — the one place that question is answered.
     *
     * The requirement is about what is SHOWN: *"the user goes to see thousands of years in the future: the schedule
     * displayed doesn't break any rules, and the ratio targets and minimum lengths are roughly respected"*. So its cost
     * follows the window, never its distance from the line (docs/invariants/display-hot-path.md, *cost follows the screen*).
     *
     * **What it shows at an instant depends on the instant, never on the window** (`docs/scheduler/`, 2026-12-04: the
     * line is ONE state, the instantaneous scheduler publishes a generated script for it, and the calendar draws the
     * line). Until then a far window was planned from 24 h before ITS start, so the same day showed other tasks in a day
     * view and in a week view. Now:
     * - **up to [instantAttachedEndMillis] of the front** the plan continues from the front, to that end whatever is
     *   shown ([fillSchedule] `keepExistingUntilMillis`), so the days the definitive schedule runs into follow on from it;
     * - **past it**, in fixed chunks of [INSTANT_CHUNK_MILLIS] on the epoch's grid, each planned from
     *   [INSTANT_WARM_UP_MILLIS] before its own start as if the line stood there with every lag at its target
     *   ([fillSchedule] `noPast`) — nothing between the front and it is walked (walked, a calendar two years out took
     *   140 s on a real account, 2026-11-12). A chunk begins at a night where it can ([instantSeamMillis]), so no plan
     *   runs over its seam. A segment shows what its own plan laid (runs, breaks) STARTING in it, from where what the
     *   segment before laid ends; a break begun in its warm-up and going on at its start is shown whole, the segment
     *   before stopping there ([InstantSegment]). What the user stated is shown once.
     * [cache] keeps the plans across windows: scrolling back shows what was shown, it is not planned again.
     */
    /** The runs of the plan in force that end after [nowMillis], in order, as the rules placed them. */
    fun planInForce(state: SchedulerState, nowMillis: Long): List<org.example.project.scheduler.model.RulePlacement> =
        placementsOf(state.panels.filter { it.endEpochMillis > nowMillis })

    /** The runs of the plan among [panels], as another plan is made of them: who is in a 20s break alone is laid again with it. */
    fun placementsOf(panels: List<TaskPanel>): List<org.example.project.scheduler.model.RulePlacement> =
        placements(panels.filter { isPlanRun(it) && !isBreakFiller(it) })

    private fun placements(runs: List<TaskPanel>): List<org.example.project.scheduler.model.RulePlacement> =
        runs.sortedBy { it.startEpochMillis }
            .map { org.example.project.scheduler.model.RulePlacement(it.taskId!!, it.startEpochMillis, it.endEpochMillis, it.alternativeTaskId, it.alternativeSpans) }

    fun instantDisplayPlan(
        state: SchedulerState,
        nowMillis: Long,
        frontMillis: Long,
        windowStartMillis: Long,
        windowEndMillis: Long,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
        tpMode: Int = DynamicPeriods.MODE_AT_SCREEN,
        frozenBreaks: FrozenScreenBreaks? = null,
        cache: InstantDisplayCache? = null,
        /** What the plan continuing from the front is a function of, besides the front (the caller's key). */
        attachedKey: Any? = null,
        /** What a chunk's plan is a function of, besides its place (the caller's key). */
        chunkKey: Any? = null,
        /**
         * The runs the window showed before (R86, the instantaneous scheduler: the script in force, REPAIRED where the
         * rules no longer let it stand — [InstantSchedule.repair] — rather than planned again; R96: *"The fewest older
         * elements are changed"*). Null, or none over a segment: that segment is planned by the instant schedule.
         */
        previous: List<org.example.project.scheduler.model.RulePlacement>? = null,
    ): List<TaskPanel> {
        val attachedEnd = instantAttachedEndMillis(state, frontMillis, timeZone)
        fun previousOver(from: Long, until: Long) =
            previous?.filter { it.endMillis > from && it.startMillis < until }?.takeIf { it.isNotEmpty() }
        // R86, under 0.1 s: the plan continuing from the front is made as far as the window needs it — to the first night
        // after the window's end (where no run and no break goes on, so a longer plan lays the same up to there), never to
        // [attachedEnd] whatever is shown: planned that far, a week drawn right after a launch took 1.5 s (2026-12-11).
        val attachedUntil =
            minOf(attachedEnd, instantNightAtOrAfter(state, maxOf(windowEndMillis, frontMillis), timeZone) ?: attachedEnd)
        val attachedSegment by lazy {
            val compute = { until: Long ->
                fillSchedule(
                    state, nowMillis, timeZone = timeZone, horizonMillis = until,
                    keepExistingUntilMillis = frontMillis,
                    tpMode = tpMode,
                    frozenBreaks = frozenBreaks,
                    instant = true,
                    // Repaired — what was drawn there laid again where it may stand, the rest given by the instant
                    // schedule's ruled policy ([InstantSchedule.repair]) — and, with nothing drawn, the ruled policy
                    // alone: no past replayed, nothing scored. The scored plan ([InstantSchedule.plan]) was most of
                    // the 1.5 s.
                    adoptedPlacements = previousOver(frontMillis, until).orEmpty(),
                )
            }
            InstantSegment(
                Long.MIN_VALUE, attachedEnd,
                cache?.attached(listOf(frontMillis, attachedKey), attachedUntil, compute) ?: compute(attachedUntil),
            )
        }
        fun seam(k: Long) = instantSeamMillis(state, k, timeZone)
        fun chunk(k: Long): InstantSegment {
            val compute = {
                fillSchedule(
                    state, seam(k) - INSTANT_WARM_UP_MILLIS, timeZone = timeZone, horizonMillis = seam(k + 1),
                    tpMode = tpMode,
                    instant = true,
                    noPast = true,
                    adoptedPlacements = previousOver(seam(k) - INSTANT_WARM_UP_MILLIS, seam(k + 1)).orEmpty(),
                )
            }
            return InstantSegment(seam(k), seam(k + 1), cache?.chunk(chunkKey, k, compute) ?: compute())
        }
        fun chunkOf(t: Long): Long {
            val k = gridIndex(t)
            return if (t < seam(k)) k - 1 else k
        }
        // The segments shown, in order: the plan continuing from the front, then the chunks the window reaches.
        val firstChunk = chunkOf(maxOf(windowStartMillis, attachedEnd))
        val chunks = if (windowEndMillis > attachedEnd) (firstChunk..chunkOf(windowEndMillis - 1)).toList() else emptyList()
        val showsAttached = windowStartMillis < attachedEnd
        val shown = ArrayList<InstantSegment>()
        if (showsAttached) shown += attachedSegment
        chunks.forEach { shown += chunk(it) }
        // Their neighbours, where a seam is a grid line and not a night (a plan may run over it there).
        fun gridSeam(t: Long) = t % INSTANT_CHUNK_MILLIS == 0L
        val before: InstantSegment? =
            when {
                showsAttached || chunks.isEmpty() -> null
                !gridSeam(seam(firstChunk)) -> null
                seam(firstChunk - 1) >= attachedEnd -> chunk(firstChunk - 1)
                else -> attachedSegment
            }
        val lastEnd = shown.last().until
        val after: InstantSegment? =
            if (!gridSeam(lastEnd)) null
            else chunk(if (chunks.isEmpty()) chunkOf(attachedEnd) else chunks.last() + 1)
        val all = listOfNotNull(before) + shown + listOfNotNull(after)
        val stated = LinkedHashMap<Triple<String, Long, Long>, TaskPanel>()
        for (seg in shown) for (p in seg.raw) {
            if (!isInstantDecision(p)) stated.getOrPut(Triple(p.id, p.startEpochMillis, p.endEpochMillis)) { p }
        }
        val decided = ArrayList<TaskPanel>()
        for ((index, seg) in all.withIndex()) {
            if (seg !in shown) continue
            val previous = all.getOrNull(index - 1)
            val next = all.getOrNull(index + 1)
            val reach = previous?.let { maxOf(seg.from, it.trimmedBy(seg.straddlers()).maxOfOrNull { p -> p.endEpochMillis } ?: seg.from) } ?: seg.from
            val straddling = seg.straddlers()
            val from = maxOf(reach, straddling.maxOfOrNull { it.endEpochMillis } ?: Long.MIN_VALUE)
            decided += straddling
            decided += seg.trimmedBy(next?.straddlers().orEmpty()).mapNotNull { p ->
                when {
                    p.startEpochMillis >= from -> p
                    isScheduledRun(p) && p.endEpochMillis > from -> p.copy(startEpochMillis = from)
                    else -> null
                }
            }
        }
        return stated.values.toList() + decided + joinedRuleLaid(shown.flatMap { it.ruleLaid() })
    }

    /**
     * A segment of the instant plan ([instantDisplayPlan]): the plan continuing from the front, or a chunk planned on its
     * own, over `[from, until)`, with what its fill returned ([raw]).
     */
    private class InstantSegment(val from: Long, val until: Long, val raw: List<TaskPanel>) {
        /** What it decided starting in it — and a run begun in its warm-up, from its start (a run may be cut). */
        fun own(): List<TaskPanel> =
            raw.mapNotNull {
                when {
                    !isInstantDecision(it) || isRuleLaid(it) -> null
                    it.startEpochMillis >= from && it.startEpochMillis < until -> it
                    isScheduledRun(it) && it.startEpochMillis < from && it.endEpochMillis > from -> it.copy(startEpochMillis = from)
                    else -> null
                }
            }

        /** What the user's rules put on the line in it, for its own plan: up to where the next segment says it. */
        fun ruleLaid(): List<TaskPanel> =
            raw.filter { isRuleLaid(it) && it.endEpochMillis > from && it.startEpochMillis < until }
                .map { it.copy(startEpochMillis = maxOf(it.startEpochMillis, from), endEpochMillis = minOf(it.endEpochMillis, until)) }

        /** Its breaks begun in its warm-up and going on at its start: shown whole, the segment before stopping there. */
        fun straddlers(): List<TaskPanel> =
            if (from == Long.MIN_VALUE) emptyList() else raw.filter { it.screenBreak && it.startEpochMillis < from && it.endEpochMillis > from }

        /** [own], stopping where the next segment's [straddlers] start: a run is cut there, a break over it goes. */
        fun trimmedBy(next: List<TaskPanel>): List<TaskPanel> {
            val cut = next.minOfOrNull { it.startEpochMillis } ?: return own()
            return own().mapNotNull { p ->
                when {
                    p.endEpochMillis <= cut -> p
                    isScheduledRun(p) && p.startEpochMillis < cut -> p.copy(endEpochMillis = cut)
                    else -> null
                }
            }
        }
    }

    /** Is the window [instantDisplayPlan] is asked for planned in chunks of its own, rather than continued from [frontMillis]? */
    fun instantDisplayDetached(
        state: SchedulerState,
        frontMillis: Long,
        windowStartMillis: Long,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): Boolean = windowStartMillis >= instantAttachedEndMillis(state, frontMillis, timeZone)

    /**
     * Where the instant plan continuing from [frontMillis] ends ([instantDisplayPlan]): the seam
     * ([instantSeamMillis]) of the first chunk of the grid whose warm-up ([INSTANT_WARM_UP_MILLIS]) starts more than
     * [INSTANT_DETACH_AFTER_MILLIS] past the front. A function of the front and the state, so the plan up to it does
     * not depend on what is displayed.
     */
    fun instantAttachedEndMillis(state: SchedulerState, frontMillis: Long, timeZone: TimeZone = TimeZone.currentSystemDefault()): Long =
        instantSeamMillis(state, gridIndex(frontMillis + INSTANT_DETACH_AFTER_MILLIS + INSTANT_WARM_UP_MILLIS) + 1, timeZone)

    /**
     * Where chunk [k] of the grid begins: at the start of the first night ([sleepRegions]) on or after its grid line,
     * where no plan has a run or a break going on (nobody runs in a night, and a long "no screen" places no break), so
     * the two chunks' plans meet without a seam; at the grid line itself with no night in the chunk.
     */
    fun instantSeamMillis(state: SchedulerState, k: Long, timeZone: TimeZone = TimeZone.currentSystemDefault()): Long {
        val line = k * INSTANT_CHUNK_MILLIS
        return sleepRegions(state.sleep, line, line + INSTANT_CHUNK_MILLIS, timeZone)
            .map { it.startEpochMillis }.filter { it >= line && it < line + INSTANT_CHUNK_MILLIS }.minOrNull() ?: line
    }

    /** The start of the first night ([sleepRegions]) at or after [t], within two days of it; null with none. */
    private fun instantNightAtOrAfter(state: SchedulerState, t: Long, timeZone: TimeZone): Long? =
        sleepRegions(state.sleep, t, t + 2 * 24 * 60 * 60 * 1000L, timeZone)
            .map { it.startEpochMillis }.filter { it >= t }.minOrNull()

    private fun gridIndex(t: Long): Long =
        if (t >= 0) t / INSTANT_CHUNK_MILLIS else -((-t + INSTANT_CHUNK_MILLIS - 1) / INSTANT_CHUNK_MILLIS)

    /** What an instant plan DECIDED (a run, a break it walked to, what the rules put there) rather than what the state states (shown once). */
    internal fun isInstantDecision(panel: TaskPanel): Boolean = isScheduledRun(panel) || panel.screenBreak || isRuleLaid(panel)

    /** The grid the instant plan past [instantAttachedEndMillis] is planned in ([instantDisplayPlan]). */
    const val INSTANT_CHUNK_MILLIS: Long = 7L * 24 * 60 * 60 * 1000

    /** How far past the definitive front the instant plan still continues from it ([instantAttachedEndMillis]). */
    const val INSTANT_DETACH_AFTER_MILLIS: Long = SCHEDULE_HORIZON_MILLIS

    /** What a window planned on its own is planned from before its start, so its first day is not the walk's first part. */
    const val INSTANT_WARM_UP_MILLIS: Long = 24L * 60 * 60 * 1000

    /**
     * **A run the scheduler placed** — an auto panel of a task that nobody pinned, no reminder tag and no period.
     * The one reading of "the plan's own runs" for everything that hands a plan on: the plan a re-plan replaces
     * (a seed), the rules a device publishes to its peers, and the plan the line leaves at a mode flip.
     */
    fun isPlanRun(panel: TaskPanel): Boolean = isScheduledRun(panel) && !panel.id.startsWith(LANE_ID_PREFIX)

    /** Id prefix of a run laid over the plan's own ([TaskLanes]). */
    const val LANE_ID_PREFIX: String = "auto/over/"

    /** A run laid over the plan's own ([TaskLanes]): laid again with the plan, wherever that is, so no plan is handed on with it. */
    fun isLaneRun(panel: TaskPanel): Boolean = panel.id.startsWith(LANE_ID_PREFIX) && isScheduledRun(panel)

    /** Every run the scheduler placed, the plan's own ([isPlanRun]) and those laid over it ([isLaneRun]). */
    fun isScheduledRun(panel: TaskPanel): Boolean =
        panel.auto && !panel.pinned && !panel.chore && panel.taskId != null && !panel.isRestrictivePeriod

    /** Id prefix of a run that is only who is in a 20s break ([InTheBreaks]), and no run of the plan's own. */
    const val BREAK_FILLER_ID_PREFIX: String = "auto/break/"

    /**
     * Whether [panel] is there for the length of a 20s break alone: laid again with the breaks, wherever they are, so no plan is
     * handed on with it ([planInForce], [placementsAhead]).
     */
    fun isBreakFiller(panel: TaskPanel): Boolean = panel.id.startsWith(BREAK_FILLER_ID_PREFIX) && isPlanRun(panel)

    /** Id prefix of a run an older build held for a line still at a screen in a night: dropped where a state is read. */
    const val LINE_BRANCH_ID_PREFIX: String = "line/"

    /** The plan's own runs ([isPlanRun]) from [nowMillis] on, a run the line is inside starting at the line. */
    fun placementsAhead(panels: List<TaskPanel>, nowMillis: Long): List<org.example.project.scheduler.model.RulePlacement> =
        panels.asSequence()
            .filter { isPlanRun(it) && !isBreakFiller(it) && it.endEpochMillis > nowMillis }
            .sortedBy { it.startEpochMillis }
            .map {
                org.example.project.scheduler.model.RulePlacement(
                    it.taskId!!, maxOf(it.startEpochMillis, nowMillis), it.endEpochMillis, it.alternativeTaskId,
                    it.alternativeSpans,
                )
            }
            .toList()



    /**
     * PRD §6: one line of the **rule state**, spelled for a human — *"the set of tasks and their associated priority percentages, minimum execution time
     * and resilience values"*. A task with no resilience override is spelled "on screen only", which is what
     * an empty map means (see [PlanTask.resilience]).
     *
     * **This is the scheduler's INPUT, not its answer.** The rule state is what the user authored; the set of
     * rules is what the scheduler returned for it ([describeScheduleRules]). The History window shows the two
     * as two sections precisely because reading one for the other is the confusion this split exists to end.
     *
     * Written out here — beside the [PlanTask] it describes — rather than in the UI, where it would be a
     * second spelling of the same thing.
     */
    fun describePlanRule(task: PlanTask, title: String): String {
        val name = title.ifBlank { task.id.value }
        val share = ((task.priority * 1000.0).roundToLong() / 10.0)
        val minimum = task.minimumMillis / MILLIS_PER_MINUTE
        val resilience =
            if (task.resilience.isEmpty()) "on screen only"
            else task.resilience.entries.sortedBy { it.key }.joinToString(", ") { (kind, value) ->
                "$kind ${((value * 1000.0).roundToLong() / 10.0)}%"
            }
        return "$name — priority $share%, minimum $minimum min, resilience: $resilience"
    }

    /**
     * PRD §6 / `docs/scheduler/scheduler requirements.md`: **the set of rules the scheduler RETURNED**, spelled for a
     * human — one entry per rule, written as § *Rule Structure* asks: the interval it holds over (its end is the
     * trigger for the next), `if … then …` for the task scheduled there, `else …` for the alternative set at the line
     * when it is refused (§ *Alternative Schedules*), and, in the head, the two triggers that are not an instant of the
     * timeline (a mode switch, a rewrite of history). User rule 2026-10-06: it read `+0:00:00 → +0:45:00  run A else B`,
     * a table to decode rather than a text to read.
     *
     * The requirements are explicit about what this is and what it is not. *"The scheduler returns a set of
     * rules that define the task schedule for a given timeline"*, and those rules are *"parameterized by
     * $now line$ and $now line$ mode"* — so a rule is an **instruction**: from here to there, run this task,
     * and (§ *Alternative Schedules*) run that one instead if this one cannot be run now. The tasks with
     * their priority percentages, minimums and resilience values are the **rule state** the scheduler read
     * ([describePlanRule]) — the question, not the answer.
     *
     * The offsets are written **relative to the now-line** rather than as wall-clock instants, because that
     * is what the parameterization means: one list, read at another position of the line, names another
     * schedule. The line's mode is stated once, at the top, for the same reason — the placement of the three
     * dynamic periods is a function of it ([DynamicPeriods]), so a rule list that did not say which mode it
     * was drawn at would not answer for any.
     *
     * What is a rule here: the runs the search chose ([TaskPanel.auto]) and the dynamic restrictive periods it
     * placed ([TaskPanel.screenBreak]) — the two things this fill *decides*. A pre-placed block, a user-drawn
     * period, a sleep window and a reminder tag are the *starting timeline* the requirements name: input the
     * rules were computed against, already listed in the rule state or authored by hand, and repeating them
     * here would make the answer indistinguishable from the question again. Only the future is listed: the
     * past is frozen (§ *frozen past*), so it is no longer something the rules say.
     *
     * Capped at [MAX_DESCRIBED_RULES]: this is a RAM-only diagnostic held for the last
     * [org.example.project.scheduler.state.SchedulerRunEntry.MAX_ENTRIES] runs, and a week of horizon at a
     * short minimum time is a few thousand instructions per run.
     */
    /**
     * **The set of rules [state] holds, as a run of the scheduler engine** — for a launch that keeps the persisted plan
     * ([planHoldsAtLaunch]) and so runs nothing: the rules in force were found before the restart, and the runs are
     * kept in memory, so the session would otherwise list none of them until the next extension. Dated when the plan
     * was made ([SchedulerState.script]); the rules are read at [nowMillis] in [tpMode], as any run's are. Null when
     * the state holds no plan.
     */
    fun planInForceRun(state: SchedulerState, nowMillis: Long, tpMode: Int): org.example.project.scheduler.state.SchedulerRunEntry? {
        val script = state.script.takeUnless { it.isInitial } ?: return null
        val planned = state.panels.filter { it.auto && !it.chore && !isLaneRun(it) }
        if (planned.isEmpty()) return null
        return org.example.project.scheduler.state.SchedulerRunEntry(
            timeMillis = script.plannedFromMillis,
            kind = org.example.project.scheduler.state.SchedulerRunEntry.Kind.KeptAtLaunch,
            horizonMillis = planned.maxOf { it.endEpochMillis },
            panelCount = state.panels.size,
            // The rule state input the kept plan answers: the same reading a fill makes of the state.
            ruleState = LazyLines { planTasksOf(state, nowMillis).map { describePlanRule(it, state.tasks[it.id]?.title.orEmpty()) } },
            rules = LazyLines { describeScheduleRules(state.panels, nowMillis, tpMode, state.tasks) },
            nowMillis = nowMillis,
            tpMode = tpMode,
        )
    }

    /**
     * **The set of rules output, written as it is READ** (* *"sequential local branches and trigger boundaries"*). Four things an outside reader got wrong off the first
     * wording (2026-10-08), each of them the wording's fault and none the plan's:
     *  - **The pieces are sequential and never overlap.** A run is ONE panel across the breaks inside it, and a break
     *    is another: listed whole, the run `+0:59 → +1:30` engulfed the break `+1:00 → +1:05`, and a cursor reading
     *    "until the second offset" skipped the break. The timeline is cut here at every edge of a run, of a break and
     *    of a change of alternative — the cuts the runtime's own two cursors make ([RuleProgram], [BreakMachine]) —
     *    and each piece says the one thing in force over it. Inside a break that refuses the run's task ([tasks],
     *    [periodRefuses]) the piece is the break alone; inside one that admits it, the break AND the run.
     *  - **The mode stated is the line's**, in words ([ChipMode.label]): with a break at the line, that it is on one.
     *  - **Offsets are floored, both of them.** Truncated toward zero, a break from −18.5 s to +1.5 s read
     *    `-0:00:18 → +0:00:01`: nineteen seconds for a period that lasts twenty.
     *  - **A task is named so that it cannot be taken for another.** Titles are not unique (an account has dozens of
     *    tasks called "planning"): where two tasks named in the list share a title, each carries its id, or "if
     *    planning is refused, run planning" reads as the refused task being scheduled again.
     */
    fun describeScheduleRules(
        panels: List<TaskPanel>,
        nowMillis: Long,
        tpMode: Int,
        tasks: Map<TaskId, Task> = emptyMap(),
    ): List<String> {
        val instructions =
            panels.asSequence()
                .filter { it.endEpochMillis > nowMillis }
                .filter { (it.auto && !it.chore && it.taskId != null) || it.screenBreak }
                .sortedWith(compareBy({ it.startEpochMillis }, { it.endEpochMillis }))
                .toList()
        val (over, runs) = instructions.filter { !it.screenBreak }.partition(::isLaneRun)
        val breaks = instructions.filter { it.screenBreak }
        val onBreak = breaks.any { it.startEpochMillis <= nowMillis }
        val lineMode = if (tpMode == DynamicPeriods.MODE_AT_SCREEN && onBreak) DynamicPeriods.MODE_ON_BREAK else tpMode
        // § *Rule Structure*: the rules are sequential local branches and the triggers they change at. The head says
        // what every rule below is read against, and the triggers that are not an instant of the timeline.
        val head =
            "now-line mode: ${DynamicPeriods.modeLabel(lineMode)}; offsets are from the now-line\n" +
                "    the rules below are sequential and do not overlap: each holds from its first offset until its second, and that instant is the trigger for the next one\n" +
                "    if the now-line changes mode, then the rules found for that mode take over from the now-line\n" +
                "    if the history is rewritten or the rule state input changes, then the scheduler runs again"
        // The alternative is named by id; the titles are on the panels, so they are collected once rather
        // than searched for per rule. A title two of the named tasks share is told apart by the id.
        val titles = panels.mapNotNull { p -> p.taskId?.let { it to p.title } }.filter { it.second.isNotBlank() }.toMap()
        val shared = titles.values.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        fun nameOf(id: TaskId): String {
            val title = titles[id] ?: return id.value
            return if (title in shared) "$title [${id.value}]" else title
        }
        val alternativeLength = formatRuleOffset(ALTERNATIVE_SCHEDULE_MILLIS).removePrefix("+")
        // Every instant the answer changes at: the edges of the runs and of the breaks, and where a run's alternative does.
        val cuts =
            buildSet {
                for (p in instructions) {
                    add(p.startEpochMillis)
                    add(p.endEpochMillis)
                }
                for (r in runs) for (span in r.alternativeSpans) if (span.fromMillis > r.startEpochMillis && span.fromMillis < r.endEpochMillis) add(span.fromMillis)
            }.sorted()
        val pieces = ArrayList<String>()
        var listed = 0
        var overflow = 0
        for (k in 0 until cuts.size - 1) {
            val from = cuts[k]
            val to = cuts[k + 1]
            val restricting = breaks.filter { it.startEpochMillis <= from && from < it.endEpochMillis }
            val run = runs.firstOrNull { it.startEpochMillis <= from && from < it.endEpochMillis }
            if (restricting.isEmpty() && run == null) continue
            if (listed >= MAX_DESCRIBED_RULES) {
                overflow++
                continue
            }
            listed++
            val until = formatRuleOffset(to - nowMillis)
            val lines = ArrayList<String>()
            lines += formatRuleOffset(from - nowMillis) + " → " + until
            for (period in restricting) {
                lines += "    restrict [${period.restrictiveKind}] ${period.title.ifBlank { "period" }}: only a task this kind of period admits may run"
            }
            // The run holds here unless a break over this piece refuses its task: then the break is the whole rule.
            val holds = run != null && restricting.none { periodRefuses(tasks, run.taskId, it.restrictiveKind) }
            if (run != null && holds) {
                val name = run.taskId?.let(::nameOf) ?: "(nobody)"
                lines += "    if $name is accepted, then run $name until $until"
                // § *Alternative Schedules*: what is set at the line if the scheduled task is refused.
                val alternative = run.alternativeAt(from)
                lines +=
                    if (alternative == null) "    else nothing: no other task may run here"
                    else "    else run ${nameOf(alternative)} on [now-line; now-line + $alternativeLength], then the scheduler runs again"
                if (run.lineBound) lines += "    where a break ahead of the now-line keeps this run out, it runs only if the now-line comes there with no break at it"
            }
            for (p in over) if (p.startEpochMillis <= from && from < p.endEpochMillis) lines += "    and with it, run ${p.taskId?.let(::nameOf)}"
            pieces += lines.joinToString("\n")
        }
        return listOf(head) + pieces + if (overflow > 0) listOf("… $overflow more rules") else emptyList()
    }

    /**
     * An offset from the now-line, `±h:mm:ss`. Seconds are shown because one of the three dynamic periods is
     * twenty seconds long, and a rule list that rounded it away would say the period was empty. FLOORED, behind the
     * line as ahead of it: two offsets a whole number of seconds apart then read that many seconds apart.
     */
    private fun formatRuleOffset(millis: Long): String {
        val seconds = millis.floorDiv(1000L)
        val sign = if (seconds < 0) "-" else "+"
        val total = abs(seconds)
        val minutes = (total % 3600) / 60
        return "$sign${total / 3600}:${minutes.toString().padStart(2, '0')}:${(total % 60).toString().padStart(2, '0')}"
    }

    /** One fill, and what it says of its plan: told of the plan returned alone ([heldToUserRules] makes several). */
    private class Filled {
        var panels: List<TaskPanel> = emptyList()
        var ruleState: List<String> = emptyList()
        var told: List<() -> Unit> = emptyList()

        /** What the search that found it did, and its score. */
        var toldOfSearch: (() -> Unit)? = null

        /** What the user's rules ask of it, read on this very plan. */
        var read: UserRules.Outputs = UserRules.Outputs()

        /** What the breaks ahead ask of it, placed on this very plan ([breakEnvironment]). */
        var breaks: List<RestrictivePeriod> = emptyList()

        /** Where it leaves nobody ([SchedulerState.plannedIdle]). */
        var idle: () -> List<TaskTimeRange> = { emptyList() }
    }

    /** One making of the plan [fillSchedule] was asked for. */
    private abstract class Making {
        /**
         * The plan made in [budget]: the user's rules and the breaks read on the runs of [planned], what [held] says kept too; by the instant
         * schedule where [atOnce], or as it was asked for; [again]: those runs, laid again where they may stand. [read] is told
         * what the rules ask and what the breaks do; where it answers that this is what the plan at hand was made for, nothing is made.
         */
        abstract fun plan(
            budget: SearchBudget, planned: List<TaskPanel> = emptyList(), held: List<RestrictivePeriod> = emptyList(), atOnce: Boolean = false,
            again: List<org.example.project.scheduler.model.RulePlacement>? = null, read: ((UserRules.Outputs, List<RestrictivePeriod>) -> Boolean)? = null,
        ): Filled

        /** What the calendar draws on [plan]: read of who is on it, where a plan in the making reads who might be. */
        abstract fun drawn(plan: Filled): Drawn
    }

    /** The breaks the calendar draws on a plan ([Making.drawn]), and the rests it counts them from. */
    private class Drawn(val breaks: List<RestrictivePeriod>, val rests: List<RestrictivePeriod>)

    /**
     * **The plan its own breaks hold on**, for an account with a task that does not need the eyes: a run of one is a rest the breaks
     * are placed by, and a break is where nobody who needs them may run ([breakEnvironment]). Each plan is made around the breaks
     * the last one has, until they are the same.
     *
     * Its breaks need not settle by themselves: a rest moved moves every break after it, and those the runs. So past [BREAKS_PASSES]
     * the last plan is laid again on the breaks it has ([InstantSchedule.repair]): its rests stay where they are, so those breaks
     * do, and only who runs around them changes. One still turns where a task that refuses it rests the eyes right before it is due:
     * it goes back to where that rest began, the task has to leave, and nothing takes it back there any more. As soon as it is seen
     * back where it was, that task is kept out of there; and so it is where the plan settled on such a break, and the
     * calendar, which finds nobody there, would draw it later ([Making.drawn]). One after the other they settle from the chip on, so
     * the passes go on as long as they get further, [BREAKS_PASSES_MOST] at most.
     */
    private fun heldToItsBreaks(state: SchedulerState, nowMillis: Long, horizonMillis: Long, instant: Boolean, budget: SearchBudget, making: Making): Filled {
        val unsearched = budget.share(0L)
        fun runs(panels: List<TaskPanel>) = panels.filter { (isPlanRun(it) || it.screenBreak) && it.endEpochMillis > nowMillis }
        fun whole(breaks: List<RestrictivePeriod>) = settledBreaks(breaks, nowMillis, horizonMillis)
        // What `out` was made for; null where there was nothing to plan.
        var made: Set<RestrictivePeriod>? = null
        val held = ArrayList<RestrictivePeriod>()
        // The passes from `out` on, the first [free] of them planned anew: whether they settled, on `out`.
        fun settled(from: Filled, free: Int): Pair<Filled, Boolean> {
            var out = from
            val before = ArrayList<Set<RestrictivePeriod>>()
            var until = Long.MIN_VALUE
            var last = free + BREAKS_PASSES_AGAIN
            var pass = 0
            while (++pass <= last) {
                var same = false
                val on = runs(out.panels)
                val next = making.plan(unsearched, on, held.toList(), atOnce = true, again = if (pass > free) placementsOf(on) else null) { _, breaks ->
                    val asked = whole(breaks)
                    same = asked == made
                    if (same) keptForDrawn(state, asked, making.drawn(out), held, ::whole)?.let { held += it; same = false }
                    else made?.let { was ->
                        val changed = firstChange(was, asked)
                        if (changed > until) { until = changed; last = maxOf(last, minOf(pass + BREAKS_PASSES_AGAIN, BREAKS_PASSES_MOST)) }
                        if (pass > free && (pass > free + BREAKS_KEPT_FROM || before.any { firstChange(it, asked) > changed })) held += keptOutOfTurning(state, was, asked).filter { it !in held }
                        before += was
                        if (before.size > BREAKS_KEPT_FROM) before.removeAt(0)
                    }
                    made = asked
                    same
                }
                if (same) return out to true
                next.toldOfSearch = from.toldOfSearch
                out = next
            }
            return out to false
        }
        fun plan(on: List<TaskPanel>, atOnce: Boolean) = making.plan(if (atOnce) unsearched else budget, on, atOnce = atOnce) { _, breaks -> made = whole(breaks); false }
        val standing = runs(state.panels)
        val first = if (!instant && standing.isEmpty()) settled(plan(emptyList(), atOnce = true), BREAKS_PASSES).first else null
        val (out, settled) = plan(first?.let { runs(it.panels) } ?: standing, atOnce = instant).let { if (made == null) return it else settled(it, if (instant) BREAKS_PASSES else 0) }
        if (!settled) org.example.project.scheduler.platform.Diagnostics.log("the plan did not settle on its breaks")
        if (!settled || held.isEmpty()) return out
        // Who was kept out for a break that has moved since is let back in (*"Minimize "inactivity" as much as possible"*), where that settles with more at work.
        fun atWork(plan: Filled) = plan.panels.filter { isPlanRun(it) && it.endEpochMillis > nowMillis }.sumOf { it.endEpochMillis - it.startEpochMillis }
        held.clear()
        val released = making.plan(unsearched, runs(out.panels), atOnce = true, again = placementsOf(runs(out.panels))) { _, breaks -> made = whole(breaks); false }
        val (again, settledAgain) = settled(released, 0)
        return if (settledAgain && atWork(again) > atWork(out)) again.also { it.toldOfSearch = out.toldOfSearch } else out
    }

    /** Of the breaks a plan up to [horizonMillis] has, those it settles: the last ones hang on a rest its end cuts, and are settled with what comes after it. */
    private fun settledBreaks(breaks: List<RestrictivePeriod>, nowMillis: Long, horizonMillis: Long): Set<RestrictivePeriod> =
        maxOf(nowMillis + 1, horizonMillis - DynamicPeriods.STRETCH_LONG_MILLIS).let { until -> breaks.filterTo(HashSet()) { it.startMillis < until } }

    /** Where the first of the breaks that are in one of the two alone begins. */
    private fun firstChange(a: Set<RestrictivePeriod>, b: Set<RestrictivePeriod>): Long =
        minOf(a.minOfOrNull { if (it in b) Long.MAX_VALUE else it.startMillis } ?: Long.MAX_VALUE, b.minOfOrNull { if (it in a) Long.MAX_VALUE else it.startMillis } ?: Long.MAX_VALUE)

    /**
     * Out of where the first break that turned from [was] to [now] was and is: who does not need the eyes and refuses it. No further than
     * a rest it can go back over: where the next of its kind is hours away, they are kept out of there alone.
     */
    private fun keptOutOfTurning(state: SchedulerState, was: Set<RestrictivePeriod>, now: Set<RestrictivePeriod>): List<RestrictivePeriod> {
        fun turned(a: Set<RestrictivePeriod>, b: Set<RestrictivePeriod>, kind: String?) =
            a.filter { (if (kind == null) it.kind in PeriodKinds.BREAK_KINDS else it.kind == kind) && it !in b }.minByOrNull { it.startMillis }
        val gone = turned(was, now, null) ?: return emptyList()
        val came = turned(now, was, gone.kind)?.takeIf { it.startMillis != gone.startMillis } ?: return emptyList()
        val from = minOf(gone.startMillis, came.startMillis)
        val until = minOf(maxOf(gone.startMillis, came.startMillis), from + DynamicPeriods.STRETCH_LONG_MILLIS)
        return leavesByScreen(state).offScreen.filter { t -> state.periodKindConfig.kindsOf(gone.kind).any { t.resilienceFor(it) <= 0.0 } }
            .map { RestrictivePeriod(from, until, PeriodKinds.noTaskKind(it.id)) }
    }

    /**
     * Where the calendar draws other breaks on a plan than those it was [made] around, who is kept out for the next one besides
     * [held]: whoever refuses the first of them and would have to leave ([keptOutOfTurning]), else whoever needs the eyes, out of the rests
     * the calendar counts it from. Null where they are the same; empty where nobody is left to keep out.
     */
    private fun keptForDrawn(
        state: SchedulerState, made: Set<RestrictivePeriod>, drawn: Drawn, held: List<RestrictivePeriod>, whole: (List<RestrictivePeriod>) -> Set<RestrictivePeriod>,
    ): List<RestrictivePeriod>? {
        val there = whole(drawn.breaks)
        val first = (made.filter { it !in there } + there.filter { it !in made }).filter { it.kind in PeriodKinds.BREAK_KINDS }.minByOrNull { it.startMillis } ?: return null
        keptOutOfTurning(state, made, there).filter { it !in held }.let { if (it.isNotEmpty()) return it }
        val cadence = dynamicPeriodSpecs(state.screenBreaks).firstOrNull { DynamicPeriods.breakKind(it.label) == first.kind }?.cadenceMillis ?: 0L
        val eyes = leavesOnScreen(state).mapTo(LinkedHashSet()) { it.id }
        return drawn.rests.filter { it.endMillis >= first.startMillis - cadence && it.startMillis <= first.endMillis }
            .map { RestrictivePeriod(it.startMillis, it.endMillis, PeriodKinds.NO_TASKS, "the breaks", without = eyes) }.filter { it !in held }
    }

    /** How many times [heldToItsBreaks] plans anew on the breaks the last plan has, and then how many it lays that plan again on them. */
    private const val BREAKS_PASSES: Int = 2
    private const val BREAKS_PASSES_AGAIN: Int = 10
    private const val BREAKS_PASSES_MOST: Int = 80
    private const val BREAKS_KEPT_FROM: Int = 3

    /**
     * R43: **the plan the user's rules hold on.** *"The rules hold all at once"*: they also read what the plan placed. Each
     * pass reads the plan the last one returned, until the rules ask of it what it was made for (C32: the user's rules run
     * unoptimized; an account without any does one fill, as it always did).
     *
     * Read on each plan alone, the passes need not settle: refusing B after where A ended moves where A ends (2026-12-10,
     * `RulesHoldOnThePlanTest`: 113 of 430 readings broken with twelve passes). So a run stays where it is with what it
     * makes the rules ask, taken from the chip on ([UserRules.Asks]), and what keeps a run from where its consequences
     * cannot be is KEPT for the passes after it ([UserRules.Outputs.withdrawn]). Past [USER_RULES_HOLD_FROM] passes the
     * refusals ("no B") read so far are kept too: they only grow, so what is left settles soon, with some more time left to
     * nobody (2026-12-23, 40 random sets of refusals between two tasks: 758 min of tasks a day when never kept, up to 67
     * passes; 752 kept from the 8th, 14 passes at most; 618 kept from the first, as until then; nothing broken in any). When
     * the passes run out first, the plan returned is the one the least time of which is against what the rules ask of it
     * ([timeAgainst]), the last of those.
     *
     * The search's time ([budget]) is for the plan they settle on: searched once more for the same requirements, and kept
     * where the rules ask the same of what it found.
     *
     * Where the breaks follow the plan too ([breaksFollow]: somebody who does not need the eyes may be in it), the passes are the
     * instant schedule's, and past those that are free the last plan is laid again on what is read of it, as [heldToItsBreaks] does;
     * and as there, they are the breaks the calendar draws on it.
     *
     * The big scheduler then wins back what the refusals kept leave to nobody (*"Minimize "inactivity" as much as possible"*): the
     * plan they settled on is laid again without them, and what that settles on is kept where more of it is at work.
     */
    private fun heldToUserRules(
        state: SchedulerState,
        nowMillis: Long,
        horizonMillis: Long,
        instant: Boolean,
        budget: SearchBudget,
        making: Making,
        breaksFollow: Boolean,
    ): Filled {
        val unsearched = budget.share(0L)
        val held = ArrayList<RestrictivePeriod>()
        fun whole(breaks: List<RestrictivePeriod>) = if (breaksFollow) settledBreaks(breaks, nowMillis, horizonMillis) else breaks.toSet()
        fun asked(read: UserRules.Outputs, breaks: List<RestrictivePeriod>): List<Any> = listOf((read.periods + held).toSet(), read.blocks, read.brought, whole(breaks))
        fun runs(plan: Filled) = plan.panels.filter { (isPlanRun(it) || it.screenBreak) && it.endEpochMillis > nowMillis }
        fun read(plan: Filled) = plan.also { making.plan(unsearched, runs(it), held.toList()) { asks, breaks -> it.read = asks; it.breaks = breaks; true } }
        // What `out` was made for; null where the fill had nothing to plan.
        var made: List<Any>? = null
        var madeOn = emptySet<RestrictivePeriod>()
        var out = making.plan(unsearched, atOnce = breaksFollow) { asks, breaks -> made = asked(asks, breaks); madeOn = whole(breaks); false }
        if (made == null) return out
        val holdFrom = if (breaksFollow) USER_RULES_HOLD_FROM_WITH_BREAKS else if (instant) USER_RULES_HOLD_FROM_INSTANT else USER_RULES_HOLD_FROM
        var best = out
        var least = Long.MAX_VALUE
        // The passes, from `out` on: whether they settled, on `out`. Past [free] of them, the refusals are kept. They are given up once
        // that many more in a row settled nothing further than those before.
        fun settle(free: Int = holdFrom, laidAgain: Boolean = false): Boolean {
            var pass = 1
            var settledUntil = Long.MIN_VALUE
            var last = free + USER_RULES_PASSES_HOLDING
            while (pass < last) {
                val plan = out
                var settled = false
                var turning = emptyList<RestrictivePeriod>()
                val on = runs(plan)
                val next = making.plan(
                    unsearched, on, held.toList(), atOnce = breaksFollow || laidAgain, again = if (laidAgain || breaksFollow && pass > free) placementsOf(on) else null,
                ) { read, breaks ->
                    if (breaksFollow && pass > free + BREAKS_KEPT_FROM) turning = keptOutOfTurning(state, madeOn, whole(breaks))
                    madeOn = whole(breaks)
                    plan.read = read
                    plan.breaks = breaks
                    val asks = asked(read, breaks)
                    settled = asks == made
                    if (settled && breaksFollow) turning = keptForDrawn(state, madeOn, making.drawn(plan), held, ::whole).orEmpty()
                    if (turning.isNotEmpty()) settled = false
                    made = asks
                    settled
                }
                if (settled) return true
                val against = timeAgainst(state, plan, nowMillis)
                if (against <= least) {
                    least = against
                    best = plan
                }
                for (r in plan.read.withdrawn + turning) if (r !in held) held += r
                if (pass >= free) for (r in plan.read.periods) if (PeriodKinds.refusedTaskOf(r.kind) != null && r !in held) held += r
                val same = sameUntil(on, runs(next))
                if (same > settledUntil) {
                    settledUntil = same
                    last = maxOf(last, minOf(pass + USER_RULES_PASSES_HOLDING, if (instant) USER_RULES_PASSES_INSTANT else USER_RULES_PASSES))
                }
                out = next
                pass++
            }
            return false
        }
        if (!settle()) {
            if (least > 0) org.example.project.scheduler.platform.Diagnostics.log("user rules: the plan did not settle; ${least / 1000} s of it against them")
            return best
        }
        // What kept a run's own task from its ends while the passes settled ([UserRules.Asks.edges]) cuts nothing now: of two
        // runs of a task an edge apart, what the rules ask at the ends they share goes with those ends.
        fun joined(plan: Filled): Filled? =
            joinedOverEdges(plan.panels, nowMillis)?.let { panels ->
                read(Filled().also { it.panels = panels; it.ruleState = plan.ruleState; it.told = plan.told; it.toldOfSearch = plan.toldOfSearch })
            }
        fun asGood(a: Filled, b: Filled) = timeAgainst(state, a, nowMillis) <= timeAgainst(state, b, nowMillis)
        // (where the breaks follow it: what they settled on, and what the calendar draws)
        fun stands(plan: Filled) = asked(plan.read, plan.breaks) == made && (!breaksFollow || keptForDrawn(state, whole(plan.breaks), making.drawn(plan), held, ::whole).isNullOrEmpty())
        for (round in 1..USER_RULES_JOININGS) {
            val apart = out
            val whole = joined(apart) ?: break
            if (asGood(whole, apart) && (!breaksFollow || stands(whole))) {
                out = whole
                made = asked(whole.read, whole.breaks)
                break
            }
            // In one piece, they are a rest the breaks count from: the passes go on from there (laid again where the breaks follow
            // the plan: planned anew, it has other ends).
            val before = made
            out = whole
            if (round == USER_RULES_JOININGS || !(if (breaksFollow) settle(USER_RULES_RELEASED_FREE, laidAgain = true) else settle())) {
                out = apart
                made = before
                break
            }
        }
        // So it does at once where the breaks follow the plan, and where what was kept in passing is against what the rules ask now.
        for (round in 1..USER_RULES_RELEASES) {
            val against = timeAgainst(state, out, nowMillis)
            if (held.isEmpty() || instant && !breaksFollow && against == 0L || round > 1 && against == 0L) break
            fun atWork(plan: Filled) = plan.panels.filter { isPlanRun(it) && it.endEpochMillis > nowMillis }.sumOf { it.endEpochMillis - it.startEpochMillis }
            val settled = out
            val settledFor = made
            val kept = held.toList()
            held.clear()
            out = making.plan(unsearched, runs(settled), atOnce = true, again = placementsOf(runs(settled))) { asks, breaks -> made = asked(asks, breaks); madeOn = whole(breaks); false }
            val better = settle(USER_RULES_RELEASED_FREE, laidAgain = true) && timeAgainst(state, out, nowMillis).let { it < against || it == against && atWork(out) > atWork(settled) }
            if (!better) {
                out = settled
                made = settledFor
                held.clear()
                held += kept
                break
            }
        }
        if (budget.granted() || breaksFollow && !instant) {
            val searched = read(making.plan(budget, runs(out), held.toList()) { _, _ -> false })
            if (stands(searched)) out = joined(searched)?.takeIf { asGood(it, searched) && (!breaksFollow || stands(it)) } ?: searched
        }
        return out
    }

    /** Up to where two plans are one: the start of the first run or break only one of them has. */
    private fun sameUntil(a: List<TaskPanel>, b: List<TaskPanel>): Long {
        fun firstOf(these: List<TaskPanel>, those: List<TaskPanel>): Long {
            val there = those.mapTo(HashSet(those.size)) { Triple(it.taskId?.value ?: it.periodKind, it.startEpochMillis, it.endEpochMillis) }
            return these.minOfOrNull { if (Triple(it.taskId?.value ?: it.periodKind, it.startEpochMillis, it.endEpochMillis) in there) Long.MAX_VALUE else it.startEpochMillis } ?: Long.MAX_VALUE
        }
        return minOf(firstOf(a, b), firstOf(b, a))
    }

    /**
     * [panels] with the runs of the plan that only an edge keeps apart ([UserRules.EDGE_MILLIS]) in one piece — nobody or some
     * other task's instant being all there is between them; not over an element at a single point, which is no rounding. Null where there are none.
     */
    private fun joinedOverEdges(panels: List<TaskPanel>, nowMillis: Long): List<TaskPanel>? {
        val edge = 2 * UserRules.EDGE_MILLIS
        val (ahead, rest) = panels.partition { isPlanRun(it) && it.endEpochMillis > nowMillis }
        val (instants, runs) = ahead.partition { it.endEpochMillis - it.startEpochMillis <= edge }
        val points = rest.filter { !it.chore && isPoint(it.startEpochMillis, it.endEpochMillis) }.map { it.startEpochMillis }
        val gaps = HashMap<String, TaskTimeRange>()
        for ((a, b) in runs.sortedBy { it.startEpochMillis }.zipWithNext()) {
            if (a.taskId == b.taskId && b.startEpochMillis - a.endEpochMillis in 1..edge && points.none { it >= a.endEpochMillis && it < b.startEpochMillis }) gaps[a.id] = TaskTimeRange(a.endEpochMillis, b.startEpochMillis)
        }
        if (gaps.isEmpty()) return null
        val left = instants.filter { i -> gaps.values.none { it.startEpochMillis <= i.startEpochMillis && i.endEpochMillis <= it.endEpochMillis } }
        val stretched = runs.map { run -> gaps[run.id]?.let { run.copy(endEpochMillis = it.endEpochMillis) } ?: run }
        return (rest + mergeSameTaskPanels(left + stretched)).sortedBy { it.startEpochMillis }
    }

    /**
     * After how many passes [heldToUserRules] keeps every refusal it read: the instantaneous scheduler's, and the big one's; and where the
     * breaks follow the plan (2026-12-25, 240 random accounts: as much at work from the 3rd as from the 8th, for less time).
     */
    private const val USER_RULES_HOLD_FROM_WITH_BREAKS: Int = 3
    private const val USER_RULES_HOLD_FROM_INSTANT: Int = 8
    private const val USER_RULES_HOLD_FROM: Int = 32

    /** And when what it kept is given back. */
    private const val USER_RULES_RELEASED_FREE: Int = 4
    private const val USER_RULES_RELEASES: Int = 3

    /** How many times it takes its passes up again from the plan they settled on, its runs an edge apart in one piece. */
    private const val USER_RULES_JOININGS: Int = 6

    /**
     * How many more passes it then makes (six were enough, 2026-12-23) — as many again each time they settled the plan further, up to
     * [USER_RULES_PASSES_INSTANT] in all, or [USER_RULES_PASSES] for the big scheduler: where the breaks follow the plan, what
     * a pass settles moves everything after it (2026-12-25: a quarter of an hour of a hard day each).
     */
    private const val USER_RULES_PASSES_HOLDING: Int = 24
    private const val USER_RULES_PASSES_INSTANT: Int = 100
    private const val USER_RULES_PASSES: Int = 400

    /**
     * R43: how long [plan] is, ahead of [nowMillis], against what the user's rules ask of it ([Filled.read]): its runs where
     * what they require lets them be nowhere (a refusal of the task, what goes with it included, a period it may not be in, a
     * stretch only others may be in, a break placed on it), and what they require because of them that cannot be
     * ([UserRules.Outputs.unmetMillis]).
     */
    private fun timeAgainst(state: SchedulerState, plan: Filled, nowMillis: Long): Long {
        val read = plan.read
        val runs = plan.panels.filter { isPlanRun(it) && it.endEpochMillis > nowMillis }
        val until = runs.maxOfOrNull { it.endEpochMillis } ?: return read.unmetMillis
        val asking =
            read.periods + plan.breaks + TreeConstraints.refusalsUnder(state, read.periods) + companionPeriods(read.periods + plan.breaks, state.periodKindConfig)
        // (one after the other, none over another)
        val windows = ScheduleFill.windowsFor(asking, planTasksOf(state, nowMillis).map { withItsPeriods(it, state) }, nowMillis, until)
        return read.unmetMillis +
            runs.sumOf { run ->
                var i = windows.binarySearchBy(run.startEpochMillis) { it.endMillis!! }.let { if (it < 0) -it - 1 else it + 1 }
                var against = 0L
                while (i < windows.size && windows[i].startMillis < run.endEpochMillis) {
                    val window = windows[i++]
                    if (!window.allows(run.taskId!!)) against += minOf(window.endMillis!!, run.endEpochMillis) - maxOf(window.startMillis, run.startEpochMillis)
                }
                against
            }
    }

    /** [task] as the user's rules leave it: a period they put it in, or put with it, does not turn it away ([UserRules.periodsOfTasks]). */
    private fun withItsPeriods(task: PlanTask, state: SchedulerState): PlanTask =
        UserRules.periodsOfTasks(state).whole[task.id]?.let { kinds -> task.copy(resilience = task.resilience + kinds.associateWith { 1.0 }) } ?: task

    /** How far back the user's rules read the line: a day, so `l` of what crosses the chip is found. */
    private const val USER_RULES_LOOKBACK_MILLIS: Long = 24L * 60 * 60 * 1000

    /**
     * The line as the user's rules read it ([UserRules.Item]): the task blocks, what was lived and banked of the tasks they
     * name, and the periods (by their element's name) with the ones each brings, over a day back to [untilMillis]: the breaks
     * the line entered ([frozen]) with them. A "no B" a removal left is the user's `no "B"`. [livedUntilMillis]: where the chip
     * is, when what is behind it is read from [nowMillis] on. [works]: whose work is read. A block is at the percentage the
     * calendar draws it at ([WidthShares]): two the user made share the width are not each at 100 %.
     */
    internal fun userRulesItems(
        state: SchedulerState,
        panels: List<TaskPanel>,
        periods: List<RestrictivePeriod>,
        nowMillis: Long,
        untilMillis: Long,
        frozen: FrozenScreenBreaks? = null,
        livedUntilMillis: Long = nowMillis,
        works: (TaskId) -> Boolean = { true },
        /** The runs already laid, by their ids ([UserRules.Item.laid]). */
        laid: Set<String> = emptySet(),
    ): List<UserRules.Item> {
        val from = nowMillis - USER_RULES_LOOKBACK_MILLIS
        val lived =
            if (frozen == null || !UserRules.readsBreaks(state)) emptyList()
            else takenScreenBreakPanels(state.screenBreaks, from, livedUntilMillis, frozen, panels).map(::screenBreakPeriod)
        val out = ArrayList<UserRules.Item>()
        for (id in UserRules.tasksRead(state)) {
            val task = state.tasks[id]?.takeIf { works(id) } ?: continue
            for (r in task.record) {
                if (r.endEpochMillis > from && r.startEpochMillis < livedUntilMillis) {
                    out += UserRules.Item(task.title, r.startEpochMillis, minOf(r.endEpochMillis, livedUntilMillis), usersEdit = false, taskId = id)
                }
            }
        }
        val blocks = panels.filter { it.taskId != null && !it.isRestrictivePeriod && !it.chore && it.endEpochMillis > from && it.startEpochMillis < untilMillis }
        val shares = WidthShares.of(blocks)
        for (panel in blocks) {
            val task = state.tasks[panel.taskId] ?: continue
            fun item(start: Long, end: Long, presence: Double) =
                UserRules.Item(task.title, start, end, usersEdit = isUsersEdit(panel), presence = presence, taskId = task.id, laid = panel.id in laid)
            val shared = shares[panel.id]
            if (shared == null) out += item(panel.startEpochMillis, panel.endEpochMillis, panel.presence ?: 1.0)
            else for (s in shared) out += item(s.span.startEpochMillis, s.span.endEpochMillis, s.percentage)
        }
        // (what a period the user stated brings is there by their word too)
        val brought =
            companionPeriods(periods + lived, state.periodKindConfig) +
                companionPeriods(periods.filter { it.manual }, state.periodKindConfig).map { it.copy(manual = true) }
        for (p in periods + lived + brought) {
            if (p.endMillis <= from || p.startMillis >= untilMillis) continue
            val refusedTask = PeriodKinds.refusedTaskOf(p.kind)
            val refusedPeriod = PeriodKinds.refusedPeriodOf(p.kind)
            out +=
                when {
                    refusedTask != null -> {
                        val id = TaskId(refusedTask)
                        val title = state.tasks[id]?.title ?: continue
                        UserRules.Item(title, p.startMillis, p.endMillis, usersEdit = true, present = false, taskId = id)
                    }
                    refusedPeriod != null ->
                        UserRules.Item(UserRules.elementOfKind(refusedPeriod), p.startMillis, p.endMillis, usersEdit = true, present = false)
                    else -> UserRules.Item(UserRules.elementOfKind(p.kind), p.startMillis, p.endMillis, usersEdit = p.manual)
                }
        }
        return out.sortedWith(compareBy({ it.startMillis }, { it.element }, { it.endMillis }))
    }

    /**
     * R96: *"If a result cannot be computed in reasonable time, the edit is refused and a pop-up tells the user that
     * something is wrong with the rules."* *"The project defines what "reasonable" is, to keep determinism"*: for an edit, this many
     * steps of the rules' evaluation ([org.example.project.scheduler.ruleline.RulesWork]), the same on every device.
     * Measured on 2026-12-27: 200 to 1,900 steps a millisecond on the desktop, so a fifth of a second for most rules and one at
     * the worst; no edit of the random accounts under rules asked for 11,000.
     */
    const val EDIT_RULES_WORK: Long = 200_000L

    /** How far ahead of the chip an edit's result is computed for R96: the day the rules' refusal looks at too. */
    const val EDIT_RULES_HORIZON_MILLIS: Long = 24L * 60 * 60 * 1000

    /**
     * R96: **whether the user's rules compute their result on [state]'s line within [limit]** — the line as the break
     * machine reads it (the user's blocks and periods, the nights), over [EDIT_RULES_HORIZON_MILLIS] ahead of
     * [nowMillis]: null, or what they exceeded. Null for an account with no rules of its own (the default rules are hand-written and bounded).
     */
    fun userRulesTooSlow(
        state: SchedulerState,
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
        limit: Long = EDIT_RULES_WORK,
    ): org.example.project.scheduler.ruleline.TimedTooSlow? {
        if (state.userRules.isBlank()) return null
        val untilMillis = nowMillis + EDIT_RULES_HORIZON_MILLIS
        val panels = PanelRepeats.expand(state, nowMillis - USER_RULES_LOOKBACK_MILLIS, untilMillis, timeZone, statedPanels(state))
        val periods =
            restrictivePeriodsOf(withoutLaidAgain(panels, nowMillis), state.periodKindConfig) + projectedSleepPeriods(state, nowMillis, untilMillis, timeZone)
        val items = userRulesItems(state, panels, periods, nowMillis, untilMillis)
        return UserRules.tooSlow(state, items, nowMillis, untilMillis, DynamicPeriods.MODE_AT_SCREEN, limit)
    }

    /**
     * `docs/scheduler/scheduler requirements.md`: *"A set of rules that is impossible to satisfy is refused."* How far
     * each total of time of [state]'s rules can go from [nowMillis]: what was lived of it, plus every stretch ahead where
     * one of its tasks may run as the plan sees it — sleep, a period barring them, another task's pre-placed block taken
     * off. The fill's own inputs and model, with no search ([ScheduleFill.quantityMost]). The environment is built to
     * [QUANTITY_MOST_HORIZON_MILLIS] at most; past it every instant counts (a bound that never refuses wrongly).
     */
    fun quantityMost(state: SchedulerState, nowMillis: Long, timeZone: TimeZone = TimeZone.currentSystemDefault()): List<Pair<PlanQuantity, Long>> {
        val quantities = TimeTotals.quantitiesOf(state, nowMillis, timeZone)
        if (quantities.isEmpty()) return emptyList()
        val horizon = minOf(quantities.maxOf { it.toMillis }, nowMillis + QUANTITY_MOST_HORIZON_MILLIS).coerceAtLeast(nowMillis + 1)
        var out: List<Pair<PlanQuantity, Long>>? = null
        fillScheduleUninstrumented(
            state, nowMillis, timeZone, horizonMillis = horizon,
            keepExistingUntilMillis = null, tpMode = DynamicPeriods.MODE_AT_SCREEN, repeatBeyondMillis = horizon,
            quantityMostSink = { out = it },
        )
        return out ?: quantities.map { it to it.servedMillis + (it.toMillis - maxOf(nowMillis, it.fromMillis)).coerceAtLeast(0L) }
    }

    /** How far ahead [quantityMost] builds the environment: two weeks; past it every instant counts. */
    const val QUANTITY_MOST_HORIZON_MILLIS: Long = 14L * 24 * 60 * 60 * 1000

    /**
     * [fillSchedule]'s body. Split out only so the fill can be timed as one section without a `return@measure`
     * on every one of its exits — docs/invariants/scheduler.md's rule is that a re-plan happens on a rule change and never on a
     * tick, and this section is how that is checked rather than assumed.
     */
    private fun fillScheduleUninstrumented(
        stateIn: SchedulerState,
        nowMillis: Long,
        timeZone: TimeZone,
        horizonMillis: Long,
        keepExistingUntilMillis: Long?,
        tpMode: Int,
        ruleStateSink: ((List<String>) -> Unit)? = null,
        cycleSink: ((org.example.project.scheduler.model.ScheduleCycle?) -> Unit)? = null,
        adoptedPlacements: List<org.example.project.scheduler.model.RulePlacement>? = null,
        adoptedCycle: org.example.project.scheduler.model.ScheduleCycle? = null,
        /** Lay only the repetition of the rules already returned ([ScheduleFill.Input.unrollOnly]). */
        unrollOnly: Boolean = false,
        /** the instant schedule's decisions ([ScheduleFill.Input.instant]). */
        instant: Boolean = false,
        sameRules: Boolean = false,
        searchBudget: SearchBudget = SearchBudget.NONE,
        extraSeeds: List<List<org.example.project.scheduler.model.RulePlacement>> = emptyList(),
        searchSink: ((SearchReport, Double?) -> Unit)? = null,
        repeatBeyondMillis: Long = nowMillis + SCHEDULE_HORIZON_MILLIS,
        frozenBreaks: FrozenScreenBreaks? = null,
        /** (asked of the plan returned alone.) */
        idleSink: ((() -> List<TaskTimeRange>) -> Unit)? = null,
        noPast: Boolean = false,
        /** The runs the last pass planned and the breaks it placed, for the user's rules to read ([UserRules]); empty on the first. */
        userRulesPlanned: List<TaskPanel> = emptyList(),
        /**
         * R43: what the user's rules required of the plans earlier passes made and that is kept ([heldToUserRules]); and
         * where this fill's reading of the rules is handed, with the breaks it places.
         */
        userRulesHeld: List<RestrictivePeriod> = emptyList(),
        /** (true: the rules ask what the plan at hand was made for — nothing is left to fill.) */
        userRulesSink: ((UserRules.Outputs, List<RestrictivePeriod>) -> Boolean)? = null,
        /** Where the user left the plan in force empty, when this one goes on with it. */
        leftEmpty: List<TaskTimeRange> = emptyList(),
        /** Only how far each total of time can go ([quantityMost]): handed here, and the fill searches nothing. */
        quantityMostSink: ((List<Pair<PlanQuantity, Long>>) -> Unit)? = null,
        /** Those of [userRulesPlanned] this fill lays over, whatever it makes. */
        userRulesLaid: Set<String> = emptySet(),
        /** The lane laid over the plan already made ([laidOver]); null: the plan itself. */
        lane: LaneFill? = null,
    ): List<TaskPanel> {
        val horizon = maxOf(horizonMillis, nowMillis)
        // `docs/scheduler/scheduler requirements.md`: the pre-placed tasks and restrictive periods can be in infinite patterns.
        // The fill sees every occurrence over what it reads — the frozen past as far back as the lags are replayed,
        // and past its horizon as far as it searches — and keeps in its answer only those around the line
        // ([keepsOccurrence]): the rest are derived again wherever they are asked for.
        val state =
            stateIn.copy(
                panels = PanelRepeats.expand(
                    stateIn, nowMillis - SCHEDULE_PAST_LOOKBACK_CAP_MILLIS, horizon + REPEAT_SEARCH_MARGIN_MILLIS, timeZone,
                ),
            )
        fun keepsOccurrence(panel: TaskPanel): Boolean =
            !PanelRepeats.isOccurrence(panel) ||
                (panel.endEpochMillis > nowMillis - REPEAT_KEEP_BEHIND_MILLIS && panel.startEpochMillis < horizon)
        // Cut every non-pinned panel in [now, horizon]; keep fixed (pinned) panels, reminder tags (PRD
        // §14 — kept on the calendar though not obstacles, see isSchedulerFixed), and any panel entirely
        // outside the window — already past (end ≤ now) or, if the fill does not own it, beyond the horizon
        // (start > horizon; an auto panel there is the previous plan's and is cut too). Screen-break
        // and schedule-DERIVED (`sleep/{day}`) sleep panels are always cut and regenerated fresh below, so
        // they never accumulate — but MATERIALIZED past-sleep panels (PRD §17, allocated id) are a recorded
        // fact and kept, like the materialized Inactivity panels. The §17 wind-down periods
        // (`before-bed/{day}`) are derived from those same windows and are cut and regenerated with them.
        // The ids of the elapsed heads kept below — they are ordinary auto panels, so PRD §9's "two
        // consecutive auto panels of the same task are one block" has to see them beside the generated tail.
        val elapsedHeadIds = HashSet<String>()
        val kept = state.panels.mapNotNull { panel ->
            val survives = when {
                panel.screenBreak -> false
                panel.sleep -> !panel.id.startsWith("sleep/")
                panel.id.startsWith(BEFORE_BED_PANEL_ID_PREFIX) -> false
                // What the user's rules put on the line: read again below, ahead of the chip.
                isRuleLaid(panel) -> panel.endEpochMillis <= nowMillis
                else ->
                    // `side-dev/README.md`: EVERY restrictive period is kept, whatever its kind — the two
                    // built-in ones and the account's own alike, read through the single [TaskPanel.restrictiveKind].
                    isSchedulerFixed(panel) || panel.chore || (panel.isRestrictivePeriod && !isUnpinnedUsersPeriod(panel)) ||
                        panel.endEpochMillis <= nowMillis ||
                        // Beyond the horizon only what the fill does NOT own survives. An AUTO panel there is
                        // the previous plan's, laid under rules this fill may have replaced: kept, it sat in
                        // the state as the old answer, and when it happened to abut the new tail the next
                        // extension read it as materialized and kept it as definitive ([firstFreeMoment]).
                        // With the ten-minute goal floor a fill that stops short of an older plan is routine.
                        (panel.startEpochMillis > horizon && !panel.auto) ||
                        // An EXTENSION keeps the already-materialized head of the plan (see the parameter).
                        (keepExistingUntilMillis != null && panel.auto && panel.startEpochMillis < keepExistingUntilMillis)
            }
            when {
                survives -> panel
                // `side-dev/README.md` § *frozen past*: **"the schedule at t < $now line$ never changes as
                // $now line$ increases."** A task panel the line is standing IN is cut by the branch above
                // and the plan is regenerated from `now` — so without this its ELAPSED HEAD, work the app has
                // already told the user it was doing, silently disappears from the timeline on every re-plan
                // (and, because [pastPeriodsForTask] reads these same panels, from the frozen past the lags are
                // replayed from). It is not banked as a record either:
                // [org.example.project.scheduler.state.SchedulerReducer]'s advance banks a panel only once it
                // has wholly elapsed, precisely so an in-progress one stays a panel.
                //
                // So the head is KEPT, truncated at the line, and the tail alone is re-planned. **Whoever
                // placed the panel**: the branch above cuts an auto panel the fill owns and, exactly as
                // deliberately, a panel the user has just UNPINNED (PRD §8 — unpinning is what makes the
                // scheduler stop seeing it). The elapsed half of the second is the same frozen past as the
                // first's, and reading only `auto` here deleted it, which is the frozen-past rule breaking on
                // the one gesture that was asking the scheduler to re-plan.
                //
                // The kept head is an ordinary AUTO panel from here on, however it started: the next advance
                // banks it like any other, [mergeSameTaskPanels] fuses it back with the new panel when the
                // re-plan picks the same task again (it must carry the same `auto`/`pinned` to fuse), it is
                // behind the line so it is served history, never a pre-placed block, and it is no longer something the
                // user placed — so the calendar stops drawing it as one ([isUserPlaced]).
                !panel.chore && panel.taskId != null &&
                    panel.startEpochMillis < nowMillis && panel.endEpochMillis > nowMillis -> {
                    elapsedHeadIds += panel.id
                    panel.copy(id = panel.id, endEpochMillis = nowMillis, auto = true)
                }

                // A period the user unpinned, or a rule of theirs laid, that the line stands in: its elapsed head is the frozen past.
                (isUnpinnedUsersPeriod(panel) || isRuleLaid(panel)) && panel.startEpochMillis < nowMillis && panel.endEpochMillis > nowMillis ->
                    panel.copy(endEpochMillis = nowMillis)

                else -> null
            }
        }
        // The user's sleep windows. PRD §8: a sleep window IS an inactivity period — one labelled "Sleep" —
        // so, like every grey period, it is a period accepting NOBODY (see [blockedRegions] below). It is
        // still not an occupancy *obstacle*: a chunk crossing one suspends and resumes on the far side.
        // The search looks one decision window past the horizon (`docs/invariants/scheduler.md` § *Progressive
        // Calculation*), so the environment is built that far; what is emitted still stops at the horizon.
        val searchEnd = horizon + ScheduleOptimizer.searchMarginMillis(
            state.tasks.values.map { PlanTask(it.id, 0.0, it.minimumMinutes.toLong() * MILLIS_PER_MINUTE) },
        )
        val envSleepPanels = sleepPanels(state.sleep, nowMillis, searchEnd, timeZone)
        val sleepPanels = envSleepPanels.filter { it.startEpochMillis < horizon }
        // PRD §17 wind-down: **the hour before bed is covered by the period "before bed"**. It is an ordinary
        // restrictive period of its own kind ([PeriodKinds.BEFORE_BED]) — the hour stays empty because every
        // task's default resilience to that kind is `0`, and a task given a value above zero works through it.
        // Derived from the same schedule the sleep windows are, and regenerated with them.
        val envBeforeBedPanels = beforeBedPanels(state, nowMillis, searchEnd, timeZone, tpMode)
        val beforeBedPanels = envBeforeBedPanels.filter { it.startEpochMillis < horizon }
        // User rule 2026-11-16: the rule state at `now` — each weight and minimum given as a formula read at the line.
        // User 2026-12-09 (replacing 2026-12-05's "ignored"): an incoherent goal is read at its version before, the others as they are
        // ([FormulaCoherence.read], where the goals are read) — every task is scheduled.
        val lanes = TaskLanes.of(state)
        val leaves = lane?.tasks ?: mainLeaves(state)
        val priorities = lane?.shares ?: absoluteTaskPriorities(state, nowMillis)
        // Whether a block of [taskId] is in the way of what this fill lays: not where it is in a lane of its own.
        val laneHere = lane?.tasks?.first()?.let { lanes?.laneOf(it) } ?: TaskLanes.MAIN
        fun inTheWay(taskId: TaskId?): Boolean = lanes == null || taskId == null || lanes.laneOf(taskId).let { it == null || it == laneHere }
        val keptIds = kept.mapTo(HashSet()) { it.id }
        val working = state.copy(panels = kept)

        // `docs/scheduler_score.md` § *Ties*: (highest absolute priority, then title). The search takes the first
        // candidate on a tie, so handing it this order IS the tie-break.
        val tieBreak =
            compareByDescending<TaskId> { priorities[it] ?: 0.0 }.thenBy { working.tasks[it]?.title.orEmpty() }
        val ordered = leaves.sortedWith(tieBreak)
        val minimumMillisOf = ordered.associateWith { id ->
            ((working.tasks[id]?.let { minimumMinutesAt(working, it, nowMillis) } ?: 0.0) * MILLIS_PER_MINUTE).roundToLong()
        }
        val orderedIds = ordered.toHashSet()
        val userGoals = UserGoals.of(working)
        val planTasks =
            ordered.map {
                PlanTask(
                    id = it,
                    priority = priorities[it] ?: 0.0,
                    minimumMillis = minimumMillisOf[it] ?: 0L,
                    // `side-dev/README.md`: the ONE thing that says where a task may run and at what share.
                    resilience = working.tasks[it]?.resilience.orEmpty(),
                    // § *Sets of tasks*: what an hour of it counts as for the others.
                    credits = fulfilmentCredits(working.tasks, it, orderedIds),
                ).let { p -> UserGoals.applyTo(working, userGoals, p) }
            }

        // PRD §6: hand the RULE STATE this fill read to whoever asked for it, spelled with the titles it
        // already has. What the fill answers with it is described from the returned panels, in [fillSchedule].
        ruleStateSink?.invoke(LazyLines { planTasks.map { describePlanRule(it, working.tasks[it.id]?.title.orEmpty()) } })
        // --- `side-dev/README.md` § *3 Dynamic Restrictive Period*: where the three fall.
        //
        // They are placed by the recurrence bars ([DynamicPeriods]) over the environment they interrupt, so
        // the environment has to be built first: the standing restrictive periods (the user's own, the §17
        // sleep windows) reaching back one lookback behind the now-line, and the pre-placed task blocks — a pre-placed task IS a task, so an hour of
        // it is not a rest and bars nothing. It is [breakEnvironment]'s, built out of the panels
        // this fill is keeping rather than out of `state.panels`.
        //
        // Bounded by THIS fill's [horizon], not by the fixed 168h default: a fill for a short horizon must
        // not project a week of breaks it will then carry in `panels`, and a DISPLAY fill for a far week
        // must project across it.
        // The ONE funnel ([breakEnvironment]) the calendar, the cue sweep and the banking ask too — so the breaks
        // this plan is built around are the breaks the calendar draws, however far out it looks.
        // (an extension keeps its head: the runs there are known before any other)
        val planned = userRulesPlanned.ifEmpty { if (keepExistingUntilMillis == null) emptyList() else kept.filter { isPlanRun(it) && it.endEpochMillis > nowMillis } }
        val breakEnv =
            breakEnvironment(
                state, nowMillis, searchEnd, timeZone, tpMode, frozenBreaks, planTasks, planned = planned, held = userRulesHeld,
            )
        val dynamicBase = breakEnv.periods
        val dynamicBlocks = breakEnv.blocks
        val pulledBack = ArrayList<UserRules.PulledBack>()
        val envSidePanels =
            screenBreakPanels(
                screenBreaks = state.screenBreaks,
                nowMillis = nowMillis,
                horizonMillis = searchEnd,
                basePeriods = dynamicBase,
                mode = tpMode,
                frozen = frozenBreaks,
                pulledBack = pulledBack,
            )
        val sidePanels = envSidePanels.filter { it.startEpochMillis < horizon }
        // **A due break the mode keeps out of the chip obstructs nothing** ([isDraggedScreenBreak]): it is right after the
        // chip, `(t_p, t_p + d]`, at every position of the chip, so no instant of the timeline is ever inside it. Planned
        // around as a fixed block, it left the plan the single millisecond `[t_p, t_p + 1)` before it, and the whole stretch
        // the line then went through with nobody (reported on account 3). It is still drawn, and its rules still count it as
        // due; only [restrictions] loses it, so the plan runs straight through.
        //
        // **The plan is built around the breaks of the PROBABLE path** ([breaksTheLineWillMeet], user rule 2026-12-01):
        // the breaks the calendar draws, so the big scheduler's work goes to the path that is likely.
        // [breaksTheLineWillMeet] over the same span, environment, mode and record: the breaks just drawn less the one the
        // line drags — read off them rather than predicted a second time (R86: the prediction was a quarter of a fill).
        val obstructingSidePanels = envSidePanels.filterNot(::isDraggedScreenBreak)

        // --- the RESTRICTIVE PERIODS, past AND future:
        // the score measures the frozen past against them and reads a deprivation's influence on both sides of it.
        //
        // Every restriction on the timeline is one object — a start, an end and a KIND — and every task's behaviour
        // inside one is its own resilience to that kind ([Task.resilience]). A stretch nobody may run in is simply
        // not on the score's schedulable clock, which is what makes a break or a night suspend a run rather than
        // cut it (PRD §15/§17) without a rule of its own.
        // **The constraints of the task tree** ([TreeConstraints], `docs/general/DAG.md`): only a leaf is
        // planned, so a block of a task that has sub-tasks is not one the plan goes around — it asks for one of them
        // there. Like any block the user placed, the night and its hour give way to it where it refuses them — and to the
        // removal of a period, where they or what they carry were taken away.
        val placedParents =
            kept.filter { p -> isSchedulerFixed(p) && !p.chore && !p.isRestrictivePeriod && p.taskId?.let { !isLeafTask(state, it) } == true }
        val nights =
            giveWayToPlacedTasks(
                envSleepPanels + envBeforeBedPanels, state.periodKindConfig,
                placedTasks = placedParents, tasks = TreeConstraints.tasksInPeriods(state), removals = kept,
            )
        // The user's periods, less what an older build's line crossed of them ([afterCrossings]).
        val periodPanels =
            afterCrossings(kept.filter { it.isRestrictivePeriod }, state.periodCrossings, state.periodKindConfig) +
                nights + obstructingSidePanels
        fun ownOf(panels: List<TaskPanel>) =
            panels.map { panel ->
                screenBreakPeriod(panel).let { if (panel.screenBreak) it else it.copy(manual = isUserStated(panel)) }
            }
        // (what the rules put with a run kept nobody out, and deprived nobody)
        val (withRuns, periodsInForce) = periodPanels.partition(::isBroughtByRules)
        val periodOwn = ownOf(periodsInForce)
        // The user's rules (`UserRules`): read on the line as this fill sees it, what they require joins the periods and
        // the pre-placed blocks — the generated script's, laid again at every plan ([withRuleLaid]).
        val userRuleOutputs =
            if (state.userRules.isBlank()) UserRules.Outputs()
            else {
                val line = userRulesItems(state, kept + userRulesPlanned.filterNot { it.screenBreak }, periodOwn + ownOf(withRuns), nowMillis, searchEnd, frozenBreaks, laid = userRulesLaid)
                UserRules.outputs(
                    state, line, nowMillis, searchEnd, tpMode, pulledBack,
                    unplanned = breakEnv.unplanned?.let { userRulesItems(state, emptyList(), it, nowMillis, searchEnd) },
                ).let { if (breakEnv.paused.isEmpty()) it else it.copy(periods = it.periods + breakEnv.paused, withdrawn = it.withdrawn + breakEnv.paused) }
            }
        // Who does not need the eyes, where the account has somebody: in the breaks ([InTheBreaks]), and alone on the line where a
        // mode keeps the others out of the chip.
        val offScreen =
            if (!state.automaticSchedule || !hasLeafOffScreen(state)) emptyList()
            else planTasks.map { withItsPeriods(it, state) }.filter { it.resilienceFor(PeriodKinds.NO_SCREEN) > 0.0 }
        val restsKept =
            if (offScreen.isEmpty() || !plannedWithoutEyes(tpMode) || searchEnd <= nowMillis) emptyList()
            else listOf(RestrictivePeriod(nowMillis, searchEnd, PeriodKinds.NO_SCREEN))
        // (and as if the mode lasted, like the rest above: it is planned again when it changes)
        val askedByMode =
            tasksOfMode(state, tpMode)?.takeIf { searchEnd > nowMillis }
                ?.let { listOf(RestrictivePeriod(nowMillis, searchEnd, PeriodKinds.ONLY_TASKS, ChipMode.label(tpMode), only = OnlyTasks(it))) }.orEmpty()
        if (userRulesSink?.invoke(userRuleOutputs, obstructingSidePanels.map(::screenBreakPeriod) + restsKept) == true) return emptyList()
        if (leaves.isEmpty()) {
            return (kept + sidePanels + sleepPanels + beforeBedPanels).filter(::keepsOccurrence).sortedBy { it.startEpochMillis }
        }
        fun goingWithItsPeriods(task: PlanTask): PlanTask = withItsPeriods(task, state)
        fun restricting(own: List<RestrictivePeriod>): List<RestrictivePeriod> =
            (
                own +
                    // The companions each period's kind carries, and — the layers' own definition — a
                    // computer-layer period overlapping a phone-layer one IS a no-screen period. Taken in the one
                    // place ([companionPeriods]).
                    companionPeriods(own, state.periodKindConfig) +
                    // What a removal of a task takes away with it, and what a block of one that has sub-tasks asks for.
                    TreeConstraints.refusalsUnder(state, own) +
                    placedParents.mapNotNull { p ->
                        val leaves = TreeConstraints.leavesUnder(state, p.taskId ?: return@mapNotNull null)
                        RestrictivePeriod(p.startEpochMillis, p.endEpochMillis, PeriodKinds.ONLY_TASKS, p.title, only = OnlyTasks(leaves))
                    } +
                    // A block of a task of another lane asks here for what it needs.
                    (if (lanes == null) emptyList() else kept.mapNotNull { p ->
                        if (!isSchedulerFixed(p) || p.chore || p.isRestrictivePeriod || inTheWay(p.taskId)) return@mapNotNull null
                        lanes.standsFor(p.taskId!!, laneHere)?.let { RestrictivePeriod(p.startEpochMillis, p.endEpochMillis, PeriodKinds.ONLY_TASKS, p.title, only = OnlyTasks(setOf(it))) }
                    })
                ).filter { it.kind.isNotEmpty() && it.endMillis > it.startMillis }
        val standingRestrictions = restricting(periodOwn + userRuleOutputs.periods + userRulesHeld + restsKept + askedByMode)

        // --- where placement starts. An EXTENSION keeps the head already materialized: it is part of the
        // continuation the rules gave, so it is replayed as served time, never re-planned and never treated as a
        // pre-placed task (a pre-placed task deprives the others; the scheduler's own plan does not).
        val keptHead =
            if (keepExistingUntilMillis == null) emptyList()
            else kept.filter {
                it.auto && !it.pinned && !it.chore && it.taskId != null && it.id !in elapsedHeadIds &&
                    it.endEpochMillis > nowMillis && it.startEpochMillis < keepExistingUntilMillis &&
                    it.startEpochMillis <= horizon && !it.isRestrictivePeriod
            }
        val startMillis = maxOf(nowMillis, lane?.startMillis ?: nowMillis, keptHead.maxOfOrNull { it.endEpochMillis } ?: nowMillis).coerceAtMost(horizon)
        // *"the timeline is infinite
        // forward and backward"*. How far back is not a wall-time constant — it is four of the longest task window
        // `Theta`, measured on the schedulable clock, so a task rare enough to need a month of it gets one
        // ([ScheduleFill.pastLookbackMillis] holds the whole rule and its reasons).
        val scoreFrom = if (noPast) nowMillis else nowMillis - ScheduleFill.pastLookbackMillis(
            tasks = planTasks,
            periods = standingRestrictions,
            nowMillis = nowMillis,
            windows = SCHEDULE_PAST_LOOKBACK_WINDOWS,
            floorMillis = SCHEDULE_PAST_LOOKBACK_FLOOR_MILLIS,
            capMillis = SCHEDULE_PAST_LOOKBACK_CAP_MILLIS,
        )

        // --- the pre-placed tasks: the user's pinned panels, past and future.
        val parentIds = placedParents.mapTo(HashSet()) { it.id }
        val pinnedBlocks =
            kept.asSequence()
                .filter { isSchedulerFixed(it) && !it.chore && !it.isRestrictivePeriod && it.id !in parentIds && inTheWay(it.taskId) }
                .filter { it.endEpochMillis > scoreFrom && it.startEpochMillis < searchEnd }
                .map { PlanBlock(it.taskId, it.startEpochMillis, it.endEpochMillis) }
                .plus(userRuleOutputs.blocks.asSequence().filter { inTheWay(it.taskId) })
                .filter { it.endMillis > it.startMillis }
                .sortedBy { it.startMillis }
                .toList()

        // --- the frozen past: what every task has been served, merged per task so a record and the auto panel
        // that banked it count once, plus the kept head of an extension.
        val pastBlocks =
            ordered.flatMap { id ->
                mergeOccupied(pastPeriodsForTask(working, id, nowMillis))
                    .map { PlanBlock(id, maxOf(it.startEpochMillis, scoreFrom), minOf(it.endEpochMillis, nowMillis)) }
                    .filter { it.endMillis > it.startMillis }
            }
        // A block of a task from before it had sub-tasks, where it is behind the line and none of them ran: that work was
        // the task's own, and nobody else's time to have used.
        val parentsPast =
            if (placedParents.isEmpty()) emptyList()
            else mergeOccupied(pastBlocks.map { TaskTimeRange(it.startMillis, it.endMillis) }).let { lived ->
                placedParents.flatMap { p ->
                    val past = TaskTimeRange(maxOf(p.startEpochMillis, scoreFrom), minOf(p.endEpochMillis, nowMillis))
                    if (past.endEpochMillis <= past.startEpochMillis) emptyList()
                    else subtractRegions(listOf(past), lived).map { PlanBlock(p.taskId, it.startEpochMillis, it.endEpochMillis) }
                }
            }
        // What was served up to where this fill starts: the past, and — on an extension — the kept head, WITH the
        // pre-placed tasks inside it. Replayed without them, a pre-placed task between the line and the fill's start read
        // as its owner not served where its target is the whole of the time, a deficit of the block's length: the fill
        // then served that task far over its share right after, and the next fill, reading the block as served, found it
        // as far ahead and left time to nobody to bring it back (2026-11-18, the long simulations' week 1: a 0.7 % task
        // given 125 min after its 117-min block, then 136 min left to nobody, `ExtensionHeadBlocksTest`).
        val history =
            pastBlocks + (
                keptHead.map { PlanBlock(it.taskId, maxOf(it.startEpochMillis, nowMillis), minOf(it.endEpochMillis, startMillis)) } +
                    pinnedBlocks.filter { it.taskId != null }.map { PlanBlock(it.taskId, maxOf(it.startMillis, nowMillis), minOf(it.endMillis, startMillis)) }
                ).filter { it.endMillis > it.startMillis }

        // --- who is in the breaks: the plan goes around them, and what each task will have there counts for it.
        val passing = PeriodKinds.BREAK_KINDS.first()
        fun spansOf(panels: List<TaskPanel>) = if (offScreen.isEmpty()) emptyList() else panels.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
        val inPassing = spansOf(obstructingSidePanels.filter { it.restrictiveKind == passing })
        val inLasting = spansOf(obstructingSidePanels.filter { it.restrictiveKind != passing })
        val restrictions = standingRestrictions + InTheBreaks.open(inPassing + inLasting, pinnedBlocks, nowMillis).map { RestrictivePeriod(it.startEpochMillis, it.endEpochMillis, PeriodKinds.INACTIVITY) }
        val stretches = InTheBreaks.stretches(inPassing, inLasting, pinnedBlocks, standingRestrictions, offScreen, startMillis)
        val offScreenIds = offScreen.mapTo(HashSet()) { it.id }
        val offScreenHead = (keptHead + kept.filter { it.id in elapsedHeadIds }).filter { it.taskId in offScreenIds }.map { PlanBlock(it.taskId, it.startEpochMillis, it.endEpochMillis) }
        val inThem =
            if (stretches.isEmpty()) emptyList()
            else {
                val plannedOff = planned.filter { it.taskId in offScreenIds && it.startEpochMillis >= startMillis }
                val given = stretches.map { TaskTimeRange(it.startMillis, it.endMillis) }
                InTheBreaks.chosen(
                    stretches,
                    pastBlocks.filter { it.taskId in offScreenIds } + offScreenHead.filter { it.startMillis >= nowMillis } +
                        plannedOff.filterNot(::isBreakFiller).flatMap { p ->
                            subtractRegions(listOf(TaskTimeRange(p.startEpochMillis, p.endEpochMillis)), given).map { PlanBlock(p.taskId, it.startEpochMillis, it.endEpochMillis) }
                        },
                    there = if (adoptedPlacements == null) emptyList() else plannedOff.map { PlanBlock(it.taskId, it.startEpochMillis, it.endEpochMillis) },
                )
            }

        // PRD §7 "Switch task" and PRD §13 "start this task now" are the README's alternative schedule put to use:
        // the refused task may not be the first run, the requested one must be. Both are about the line itself, so
        // an extension (which starts past the kept head) carries neither.
        val refusedHere = if (noPast) null else liveForcedSwitchTask(state.forcedSwitch, pastBlocks, nowMillis)
        val forcedStartTask = if (noPast) null else liveForcedStartTask(state.forcedStart, pastBlocks, nowMillis)

        // --- the rule state: `R(now)` and, where a formula moves it over this fill, the timeline the fill walks
        // (every stretch is placed under the rule state
        // in force THERE; user rule 2026-11-16, the formulas of the instant).
        val timeline = if (lane == null && ruleStateChangesWithin(state, nowMillis, searchEnd)) FormulaTimeline(state, ordered, ::goingWithItsPeriods) else null
        val ruleState = timeline?.at(startMillis) ?: planTasks.map(::goingWithItsPeriods)

        // `docs/scheduler_score.md` § *Degradation*: the plan this re-plan replaces competes with the search, re-scored
        // under the rules in force now — so a re-plan never returns a continuation worse than the one on screen. An
        // extension keeps its head and has nothing of its own to compete with.
        val previousPlan =
            if (keepExistingUntilMillis != null || adoptedPlacements != null) emptyList()
            else planInForce(state, nowMillis)
        val seeds = (listOf(previousPlan) + extraSeeds).filter { it.isNotEmpty() }

        val fillInput =
                ScheduleFill.Input(
                    startMillis = startMillis,
                    horizonMillis = horizon,
                    lookbackMillis = startMillis - scoreFrom,
                    ruleState = ruleState,
                    periods = restrictions,
                    blocks = if (parentsPast.isEmpty()) pinnedBlocks else (parentsPast + pinnedBlocks).sortedBy { it.startMillis },
                    history = history,
                    forcedFirst = forcedStartTask.takeIf { startMillis == nowMillis },
                    refusedFirst = refusedHere.takeIf { startMillis == nowMillis },
                    cycle = adoptedCycle ?: state.scheduleCycle.takeIf { keepExistingUntilMillis != null },
                    adopted = adoptedPlacements,
                    // The limit on how far the rules are searched is the materialization ceiling: past it they repeat.
                    repeatBeyondMillis = repeatBeyondMillis,
                    searchUntilMillis = searchEnd,
                    seeds = seeds,
                    budget = searchBudget,
                    ruleStates = timeline,
                    unrollOnly = unrollOnly,
                    // The result without the past is joined at the line when the plan is MADE; an extension (a kept head)
                    // joins where the plan in force was made ([GeneratedScript.plannedFromMillis]) and carries on everything since —
                    // what the line ran and the head — so x is decided once per plan, not again at every extension (which
                    // reset a task due every day or two before it was ever due, `ScheduleSimulationTest` 2026-12-19).
                    nowMillis = if (keepExistingUntilMillis == null) nowMillis
                    else state.script.plannedFromMillis.takeIf { !state.script.isInitial && it in scoreFrom..nowMillis } ?: nowMillis,
                    minimumWeight = state.minimumTimeWeight,
                    // `goals: MinimumTimes ≫ PresenceRatios` and its like: criterion 2's tier.
                    minimumTierOffset = UserGoals.minimumTierOffset(state),
                    // User 2026-12-09: the totals of time of the user's rules, kept by the search itself.
                    quantities = TimeTotals.quantitiesOf(working, nowMillis).let { all -> if (lanes == null) all else all.filter { q -> q.members.any { it in orderedIds } } },
                    instant = instant,
                    sameRules = sameRules,
                    leftEmpty = leftEmpty,
                    given = if (stretches.isEmpty()) emptyList() else offScreenHead.filter { it.endMillis > nowMillis } + inThem,
                )
        // Asked only how far the totals of time can go ([quantityMost]): the model the search builds, and no search.
        if (quantityMostSink != null) {
            quantityMostSink(fillInput.quantities.zip(ScheduleFill.quantityMost(fillInput)))
            return emptyList()
        }
        val filled = ScheduleFill.run(fillInput)
        cycleSink?.invoke(filled.cycle)
        // An extension keeps its head, and with it what the head left to nobody.
        idleSink?.invoke {
            // Where only what [userRulesHeld] keeps out would be at work with the eyes, the breaks left aside: the rules do not say
            // it of this plan, and the breaks have to read there what they did while it was made ([eyesRests]).
            val asked = ownOf(periodsInForce.filterNot { it.screenBreak }) + userRuleOutputs.periods
            fun withEyes(standing: List<RestrictivePeriod>): List<TaskTimeRange> {
                val eyes = leavesOnScreen(state)
                val without = ScheduleFill.windowsFor(restricting(standing), eyes, startMillis, searchEnd).filter { w -> eyes.none { w.allows(it.id) } }
                return subtractRegions(listOf(TaskTimeRange(startMillis, searchEnd)), mergeOccupied(without.map { TaskTimeRange(it.startMillis, it.endMillis ?: searchEnd) }))
            }
            val keptOut =
                if (userRulesHeld.isEmpty() || searchEnd <= startMillis) emptyList()
                else subtractRegions(withEyes(asked), withEyes(asked + userRulesHeld))
            val nobodys = mergeOccupied(filled.idle + keptOut)
            val pause = dynamicPeriodSpecs(state.screenBreaks).firstOrNull()?.takeIf { state.userRules.isNotBlank() }
                ?.let { it.durationMillis + InTheBreaks.LEAST_MILLIS + 2 * UserRules.EDGE_MILLIS } ?: 0L
            state.plannedIdle.mapNotNull { r ->
                TaskTimeRange(maxOf(r.startEpochMillis, nowMillis), minOf(r.endEpochMillis, startMillis))
                    .takeIf { it.endEpochMillis > it.startEpochMillis }
            } + mergeOccupied(nobodys + underPauses(nobodys, filled.placements.map { TaskTimeRange(it.startMillis, it.endMillis) }, pause))
        }
        searchSink?.invoke(filled.report, filled.cost)
        val placements = filled.placements

        var idCounter = 0
        fun nextAutoId(): String {
            while ("auto/$idCounter" in keptIds) idCounter++
            return "auto/${idCounter++}"
        }
        // No task is laid under a break that refuses it: such a stretch of a run is marked ([TaskPanel.heldAtLine]) and never
        // drawn ahead of the line ([atLine]).
        val breaksAhead = sidePanels.filter { it.screenBreak && it.endEpochMillis > nowMillis }
        val underBreaks = HashMap<TaskId, List<TaskTimeRange>>()
        // What the breaks ahead refuse a task is a function of which of their kinds refuse it ([periodRefuses]):
        // read once per such set, not once per task (R86: a tenth of an instant fill on a 336-task account).
        val breakKindsAhead by lazy { breaksAhead.map { it.restrictiveKind }.distinct() }
        val underBreaksByRefusal = HashMap<List<Boolean>, List<TaskTimeRange>>()
        fun heldAtTheLine(taskId: TaskId): List<TaskTimeRange> =
            if (breaksAhead.isEmpty()) emptyList()
            else underBreaks.getOrPut(taskId) {
                val task = working.tasks[taskId]
                underBreaksByRefusal.getOrPut(breakKindsAhead.map { periodRefuses(task, it, state.periodKindConfig) }) {
                    mergeOccupied(
                        breaksAhead.flatMap { band ->
                            breakRefusedRanges(band, task, state.periodKindConfig).mapNotNull { r ->
                                TaskTimeRange(maxOf(r.startEpochMillis, nowMillis), r.endEpochMillis)
                                    .takeIf { it.endEpochMillis > it.startEpochMillis }
                            }
                        },
                    )
                }
            }
        val fillers =
            InTheBreaks.laid(
                stretches, inThem,
                offScreenHead + placements.filter { it.taskId in offScreenIds }.map { PlanBlock(it.taskId, it.startMillis, it.endMillis) },
            ).filter { it.startMillis < horizon }
        var fillerCounter = 0
        fun nextFillerId(): String {
            while ("$BREAK_FILLER_ID_PREFIX$fillerCounter" in keptIds) fillerCounter++
            return "$BREAK_FILLER_ID_PREFIX${fillerCounter++}"
        }
        val generated =
            fillers.map { f ->
                TaskPanel(
                    id = if (f.alone) nextFillerId() else nextAutoId(), taskId = f.taskId, title = working.tasks[f.taskId]?.title.orEmpty(),
                    startEpochMillis = f.startMillis, endEpochMillis = f.endMillis, pinned = false, auto = true,
                )
            } + placements.map { p ->
                TaskPanel(
                    id = nextAutoId(),
                    taskId = p.taskId,
                    title = working.tasks[p.taskId]?.title.orEmpty(),
                    startEpochMillis = p.startMillis,
                    endEpochMillis = p.endMillis,
                    pinned = false,
                    auto = true,
                    alternativeTaskId = p.alternative,
                    alternativeSpans = p.alternativeSpans,
                    heldAtLine = clipSorted(heldAtTheLine(p.taskId), p.startMillis, p.endMillis, sorted = breaksAhead.isNotEmpty()),
                )
            } +
                // What the user's rules require of a task (`UserRules`, `TimeTotals`): the generated script's too, so laid
                // as the plan's own runs. The fill counted them as pre-placed (it plans around them) but a pre-placed
                // block of the USER's is a panel already, and these were none: a rule laying a task was never drawn.
                userRuleOutputs.blocks.mapNotNull { b ->
                    val id = b.taskId?.takeIf(::inTheWay) ?: return@mapNotNull null
                    val a = maxOf(b.startMillis, startMillis)
                    if (b.endMillis <= a) return@mapNotNull null
                    TaskPanel(
                        id = nextAutoId(),
                        taskId = id,
                        title = working.tasks[id]?.title.orEmpty(),
                        startEpochMillis = a,
                        endEpochMillis = b.endMillis,
                        pinned = false,
                        auto = true,
                        presence = b.presence.takeIf { it < 1.0 },
                        heldAtLine = clipSorted(heldAtTheLine(id), a, b.endMillis, sorted = breaksAhead.isNotEmpty()),
                    )
                }
        // PRD §9: two consecutive auto panels of the same task merge into one block. Screen-break and sleep
        // panels are added as-is (they split the run, so adjacent same-task pieces don't touch and stay apart).
        return (
            kept.filterNot { it.id in elapsedHeadIds } + sidePanels + sleepPanels + beforeBedPanels +
                mergeSameTaskPanels(kept.filter { it.id in elapsedHeadIds } + generated)
            ).filter(::keepsOccurrence).sortedBy { it.startEpochMillis }
    }

    /**
     * `side-dev/README.md` § *Alternative Schedules* **at the now-line**: *"the task that must be scheduled if
     * the task scheduled by the scheduler can't be scheduled now"*, read out of the rules the fill returned.
     *
     * `side-dev/scheduler.py`'s `Scheduler.alternative_at`, over the panel list this app's scheduler answers
     * with. The line may sit at the very edge of a break it pushes on, so the instant
     * [millis] itself is often inside a stretch nobody may run in: the question is then about the **next**
     * thing scheduled, not about the emptiness the line is standing in. Hence the two passes — the rule
     * covering the line first, then the first rule ahead of it.
     *
     * Null where the rules name nobody: an empty timeline, or a stretch only one task was allowed in. The
     * README's own use of the answer is [org.example.project.scheduler.model.ForcedTaskSwitch] (PRD §7
     * "Switch task"): refuse the scheduled task at [millis] and the re-plan starts this one there.
     */
    fun alternativeTaskAt(panels: List<TaskPanel>, millis: Long): TaskId? {
        val rules = panels.filter { it.auto && it.taskId != null && (it.alternativeTaskId != null || it.alternativeSpans.isNotEmpty()) }
            .sortedBy { it.startEpochMillis }
        rules.firstOrNull { it.startEpochMillis <= millis && millis < it.endEpochMillis }
            ?.let { return it.alternativeAt(millis) }
        return rules.firstOrNull { it.endEpochMillis > millis }?.alternativeTaskId
    }

    /**
     * PRD §9 / docs/invariants/scheduler.md trigger rule: **everything the plan is a function of, except `now`.**
     *
     * The scheduler is re-run only when this value changes — i.e. only when the user (or, through a pulled
     * remote snapshot, another device's user) changed something that can change the scheduling rules. Time
     * passing is deliberately NOT in it: the plan is a function from an instant to a task
     * (`side-dev/README.md`), so advancing the now-line only *consumes* it, and materializing more of its tail
     * is an extension ([fillSchedule]'s `keepExistingUntilMillis`), never a re-plan.
     *
     * What is in it: the tree that carries the priorities (lists, cells, weights), each schedulable leaf's
     * scheduling attributes (title, minimum time, on/off-screen, doable-during-break), the panels the fill
     * treats as input rather than output (pinned/user blocks, no-screen and inactivity periods — anything
     * [isRegeneratedPanel] says is NOT regenerated), the sleep schedule, the screen-break configuration and
     * anchors, and the PRD §7 automatic-schedule switch.
     *
     * What is deliberately NOT in it:
     * - the regenerated panels themselves — including them would make every fill re-trigger the next one;
     * - the **records**, which the schedule-advance banks continuously as auto panels elapse (docs/invariants/persistence.md's
     *   reconstructibility rule puts them on the derived side). A record edit that IS user-authored
     *   (`RemoveRecordPeriod`, work hidden under a period) counts itself in [SchedulerState.recordRewrites], which
     *   the engine watches beside this signature — it is never planned for inside its reducer.
     *
     * The weights' and minimums' **formulas** are in it with the tree (user rule 2026-11-16): the plan is NOT a function
     * of `now` through them, every stretch being placed under the rule state in force there (`ScheduleFill.run`), so
     * time passing never re-plans.
     *
     * **It is PERSISTED** ([GeneratedScript.signature]) and compared across launches ([planHoldsAtLaunch]), so it
     * must hash only values whose hash is the same in every process: strings, numbers, booleans and collections
     * or data classes of them. An enum's hash is its identity and differs per run — hashing one here would make
     * every launch read as a rule change, which is the re-plan of unchanged rules this exists to prevent.
     */
    fun schedulingSignature(state: SchedulerState): Int {
        var result = if (state.automaticSchedule) 1 else 0
        result = 31 * result + state.sleep.hashCode()
        result = 31 * result + state.screenBreaks.hashCode()
        result = treeSignature(result, state.lists, state.cells, state.tasks)
        // User rule 2026-11-19: a presence ratio target evolution is a rule like the weights it moves.
        for (e in state.presenceEvolutions.sortedBy { it.id }) result = 31 * result + e.hashCode()
        for (panel in state.panels.filterNot(::isRegeneratedPanel).sortedBy { it.id }) {
            result = 31 * result + panel.id.hashCode()
            result = 31 * result + (panel.taskId?.value?.hashCode() ?: 0)
            result = 31 * result + panel.startEpochMillis.hashCode()
            result = 31 * result + panel.endEpochMillis.hashCode()
            // The panel's KIND, not the two legacy flags: a period of `before bed` or of a kind the account
            // defined restricts the plan exactly as the two named ones do, and read off the flags it was
            // indistinguishable from a task panel — so re-kinding one re-plans nothing.
            result = 31 * result + panel.restrictiveKind.hashCode()
            result = 31 * result + (if (panel.pinned) 1 else 0)
            // A period the user unpinned is the plan's to remove (`calendar requirements.md`): the plan is made again.
            if (panel.periodUnpinned) result = 31 * result + 7
            // Its pattern: a period or a block that starts or stops recurring restricts the plan differently.
            result = 31 * result + (panel.repeat?.hashCode() ?: 0)
            // The percentage it is on the line at, which the rules read (one never stated hashes as it always did).
            panel.presence?.let { result = 31 * result + it.hashCode() }
        }
        // A pattern whose first occurrence is covered restricts the plan by the others ([TimelineLevels.isPattern]).
        for (h in state.hiddenPanels.filter { !it.record && it.panel.repeat != null }.sortedBy { it.id }) {
            result = 31 * result + listOf(
                h.id, h.panel.taskId?.value, h.panel.startEpochMillis, h.panel.endEpochMillis, h.panel.restrictiveKind, h.panel.pinned, h.panel.periodUnpinned, h.panel.repeat, h.panel.presence,
            ).hashCode()
        }
        // The period edit window's combination rules: a period that starts or stops carrying a kind restricts the
        // plan differently (an account at the defaults hashes as it always did). Not the styles — a period's DRAWING
        // is paint, and re-planning on it would be a re-plan of unchanged rules.
        if (state.periodCombinations != PeriodKinds.DEFAULT_COMBINATIONS) {
            for (rule in state.periodCombinations) {
                result = 31 * result + PeriodFormula.describe(rule.condition).hashCode()
                result = 31 * result + PeriodFormula.describe(rule.then).hashCode()
            }
        }
        // The balance of the score's two criteria: another balance is another best plan (an account at the default
        // hashes as it always did).
        if (state.minimumTimeWeight != DEFAULT_MINIMUM_TIME_WEIGHT) result = 31 * result + state.minimumTimeWeight.hashCode()
        // The user's rules: another set is another plan (an account without any hashes as it always did).
        if (state.userRules.isNotBlank()) result = 31 * result + state.userRules.hashCode()
        // The tasks that are categories, their sub-lists and the priorities relative to them ([TaskLanes]).
        if (TaskLanes.any(state)) {
            for (c in state.elementCategories.sortedBy { it.id }) result = 31 * result + (c.parent + ">" + c.child).hashCode()
            for (m in state.categorySubLists.sortedBy { it.element }) result = 31 * result + (m.element + ">" + m.list).hashCode()
            for (p in state.categoryPriorities.sortedBy { it.id }) result = 31 * result + p.id.hashCode() + p.share.hashCode()
        }
        return result
    }

    /**
     * `docs/invariants/scheduler.md` § *When the plan is recomputed*: **a restart is not a rule change.** True when
     * the generated script [state] was loaded with was found for the rules [state] holds now
     * ([GeneratedScript.signature]), so the launch keeps it, and what it placed, and runs the generator again when it
     * asks for it; false when none was published, when the rules moved after the last one (an edit the app closed
     * inside the debounce of, a rule an older build or a pull changed). A task-tree transition the line crossed while
     * the app was closed is no reason: the plan was made under the rule state in force at every instant of it
     * (`ScheduleFill.run`), so it holds.
     */
    fun planHoldsAtLaunch(state: SchedulerState): Boolean =
        state.script.signature?.let { it == schedulingSignature(state) } ?: false

    /**
     * [state] — another device's, received — with [local]'s generated script and what it placed, where the rules are the
     * ones it was found for (`docs/scheduler/scheduler requirements.md`: *"The generated script is changed only when the
     * generator finds a new one or the user edits it"*). Where they are not, [state] with nothing of a plan made for other
     * rules ahead of the line, its script asking for a run at once — with the instructions the user wrote in it that still
     * wait, and what the calendar windows show until it is laid again ([GeneratedScript.carrying]). What [local]'s script
     * put behind the chip ([nowMillis]) stays all the same: the run under way as far as it was lived, and the periods the
     * user's rules laid there. Neither is on the wire, and another device's change is no edit of what was lived on this one —
     * but for what the rules put there because of an edit it made there ([RulesOnEdits.laidAfterPull]).
     */
    fun withScriptOf(state: SchedulerState, local: SchedulerState, nowMillis: Long): SchedulerState {
        val out = withPlanOf(state, local, nowMillis)
        val panels = RulesOnEdits.laidAfterPull(local, out, nowMillis)
        return if (panels === out.panels) out else out.copy(panels = panels)
    }

    private fun withPlanOf(state: SchedulerState, local: SchedulerState, nowMillis: Long): SchedulerState {
        val received = state.panels.mapTo(HashSet()) { it.id }
        if (local.script.isInitial || local.script.signature != schedulingSignature(state)) {
            val carried = state.script.carrying(local.script, local.script.chipMillis)
            val lived =
                local.panels.filter { (isRuleLaid(it) || isScheduledRun(it)) && (it.taskId == null || it.taskId in state.tasks) && it.id !in received }.mapNotNull { livedOf(it, nowMillis) }
            return if (lived.isEmpty() && carried === state.script) state else state.copy(panels = state.panels + lived, script = carried)
        }
        return state.copy(
            panels = state.panels + local.panels.filter { isRegeneratedPanel(it) && it.id !in received },
            scheduleCycle = local.scheduleCycle,
            plannedIdle = local.plannedIdle,
            script = local.script,
        )
    }

    /**
     * The part of [schedulingSignature] that reads one tree — the priority-carrying structure (lists,
     * cells, weights) plus each task's scheduling attributes. Shared by the live tree and by every dated
     * task tree, so a keyframe is watched on exactly the same fields as the tree on screen.
     */
    private fun treeSignature(
        seed: Int,
        lists: Map<CellListId, org.example.project.scheduler.model.CellList>,
        cells: Map<CellId, org.example.project.scheduler.model.Cell>,
        tasks: Map<TaskId, Task>,
    ): Int {
        var result = seed
        for (list in lists.values.sortedBy { it.id.value }) {
            result = 31 * result + list.id.value.hashCode()
            result = 31 * result + list.cellIds.hashCode()
            result = 31 * result + list.weightColumns.hashCode()
        }
        for (cell in cells.values.sortedBy { it.id.value }) {
            result = 31 * result + cell.id.value.hashCode()
            result = 31 * result + (cell.taskId?.value?.hashCode() ?: 0)
            result = 31 * result + cell.priorityWeights.hashCode()
            // User rule 2026-11-16: a weight given as a formula of the instant is a rule like the weight it replaces.
            result = 31 * result + cell.weightFormula.hashCode()
        }
        for (task in tasks.values.sortedBy { it.id.value }) {
            result = 31 * result + task.id.value.hashCode()
            // A TITLE'S TEXT IS NOT A RULE — only two things about it are, and both are here.
            //
            // The first is whether it is BLANK: a blank title deletes (`docs/invariants/task-tree.md`), so the
            // task leaves the schedulable set. The second is the ORDER titles put the tasks in, which is the
            // tie-break `docs/scheduler_score.md` § *Ties* names — "higher priority first, then title" — and it
            // is hashed once for the whole tree below rather than per task, because only the RELATIVE order is
            // read. Hashing the text itself made every keystroke of a rename a rule change, so renaming a task
            // re-planned the account once per letter for a plan that could not come out any different.
            result = 31 * result + if (task.title.isBlank()) 1 else 0
            result = 31 * result + task.minimumMinutes
            result = 31 * result + task.minimumFormula.hashCode()
            result = 31 * result + task.inputValues.hashCode()
            // `side-dev/README.md`: a resilience IS a scheduling rule — changing one changes the plan, so it
            // belongs in the signature (docs/invariants/scheduler.md: anything new that wants to re-plan belongs here).
            for ((kind, value) in task.resilience.entries.sortedBy { it.key }) {
                result = 31 * result + kind.hashCode()
                result = 31 * result + value.hashCode()
            }
            // PRD §9 (2026-10-03): a set of tasks is a rule — what an hour of this task counts as for the others.
            for ((target, fraction) in task.fulfilment.entries.sortedBy { it.key.value }) {
                result = 31 * result + target.value.hashCode()
                result = 31 * result + fraction.hashCode()
            }
        }
        // `docs/scheduler_score.md` § *Ties*: the tasks IN TITLE ORDER, which is the whole of what the fill
        // takes from the text (it sorts by priority, then title, and hands the search that order). A rename
        // that does not move a task past another one cannot change the plan, and so must not re-plan.
        for (task in tasks.values.sortedWith(compareBy({ it.title }, { it.id.value }))) {
            result = 31 * result + task.id.value.hashCode()
        }
        return result
    }

    /**
     * Absolute ceiling on auto panels (pre-merge chunks) one fill can lay down. The live cap scales with the
     * fill horizon (~one chunk per 30 s of span — ≈ 20k over the standard 168h, as before), so a display fill
     * out to a distant focused week isn't clipped; this ceiling only guards a degenerate near-zero span.
     */
    private const val MAX_SCHEDULE_PANELS = 2_000_000

    // ----- PRD §14 Reminders scheduler --------------------------------------------------------

    /** PRD §14: reminder tags are generated this far ahead of the anchor day (a fixed 4-week horizon). */
    const val CHORE_HORIZON_DAYS: Int = 28

    private const val MILLIS_PER_DAY: Long = 24L * 60 * 60 * 1000

    /**
     * PRD §14: the day offsets (from today, day 0) on which a chore recurring every [spanDays] lands, out to
     * [horizonDays].
     *
     * - **`spanDays ≤ 0`** (blank / no recurrence): a one-off — just `[0]` (today).
     * - **`0 < spanDays < 1`**: a daily reminder — every day `[0, 1, …, horizonDays]`.
     * - **`spanDays ≥ 1`**: a day cadence. The accumulated counter is anchored at [anchorOffset] (day 0 =
     *   today; **negative** = a past completion, e.g. a checked reminder acting as the §14 tie-breaker); each
     *   subsequent iteration adds [spanDays] and the closest integer to the running sum is the chosen day, so
     *   a fractional cadence lands an exact `numerator` occurrences per `denominator`-day window without
     *   drifting (e.g. `31/21` ≈ 1.476 → 0, 1, 3, 4, 6, … = 21 days out of every 31). Occurrences that already
     *   fell in the past (a day before today) are dropped — the future tags resume the cadence from the
     *   anchor, so a weekly reminder last done on a Monday recurs on Mondays, not from today. With the default
     *   `anchorOffset = 0` (no prior completion) the counter starts at today and offset 0 is always included.
     */
    fun choreOccurrenceDayOffsets(
        spanDays: Double,
        horizonDays: Int = CHORE_HORIZON_DAYS,
        anchorOffset: Int = 0,
    ): List<Int> {
        if (spanDays <= 0.0) return listOf(0)
        if (spanDays < 1.0) return (0..horizonDays).toList()
        val offsets = mutableListOf<Int>()
        // Walk the cadence from the anchor; a negative anchor needs extra steps to first reach today.
        val maxK = horizonDays + (if (anchorOffset < 0) -anchorOffset else 0) + 2
        var k = 0
        while (k <= maxK) {
            val day = anchorOffset + (k * spanDays).roundToInt()
            k++
            if (day < 0) continue // a missed occurrence before today: not regenerated as a future tag
            if (day > horizonDays) break
            if (offsets.isEmpty() || day != offsets.last()) offsets.add(day)
        }
        return offsets
    }

    /**
     * PRD §14 "constrained in": the day offsets of a reminder of cadence [spanDays] that may only occur on
     * the days its constraining reminder occurs ([constrainingDays]). Each constraining day is taken in turn;
     * the reminder is placed there when its running due-date (advanced by [spanDays] per placement) has been
     * reached, so over time it averages its own cadence yet never lands off a constraining day. When its
     * cadence is *shorter* than the constraining reminder's it simply lands on every constraining day (capped
     * at that rate); a one-off (`spanDays ≤ 0`) lands on the first constraining day only. The phase rides the
     * constraining schedule (the first placement is the first constraining day), so the constrained reminder
     * has no independent anchor — it exists only alongside its constraint.
     */
    fun constrainedOccurrenceOffsets(
        spanDays: Double,
        constrainingDays: List<Int>,
        horizonDays: Int = CHORE_HORIZON_DAYS,
    ): List<Int> {
        val days = constrainingDays.filter { it in 0..horizonDays }.distinct().sorted()
        if (days.isEmpty()) return emptyList()
        if (spanDays <= 0.0) return listOf(days.first())
        val result = mutableListOf<Int>()
        var due = Double.NEGATIVE_INFINITY // first eligible constraining day is always placed
        for (d in days) {
            if (d >= due) {
                result.add(d)
                due = (if (due.isInfinite()) d.toDouble() else due) + spanDays
            }
        }
        return result
    }

    /**
     * PRD §14: evaluate the reminders "Days" field, which accepts an arithmetic **formula** (e.g. `31/21`,
     * `1/2`, `7*2`) as well as a plain number — supporting `+ - * /`, parentheses, unary signs and decimals.
     * Returns the numeric result (the recurrence in days, see [choreOccurrenceDayOffsets]), or null when the
     * text is blank / malformed / not finite (e.g. a division by zero) — which the caller treats as 0 (a
     * one-off). Whitespace is ignored; `,` should be normalised to `.` by the caller before parsing.
     */
    fun evaluateDayFormula(text: String): Double? = DayFormulaParser(text).parse()

    /** Recursive-descent evaluator for [evaluateDayFormula]: `expr = term (+|-) term`, `term = factor (*|/) factor`. */
    private class DayFormulaParser(private val s: String) {
        private var pos = 0

        fun parse(): Double? {
            val value = expr() ?: return null
            skipWs()
            if (pos != s.length) return null // trailing garbage → invalid
            return value.takeIf { it.isFinite() }
        }

        private fun skipWs() { while (pos < s.length && s[pos].isWhitespace()) pos++ }

        private fun expr(): Double? {
            var value = term() ?: return null
            while (true) {
                skipWs()
                when (s.getOrNull(pos)) {
                    '+' -> { pos++; value += term() ?: return null }
                    '-' -> { pos++; value -= term() ?: return null }
                    else -> return value
                }
            }
        }

        private fun term(): Double? {
            var value = factor() ?: return null
            while (true) {
                skipWs()
                when (s.getOrNull(pos)) {
                    '*' -> { pos++; value *= factor() ?: return null }
                    '/' -> { pos++; value /= factor() ?: return null }
                    else -> return value
                }
            }
        }

        private fun factor(): Double? {
            skipWs()
            when (s.getOrNull(pos)) {
                '+' -> { pos++; return factor() }
                '-' -> { pos++; return factor()?.let { -it } }
                '(' -> {
                    pos++
                    val value = expr() ?: return null
                    skipWs()
                    if (s.getOrNull(pos) != ')') return null
                    pos++
                    return value
                }
                else -> return number()
            }
        }

        private fun number(): Double? {
            skipWs()
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
            return if (pos == start) null else s.substring(start, pos).toDoubleOrNull()
        }
    }

    /** PRD §14: a reminder is a calendar panel ([TaskPanel.chore]) — a zero-duration, checkable tag. */
    fun isReminder(panel: TaskPanel): Boolean = panel.chore

    /**
     * PRD §14 reminder scheduler: turn [chores] into **zero-duration calendar tags** anchored at
     * [todayStartMillis] (local midnight of "today", supplied by the caller which knows the time zone).
     * Each reminder is placed at its [ChoreEntry.timeOfDayMinutes] on every [choreOccurrenceDayOffsets] day
     * out to [CHORE_HORIZON_DAYS]. A reminder whose time-of-day is **not defined** (negative) is placed at
     * the **current time** instead — the time-of-day of [nowMillis] (defaults to midnight when omitted).
     * Only **blank-titled** reminders are skipped; a reminder with no recurrence (`spanDays ≤ 0`) is a
     * **one-off** placed today only, so entering just a title creates a single reminder; a sub-day cadence
     * (`0 < spanDays < 1`) recurs every day. Tags carry [TaskPanel.chore] = true, a null taskId, and
     * `start == end` (no spanning time), with deterministic `chore/{reminderId}/d{day}` ids (keyed by
     * the reminder's stable id, not the row index, and by the occurrence's own calendar day — see
     * [reminderTagDayKey] — never by its offset from today, which names a different day tomorrow) so a
     * steady regeneration reproduces them. They start un-[TaskPanel.checked]. Overlapping tags keep the default
     * layout weight, so the calendar splits their shared width evenly (PRD §14).
     *
     * [anchorMillisByReminderId] supplies, per reminder id ([ChoreEntry.id]), the epoch-millis of the most
     * recent **checked** occurrence of that reminder (PRD §14 tie-breaker). When present, the cadence is
     * anchored at that completion's day instead of today, so a reminder last done on a Monday recurs on
     * Mondays (see [choreOccurrenceDayOffsets]). Reminders with no past completion fall back to today.
     */
    fun choreScheduledPanels(
        chores: List<ChoreEntry>,
        todayStartMillis: Long,
        horizonDays: Int = CHORE_HORIZON_DAYS,
        nowMillis: Long = todayStartMillis,
        anchorMillisByReminderId: Map<String, Long> = emptyMap(),
    ): List<TaskPanel> {
        val currentTimeOfDayMinutes =
            ((nowMillis - todayStartMillis) / MILLIS_PER_MINUTE).toInt().coerceIn(0, 24 * 60 - 1)
        val result = mutableListOf<TaskPanel>()
        // A tag id needs a stable reminder id; fill any blank one defensively so direct callers need not.
        val withIds = assignReminderIds(chores)
        val byId = withIds.associateBy { it.id }
        fun anchorOffsetFor(id: String): Int =
            anchorMillisByReminderId[id]?.let { (it - todayStartMillis).floorDiv(MILLIS_PER_DAY).toInt() } ?: 0
        // PRD §14 "constrained in": the day offsets a reminder actually occupies. Unconstrained → its own
        // cadence (anchored at its last completion). Constrained → snapped onto the days its constraining
        // reminder occupies (resolved recursively; [visiting] breaks any constraint cycle, and a blank,
        // self, missing or blank-titled target falls back to the unconstrained cadence).
        fun effectiveOffsets(chore: ChoreEntry, visiting: Set<String>): List<Int> {
            val targetId = chore.constrainedToReminderId
            val target = byId[targetId]
                ?.takeIf { it.title.isNotBlank() && it.id != chore.id && it.id !in visiting }
            if (targetId.isBlank() || target == null) {
                return choreOccurrenceDayOffsets(chore.spanDays, horizonDays, anchorOffsetFor(chore.id))
            }
            val constrainingDays = effectiveOffsets(target, visiting + chore.id)
            return constrainedOccurrenceOffsets(chore.spanDays, constrainingDays, horizonDays)
        }
        withIds.forEach { chore ->
            // PRD §14: a tag is keyed by its reminder's *stable id*, not the row index, so checked tags
            // survive row reorders/detach (see [regenerateChorePanels]). Skip blank-title / id-less rows.
            if (chore.title.isBlank() || chore.id.isBlank()) return@forEach
            // PRD §14: "the defined time in the day, or the current time if not defined in the field".
            val minutes = if (chore.timeOfDayMinutes < 0) currentTimeOfDayMinutes else chore.timeOfDayMinutes
            val timeOfDay = minutes.coerceIn(0, 24 * 60 - 1) * MILLIS_PER_MINUTE
            // A one-off that has been done is done: it is not laid again on a later today.
            if (chore.spanDays <= 0.0 && chore.constrainedToReminderId.isBlank() &&
                chore.id in anchorMillisByReminderId
            ) return@forEach
            for (offset in effectiveOffsets(chore, emptySet())) {
                val start = todayStartMillis + offset * MILLIS_PER_DAY + timeOfDay
                result.add(
                    TaskPanel(
                        id = "chore/${chore.id}/d${reminderTagDayKey(todayStartMillis, offset)}",
                        taskId = null,
                        title = chore.title,
                        startEpochMillis = start,
                        endEpochMillis = start, // zero duration: a reminder is a tag, not a panel.
                        pinned = false,
                        auto = false,
                        chore = true,
                    ),
                )
            }
        }
        return result
    }

    /**
     * The calendar day a generated reminder tag stands for, as a day count since the epoch: the day
     * [offset] days after the local midnight [todayStartMillis]. Rounding (rather than flooring) the
     * midnight's instant reads the local date for any zone within ±12 h, so the key names the SAME day
     * whichever today it is computed from. A tag keyed by the bare offset named a different day every day,
     * so a tag checked on the 20th (`…/0`) swallowed every later today's fresh occurrence.
     */
    internal fun reminderTagDayKey(todayStartMillis: Long, offset: Int): Long =
        (todayStartMillis + MILLIS_PER_DAY / 2).floorDiv(MILLIS_PER_DAY) + offset

    /**
     * PRD §14 "the calendar updates each time the reminders manager changes": rebuild the reminder tags in
     * [panels] from [chores] (anchored at [todayStartMillis]), leaving all non-reminder panels untouched.
     * A reminder tag the user placed by hand survives the regeneration while it is **checked or pinned**
     * (mirroring the old chore pin behaviour): a freshly generated tag whose deterministic id matches one of
     * those kept tags is dropped in its favour, so its checked/pinned state is preserved.
     */
    fun regenerateChorePanels(
        panels: List<TaskPanel>,
        chores: List<ChoreEntry>,
        todayStartMillis: Long,
        horizonDays: Int = CHORE_HORIZON_DAYS,
        nowMillis: Long = todayStartMillis,
    ): List<TaskPanel> {
        val withIds = assignReminderIds(chores)
        val nonChore = panels.filter { !it.chore }
        // PRD §14: a **checked** (a completion record) or **pinned** reminder tag is a persistent reference
        // keyed by its reminder's stable id — it survives regeneration AND row edits/reorder/detach (manual
        // "add reminder" tags and previously-checked generated tags alike). Keep them all verbatim; they are
        // the only persistent reminder references besides the manager rows.
        val kept = panels.filter { it.chore && (it.checked || it.pinned) }
        val keptIds = kept.mapTo(HashSet()) { it.id }
        // PRD §14 tie-breaker: anchor each reminder's cadence at its most recent **checked** occurrence (a
        // completion), so the recurrence lines up with past completions (a weekly reminder checked on a
        // Monday recurs on Mondays). A pinned-but-unchecked tag is a placement, not a completion — it does
        // not anchor.
        val anchorMillisByReminderId = HashMap<String, Long>()
        for (p in kept) {
            if (!p.checked) continue
            val rid = reminderIdOfChorePanel(p.id) ?: continue
            val existing = anchorMillisByReminderId[rid]
            if (existing == null || p.startEpochMillis > existing) anchorMillisByReminderId[rid] = p.startEpochMillis
        }
        // Fresh tags for the current rows, skipping occurrences already kept. Chore panels that are not
        // reproduced here (stale generated tags, or orphans whose reminder is no longer a row and is neither
        // checked nor pinned) are dropped — an id referenced by nothing ceases to exist (PRD §14 GC).
        // A day that already holds a kept tag of the reminder (its completion, or where the user pinned it)
        // gets no second, fresh one. Asked by day as well as by id because a tag checked before the ids were
        // day-keyed carries the old `chore/{id}/{offset}` form.
        fun dayOf(millis: Long): Long = (millis - todayStartMillis).floorDiv(MILLIS_PER_DAY)
        val keptDays = kept.mapNotNullTo(HashSet()) { p -> reminderIdOfChorePanel(p.id)?.let { it to dayOf(p.startEpochMillis) } }
        val generated =
            choreScheduledPanels(withIds, todayStartMillis, horizonDays, nowMillis, anchorMillisByReminderId)
                .filter { it.id !in keptIds && (reminderIdOfChorePanel(it.id) to dayOf(it.startEpochMillis)) !in keptDays }
        return nonChore + kept + generated
    }

    /** PRD §14: id prefix marking a reminder added by hand ("add reminder"), of the form
     * `chore-manual/{reminderId}/{uniqueSuffix}`. These survive reminder regeneration (unlike generated tags). */
    const val MANUAL_REMINDER_PREFIX = "chore-manual/"

    /**
     * PRD §14 "accumulation when missed": the reminder tags that are *overdue* at [nowMillis] — reminders
     * ([TaskPanel.chore]) whose scheduled time has passed (`start ≤ now`) and that the user has not yet
     * checked off. These leave their original slot and accumulate on the calendar's now-line; a checked
     * reminder is done and drops out. Returned in scheduled-time order (oldest first) so the now-line
     * stack reads chronologically.
     */
    fun overdueReminders(panels: List<TaskPanel>, nowMillis: Long): List<TaskPanel> =
        panels.filter { it.chore && !it.checked && it.startEpochMillis <= nowMillis }
            .sortedBy { it.startEpochMillis }

    /**
     * PRD §5 priority weight table: the absolute weight of each column. Column n takes its nominal
     * header weight times the fraction of priority still unclaimed by the preceding columns:
     * `absolute[n] = header[n] * (1 - Σ_{k<n} absolute[k])`.
     */
    fun columnAbsoluteWeights(headers: List<Double>): List<Double> {
        val result = ArrayList<Double>(headers.size)
        var preceding = 0.0
        for (header in headers) {
            val absolute = header * (1.0 - preceding)
            result.add(absolute)
            preceding += absolute
        }
        return result
    }

    /** Blended priority weight of [cellId] across its sub-list's weight columns (PRD §5). */
    fun cellPriorityWeight(state: SchedulerState, cellId: CellId): Double {
        val cell = state.cells[cellId] ?: return 0.0
        val list = state.lists[cell.parentListId] ?: return 0.0
        val absW = columnAbsoluteWeights(list.weightColumns)
        val populated = TaskLanes.sameGroup(state, cellId, list.cellIds.filter { isPopulatedCell(state, it) })
        var w = 0.0
        for (c in absW.indices) {
            val colSum = populated.sumOf { state.cells[it]!!.priorityWeights.getOrElse(c) { defaultWeightAt(c) } }
            if (colSum == 0.0) continue
            w += (cell.priorityWeights.getOrElse(c) { defaultWeightAt(c) } / colSum) * absW[c]
        }
        return w
    }

    /** PRD §5: default value of a weight field by column — column 0 defaults to 1, the rest to 0. */
    internal fun defaultWeightAt(column: Int): Double = if (column == 0) 1.0 else 0.0

    /**
     * PRD §5 the weight table's **default row**, read to this list's column count — the value row a task
     * arrives in [list]'s table with ([org.example.project.scheduler.model.CellList.defaultWeights]).
     *
     * The ONE place that row is read, so the table that draws it and the reducer that seeds from it can
     * never disagree about what it says. A row shorter than the column count (every payload written before
     * the row existed, and any list whose columns grew elsewhere) reads as [defaultWeightAt] past its end,
     * which is exactly what a new task used to get.
     */
    internal fun defaultWeightRow(list: org.example.project.scheduler.model.CellList): List<Double> =
        List(list.weightColumns.size.coerceAtLeast(1)) { c ->
            list.defaultWeights.getOrElse(c) { defaultWeightAt(c) }
        }

    /** The task [cellId]'s list belongs to — [parentTaskIdOfList], the one answer. */
    fun parentTaskId(state: SchedulerState, cellId: CellId): TaskId? {
        val cell = state.cells[cellId] ?: return null
        return parentTaskIdOfList(state, cell.parentListId)
    }

    /**
     * The tasks of the cells [cellId] hangs under, by each list's first parent cell.
     *
     * **The root cell is not one of them.** It stands for the whole tree rather than being a parent inside
     * it. The walk therefore stops at the first non-selectable parent, which is exactly where it used to stop
     * when the top list had no parent cell at all. A cycle (allowed since 2026-12-20) ends the walk where it
     * comes back to a list it has read.
     */
    fun ancestorTaskIds(state: SchedulerState, cellId: CellId): Set<TaskId> {
        val ancestors = mutableSetOf<TaskId>()
        var listId = state.cells[cellId]?.parentListId ?: return ancestors
        val seen = HashSet<CellListId>()
        while (seen.add(listId)) {
            val list = state.lists[listId] ?: break
            val parentCellId = list.parentCellId ?: break
            if (!isSelectableCell(state, parentCellId)) break
            val parentCell = state.cells[parentCellId] ?: break
            parentCell.taskId?.let { ancestors += it }
            listId = parentCell.parentListId
        }
        return ancestors
    }

    fun siblingTaskIds(state: SchedulerState, cellId: CellId): Set<TaskId> {
        val listId = state.cells[cellId]?.parentListId ?: return emptySet()
        val list = state.lists[listId] ?: return emptySet()
        return list.cellIds
            .filter { it != cellId }
            .mapNotNull { state.cells[it]?.taskId }
            .toSet()
    }

    fun canAssignTaskId(state: SchedulerState, cellId: CellId, taskId: TaskId): Boolean {
        if (!isSelectableCell(state, cellId)) return false
        if (isRootTask(taskId)) return false
        // "already in the sub-list": the same task can't appear twice in the cell's own list.
        if (taskId in siblingTaskIds(state, cellId)) return false
        // docs/general/window_row.md (user 2026-12-20): *"Any element can be associated with any element, as children,
        // parents, or neither one of them"*, and `docs/general/DAG.md` gives a task that is one of its own
        // ascendants a priority of 0. So PRD §1's Constraint 2 (no task among its own ancestors) is gone: a cycle is
        // allowed, and every walk of the tree is guarded against it (`TaskTreeCyclesTest`).
        return true
    }

    /**
     * PRD §4 *Presentation*: the shortest path down to every task at once — what a Change Task menu row is
     * **named** by, and what its rows are sorted by.
     *
     * **The walk is the CELL/LIST tree, not [Task.childTaskIds].** That denormalized field only tracks
     * freshly-typed children and goes stale (the reason [childTitlesLabel] reads the structure instead), so
     * a BFS over it dies almost at once on a mature account and every row falls back to naming itself: on
     * the release account, 153 of the 163 tasks that ARE in the tree came out as a bare title, which turned
     * a menu of 64 tasks all called "planning" into 64 identical rows — the thing the path exists to tell
     * apart. It also flattened the menu's first sort key to the constant 1.
     *
     * Same walk, same rules as [firstTaskOccurrences]: a blank-titled cell is PRD §4's deleted one, so it is
     * neither named nor descended into, and each LIST is entered once (a sub-list belongs to the task id, so
     * a mirrored sub-tree is one list under many parents). It is **breadth-first**, which is what makes the
     * first path reached the SHORTEST one — a mirrored task is named by its shallowest occurrence, where
     * [firstTaskOccurrences] answers with its first in reading order. The two agree about what is *in* the
     * tree and are deliberately allowed to differ about which occurrence to name.
     *
     * A task with no entry here is not in the tree at all — a detached parent, a task stranded inside one's
     * sub-tree, a tombstone kept for its records — and [changeTaskMenuLabel] names those by what they hold.
     */
    fun shortestTaskTreePaths(state: SchedulerState): Map<TaskId, List<TaskId>> {
        // The two well-known tasks above the root list, so a row reads "root / main / …" exactly as it did
        // when the path was walked through the task links. [taskPathLabel] drops whichever is absent.
        val prefix = listOf(WellKnownIds.ROOT_TASK)
        val shortest = HashMap<TaskId, List<TaskId>>()
        val visitedLists = mutableSetOf(state.rootListId)
        var frontier = listOf(state.rootListId to prefix)
        while (frontier.isNotEmpty()) {
            val next = mutableListOf<Pair<CellListId, List<TaskId>>>()
            for ((listId, path) in frontier) {
                val list = state.lists[listId] ?: continue
                for (cellId in list.cellIds) {
                    val taskId = state.cells[cellId]?.taskId ?: continue
                    if (isTextuallyEmptyCell(state, cellId)) continue
                    val here = path + taskId
                    if (isSelectableCell(state, cellId) && taskId !in shortest) shortest[taskId] = here
                    val childListId = state.tasks[taskId]?.childListId ?: continue
                    if (visitedLists.add(childListId)) next.add(childListId to here)
                }
            }
            frontier = next
        }
        return shortest
    }

    /**
     * [shortestTaskTreePaths] for one task, falling back to the task alone when the tree does not hold it.
     *
     * Prefer the map wherever more than one task is asked about: this walks the whole tree per call, and the
     * menu asks it once per row **and** once per comparison while sorting.
     */
    fun shortestTaskTreePath(state: SchedulerState, taskId: TaskId): List<TaskId> =
        shortestTaskTreePaths(state)[taskId] ?: listOf(taskId)

    fun taskPathLabel(state: SchedulerState, taskId: TaskId): String =
        taskPathLabel(state, shortestTaskTreePath(state, taskId))

    /**
     * PRD §4: the **name of the root** a path is read against — the root task's own title, except on the §4
     * template's projection, where it is the template.
     *
     * A path says *which* of the tasks of that title this one is, so it is only an answer if the user can
     * tell where it starts. The template window draws a projection rooted at the template
     * ([SchedulerState.isDefaultSubtreeProjection]), and a template-owned task is named from that drawing —
     * so with the root's own title it read exactly like a path through the account's tree, and sent the user
     * looking for `planning / write good prompt` in a tree that has no such row (2026-09-20, account 3).
     */
    const val DEFAULT_SUBTREE_ROOT_LABEL: String = "Default sub-tree"

    private fun taskPathLabel(state: SchedulerState, path: List<TaskId>): String =
        path.mapNotNull { taskId ->
            if (taskId == WellKnownIds.ROOT_TASK && state.isDefaultSubtreeProjection) {
                DEFAULT_SUBTREE_ROOT_LABEL
            } else {
                state.tasks[taskId]?.title
            }
        }.joinToString(" / ")

    /**
     * The titles under [taskId], read from its shared child list — the same structural source of truth
     * [isLeafTask] uses, since the denormalized [Task.childTaskIds] only tracks freshly-typed children and
     * goes stale. It is what names a task no cell points at in the Change Task menu (PRD §4), so it has to
     * hold for a sub-tree that arrived by paste or by a move as well as one that was typed.
     */
    fun childTitlesLabel(state: SchedulerState, taskId: TaskId): String {
        val task = state.tasks[taskId] ?: return ""
        val childList = task.childListId?.let { state.lists[it] }
        val titles =
            // No sub-list at all (a payload from before every titled task got one) is the only case with
            // nothing structural to read; a sub-list that is merely EMPTY means a leaf, and must read as one.
            if (childList == null) {
                task.childTaskIds.mapNotNull { state.tasks[it]?.title }
            } else {
                childList.cellIds.mapNotNull { cellId -> state.cells[cellId]?.taskId?.let { state.tasks[it]?.title } }
            }
        return titles.filter { it.isNotBlank() }.distinct().sorted().joinToString(", ")
    }

    data class ChangeTaskMenuEntry(
        /** `null` = "New task" row (creates a new [TaskId] when selected or while typing). */
        val taskId: TaskId?,
        val label: String,
    )

    /**
     * PRD §4 *Presentation*: what an id row wears when **the tree does not hold its task at all** — a
     * tombstone kept alive by its calendar records, a detached parent, a task stranded inside one. It is a
     * real row (assigning the id brings the task, and whatever sub-tree it owns, back where the cell is), so
     * it is marked rather than dropped — exactly as its "go to task" is greyed rather than hidden.
     */
    const val DEAD_TASK_ROW_PREFIX = "[dead] "

    /**
     * [paths] is [shortestTaskTreePaths], taken as an argument rather than recomputed: it is a walk of the
     * whole tree, and the sort below asks it once per COMPARISON. Every entry point that builds a menu
     * computes it once and hands it down.
     */
    private fun matchingUserTaskIds(
        state: SchedulerState,
        text: String,
        paths: Map<TaskId, List<TaskId>>,
        excludeTaskId: TaskId? = null,
    ): List<TaskId> =
        state.tasks.keys
            .filter { !isRootTask(it) }
            .filter { it != excludeTaskId }
            .filter { task ->
                val title = state.tasks[task]?.title.orEmpty()
                // Exact (case-insensitive) title match only: the Change Task menu offers
                // reusing an existing task whose title IS the typed text. A partial match
                // such as "y" against "yu" must NOT surface "yu" (PRD §4); the row only
                // appears once the text equals the title exactly. Empty text matches nothing.
                text.isNotEmpty() && title.equals(text, ignoreCase = true)
            }
            .sortedWith(taskIdMenuSort(state, paths))

    /**
     * PRD §4 *Sorting*: shortest path first, then alphabetically by that path, then by child titles — with
     * every task the tree does NOT hold pushed to the END, ahead of nothing.
     *
     * That last clause is the one thing the PRD's three keys cannot answer, because such a task has no path
     * to be short: it is a detached parent, or a task stranded inside one, and the row exists only as the
     * way to pull it back. Ranking it by a nominal length of 1 put it FIRST — so on the release account the
     * four unreachable "planning" tasks led a menu of 64, which is where the user clicks, and every one of
     * them answers "go to task" with a greyed entry. The rows that are actually in the tree come first.
     */
    private fun taskIdMenuSort(state: SchedulerState, paths: Map<TaskId, List<TaskId>>) =
        compareBy<TaskId>(
            { if (paths.containsKey(it)) 0 else 1 },
            { (paths[it] ?: listOf(it)).size },
            { taskPathLabel(state, paths[it] ?: listOf(it)) },
            { childTitlesLabel(state, it) },
        )

    /**
     * PRD §4 *Presentation*: a menu row shows the task's shortest path in the tree — "**or a list of child
     * titles if no cells point to it**".
     *
     * "No cells point to it" is read as **not in the tree** ([shortestTaskTreePaths] has no path for it),
     * which is the same predicate [tasksInTree] uses for membership and the same one "go to task" is
     * greyed on — one answer, not three. It is wider than `taskHasCells`, deliberately: a task stranded
     * inside a *detached parent's* sub-tree still has a cell, but there is no path in the tree to name it
     * by, so it is named by what it holds exactly as the detached parent above it is. A task with nothing
     * under it falls back to its own title, so no row is ever blank.
     *
     * Such a row is also marked [DEAD_TASK_ROW_PREFIX]. The absence of a path was already the whole of the
     * statement — and it is a statement no one reads, because a row saying `planning` and a row saying
     * `root / planning` differ by something the eye takes for a shorter path, not for "this one is not in
     * your tree" (2026-09-23: the user took a row for a dead task precisely because they had no way to tell
     * a live one from one). It is the same rows whose "go to task" is greyed, and they sort last.
     */
    private fun changeTaskMenuLabel(
        state: SchedulerState,
        taskId: TaskId,
        paths: Map<TaskId, List<TaskId>>,
    ): String {
        val childLabel = childTitlesLabel(state, taskId)
        val path = paths[taskId]
        if (path == null) {
            return DEAD_TASK_ROW_PREFIX + childLabel.ifEmpty { state.tasks[taskId]?.title.orEmpty() }
        }
        val pathLabel = taskPathLabel(state, path)
        return if (childLabel.isNotEmpty()) "$pathLabel ($childLabel)" else pathLabel
    }

    /**
     * Task IDs eligible for "Change Task" on [cellId] while editing [text].
     * PRD §4 *Filtering* — impossible IDs are hidden: tasks already in the cell's list ("sub-list"); a task among the
     * cell's ancestors is offered since cycles are allowed (docs/general/window_row.md, [canAssignTaskId]); sorts by path length, path label, child
     * titles (PRD §4). A task already recurring elsewhere under the same ancestor IS offered — that is
     * mirroring (Constraint 3), not a collision.
     */
    fun eligibleAssignTaskIds(
        state: SchedulerState,
        cellId: CellId,
        text: String,
        /** Draft task created while "New task" is selected; already represented by that menu row. */
        excludeTaskId: TaskId? = null,
    ): List<TaskId> = eligibleAssignTaskIds(state, cellId, text, shortestTaskTreePaths(state), excludeTaskId)

    private fun eligibleAssignTaskIds(
        state: SchedulerState,
        cellId: CellId,
        text: String,
        paths: Map<TaskId, List<TaskId>>,
        excludeTaskId: TaskId?,
    ): List<TaskId> {
        val siblings = siblingTaskIds(state, cellId)
        return matchingUserTaskIds(state, text, paths, excludeTaskId).filter { candidate -> candidate !in siblings }
    }

    /**
     * Every task [cellId] may take, whatever its title: [canAssignTaskId] over the account, the sub-list and the ancestor
     * path read once — what the cell's Edit Mode pop-up lists ([org.example.project.ui.CellEditPopupLayer]). The sub-tree
     * walks are per task, so it is asked once a session, never per keystroke.
     */
    fun assignableTaskIds(state: SchedulerState, cellId: CellId): Set<TaskId> {
        if (!isSelectableCell(state, cellId)) return emptySet()
        val siblings = siblingTaskIds(state, cellId)
        return state.tasks.keys.filterTo(HashSet()) { candidate -> !isRootTask(candidate) && candidate !in siblings }
    }

    /**
     * PRD §5: the tasks a sub-list's **priority-weight table** may take as an **optional row** while its add
     * row shows [text] — the identity menu of that row, exactly as [eligibleAssignTaskIds] is the identity
     * menu of a cell of the tree.
     *
     * The question a weight table asks is not the one a cell asks, so this is not that filter with a
     * different argument: an optional row is a task **somewhere under this list's own parent task** whose
     * share of that sub-tree the table is being asked to state. So the predicate is the one
     * `SetPriorityWeightTableRow` itself enforces — a live occurrence chain under the parent
     * ([RelativePriorityDomain.optionalTaskPath]) — asked here so the menu can never offer a row the intent
     * would then refuse. A task already in the table is left out either way: a **member** cell has its own
     * row with its own weight, and an existing **optional** row is already that row.
     *
     * [replacing] is the task the row being edited names TODAY, and it is exempt from "already in the
     * table" — it is the answer the row is already giving, so it has to stay a live one: the menu offers it
     * back (picking it is a no-op the reducer drops), and the row keeps ITS COLOUR while its own title sits
     * in the field. Without the exemption a row went colourless the instant its editor opened.
     *
     * Title matching, ordering and the exclusion of the root task are [eligibleAssignTaskIds]' own, so
     * the two menus read the same way (an exact title match, shortest path first).
     */
    fun eligibleWeightTableTaskIds(
        state: SchedulerState,
        listId: CellListId,
        text: String,
        replacing: TaskId? = null,
    ): List<TaskId> {
        val list = state.lists[listId] ?: return emptyList()
        val parentTask = parentTaskIdOfList(state, listId) ?: return emptyList()
        val members = list.cellIds.mapNotNull { state.cells[it]?.taskId }.toSet()
        return matchingUserTaskIds(state, text, shortestTaskTreePaths(state)).filter { candidate ->
            candidate != parentTask &&
                (
                    candidate == replacing ||
                        (candidate !in members && candidate !in list.optionalTaskIds)
                    ) &&
                RelativePriorityDomain.optionalTaskPath(state, listId, candidate).isNotEmpty()
        }
    }

    /**
     * All rows in the Change Task menu — "New task" first when there is a menu at all, **empty when there
     * is none** (PRD §4 *Appearance*). Impossible IDs (same list / ancestor path) are hidden, per PRD §4
     * Filtering.
     *
     * **The menu answers "which of the tasks with this title is this cell", so it appears only when that
     * question has more than one answer** — a *rival*: some other task the typed text names that this cell
     * could take. The cell's own **unchanged** task is not one: it is the answer already given, and a menu
     * whose only row was the path the user is looking straight at read as a task the tree no longer holds
     * (2026-09-23, account 3 — the row was the edited cell's own "writing", and its `(planning)` child
     * titles made it look like a second, dead one).
     *
     * **Unchanged** is the whole of it, and it is why this reads the edit session's own `treeBefore`
     * rather than just `state.cells[cellId]`: the hidden row is the one the cell arrived with **and** still
     * holds. Every other id the cell passes through mid-session is a choice the user made or the default
     * selection made for them, and it has to stay visible and selectable:
     *  - typing an existing title into an empty cell **reuses** that task (PRD §4 *Default selection*), and
     *    its row is the only thing that says so — and the only way back to a *new* id of the same title,
     *    which PRD §4 *Creation* exists to give (the release tree holds five tasks called "planning");
     *  - a row picked from this very menu must stay listed to render **selected** (purple), or
     *    [changeTaskMenuSelectedIndex] cannot match it and the menu would vanish under the click;
     *  - and **picking "New task" brings the abandoned id straight back as a row** with no rule of its own:
     *    the cell now points at the draft (excluded by [excludeTaskId]) so the previous task is unchanged no
     *    longer, and it is still there to be listed because [purgeOrphanTasks] keeps a task its timeline
     *    holds — the same predicate that opened the menu.
     *
     * The one thing left to offer when nothing rivals it is the **"New task"** row, and that is worth a menu
     * exactly when the unchanged id has a past to be abandoned ([taskHasTimelineHistory]): picking it
     * re-points the cell at a fresh task and leaves this one holding its records. So, with no rival:
     *  - the unchanged task has timeline history ⇒ the menu is the lone "New task" row (nothing is selected —
     *    [changeTaskMenuSelectedIndex] finds no row for the current task, which is the truth: the cell's task
     *    is not among the choices);
     *  - it has none ⇒ no menu at all, because minting a fresh id under the same title would change nothing
     *    a user could see.
     *
     * [namingSource] is the state the rows are **named from** when the tree being drawn is not the account's
     * own — `TaskTreeView`'s `colorSource` by another name, and for the same kind of reason.
     *
     * A row's path answers "**which** of the tasks with this title is this one", which is a fact about where
     * the task lives in the ACCOUNT, not about the tree this window happens to draw. Both projections re-root
     * the state: PRD §7's Search sub-trees root at a task's own sub-list and PRD §4's template shadows
     * [WellKnownIds.ROOT_LIST] with its own root, so read off the drawing every live task is pathless and
     * falls back to [childTitlesLabel] or its bare title — on the release account, **sixty-odd rows all
     * reading "planning"**, which is exactly the flattening the path exists to prevent (the same symptom the
     * stale `Task.childTaskIds` walk caused), and the row bound to the user's own "writing" task was named
     * "main / planning / writing" after its place in the TEMPLATE rather than "root / long term / socialize /
     * english / writing", where it lives.
     *
     * So a task the naming source's tree holds is named **exactly as that tree's own menu names it** — its
     * path AND the titles along it read from there, or the shared root cell would be titled by whichever tree
     * is drawn. Everything else is named from the drawn tree, which is where a template-owned task lives.
     * What is *offered* and what is *filtered out* stay questions about the drawn tree: the cell being edited
     * is one of its cells, and its siblings and ancestors are the ones the user can see.
     *
     * Two whole-tree walks, and only in a window drawing a projection; the account's own tree passes no
     * [namingSource] and still walks once (ADR 0009).
     */
    fun changeTaskMenuEntries(
        state: SchedulerState,
        cellId: CellId,
        draftText: String,
        excludeTaskId: TaskId? = null,
        namingSource: SchedulerState = state,
    ): List<ChangeTaskMenuEntry> {
        // One walk of the tree for the whole menu — the sort and every row's label read it (ADR 0009).
        val drawnPaths = shortestTaskTreePaths(state)
        val sourcePaths = if (namingSource === state) drawnPaths else shortestTaskTreePaths(namingSource)
        // The sort's first key is "has a path at all", so the merge is what keeps the rows in PRD §4's
        // order (shortest first) instead of dropping every live task into the pathless tail.
        val paths = if (namingSource === state) drawnPaths else drawnPaths + sourcePaths
        val matching = eligibleAssignTaskIds(state, cellId, draftText, paths, excludeTaskId)
        // PRD §4 *Appearance* — see above. Both halves are read off the DRAWN tree, like everything else the
        // menu offers or hides: it is that tree's cell the user is editing, and its own session (the §4
        // template window and the Search window each carry theirs).
        val sessionEntryTaskId =
            state.editSession
                ?.takeIf { it.cellId == cellId }
                ?.treeBefore?.cells?.get(cellId)?.taskId
        val unchangedTaskId = state.cells[cellId]?.taskId?.takeIf { it == sessionEntryTaskId }
        val rivals = matching.filter { it != unchangedTaskId }
        val rows =
            when {
                // A rival exists: every match is listed, the cell's own task included — that row is what
                // renders selected (purple), and dropping it would leave the menu unable to say which of
                // the identical-looking paths the cell is on.
                rivals.isNotEmpty() -> matching
                unchangedTaskId != null && taskHasTimelineHistory(state, unchangedTaskId) -> emptyList()
                else -> return emptyList()
            }
        return buildList {
            add(ChangeTaskMenuEntry(taskId = null, label = "New task"))
            for (taskId in rows) {
                add(
                    ChangeTaskMenuEntry(
                        taskId = taskId,
                        label =
                            if (taskId in sourcePaths) changeTaskMenuLabel(namingSource, taskId, sourcePaths)
                            else changeTaskMenuLabel(state, taskId, drawnPaths),
                    ),
                )
            }
        }
    }

    /**
     * PRD §8 calendar edit window — the same two-menu structure as the tree's Change Task menu, but
     * without a cell: there is no sibling/ancestor list to forbid, so it offers "New task" (first
     * row) plus every existing user task whose title exactly matches [draftText]. [excludeTaskId] is
     * the task already represented by the current draft/selection. This lets the calendar window
     * create a task (taskId left null) or reuse an existing one, exactly like Edit Mode in the tree.
     */
    /**
     * A task the app may **place at an instant**: a **leaf** (the scheduler places leaves, never a parent —
     * a parent is a grouping) that **still lives in the tree** (some cell points at it). That second half
     * excludes a *tombstone* — a task with no cell, kept alive only to keep its calendar panels / records
     * labelled (see [purgeOrphanTasks] and the reducer's tombstone handling). A tombstone can't be scheduled
     * (it has no cell, so [schedulableLeaves] skips it) and the user has removed it from the tree, so it
     * must not be offered back as a reusable task in the title / id menus.
     *
     * Asked by the two surfaces that name a task to put somewhere — PRD §8's calendar block editor and PRD
     * §7's task picker ([taskPickerEntries]) — and it is deliberately the same predicate
     * `SchedulerReducer.reduceForceTaskStart` enforces, so neither menu can offer a task the intent behind
     * it would then refuse.
     */
    /**
     * User rule 2026-12-01 (*"The user can remove a task from a task tree easily and still add it to the calendar"*):
     * **what the user can lay on the calendar by hand** — a titled leaf, the global root aside, in a tree or not. What the
     * planner hands time to is narrower ([isPlaceableTask]): a task taken out of every tree has no share to be planned by.
     */
    fun isAddableTask(state: SchedulerState, taskId: TaskId): Boolean =
        !isRootTask(taskId) && state.tasks[taskId]?.title?.isNotBlank() == true && isLeafTask(state, taskId)

    fun isPlaceableTask(state: SchedulerState, taskId: TaskId): Boolean =
        // Never the global root (anomaly 2026-11-19: with an empty tree it was a leaf, and placeable here alone — the
        // schedulable leaves and the manual add each said "not the root" on their own; they ask this now).
        !isRootTask(taskId) && isLeafTask(state, taskId) && isInTreeOrFulfils(state, taskId)

    /**
     * The cell's id menu ([changeTaskMenuEntries]) for a field that names a task without being a cell: every task whose
     * title IS [draftText] — the same exact match, the same order, the same label (a task the tree does not hold reads
     * `[dead]`) — with no "New task" row and no "placeable" restriction, since it designates a task rather than putting
     * one somewhere. The Search window's "Changed element" filter asks it (a history unit can be about any task).
     */
    fun taskIdentityMenuEntries(state: SchedulerState, draftText: String): List<ChangeTaskMenuEntry> {
        if (draftText.isBlank()) return emptyList()
        val paths = shortestTaskTreePaths(state)
        return matchingUserTaskIds(state, draftText.trim(), paths)
            .map { ChangeTaskMenuEntry(taskId = it, label = changeTaskMenuLabel(state, it, paths)) }
    }

    fun calendarTaskMenuEntries(
        state: SchedulerState,
        draftText: String,
        excludeTaskId: TaskId? = null,
    ): List<ChangeTaskMenuEntry> {
        val paths = shortestTaskTreePaths(state)
        val matching = matchingUserTaskIds(state, draftText, paths, excludeTaskId).filter { isPlaceableTask(state, it) }
        return buildList {
            add(ChangeTaskMenuEntry(taskId = null, label = "New task"))
            for (taskId in matching) {
                add(ChangeTaskMenuEntry(taskId = taskId, label = changeTaskMenuLabel(state, taskId, paths)))
            }
        }
    }

    /**
     * One row of a read-only rendering of a task's sub-tree: its title and the same for its children.
     * A plain title tree — nothing here identifies a cell, because this is a *preview* of what a sub-list
     * holds, not a slice of the tree the user can edit.
     */
    data class TaskOutlineNode(val title: String, val children: List<TaskOutlineNode>)

    /**
     * PRD §4: what a **default-sub-tree row bound to an existing task brings along** — that task's OWN
     * sub-tree. A sub-list belongs to the task id, not to the cell, so the template has no say in what
     * appears under such a row; the window draws this beneath it (greyed, uneditable) instead of the
     * template children it keeps but cannot apply.
     *
     * Blank-titled cells are skipped (a tombstone or the trailing empty cell of a sub-list is not something
     * the graft will produce). Depth is capped at [TASK_OUTLINE_MAX_DEPTH]: mirroring means the same task can
     * appear under many parents, and a preview must not be able to walk further than the user can read.
     */
    fun taskSubtreeOutline(
        state: SchedulerState,
        taskId: TaskId,
        depth: Int = 0,
    ): List<TaskOutlineNode> {
        if (depth >= TASK_OUTLINE_MAX_DEPTH) return emptyList()
        val listId = state.tasks[taskId]?.childListId ?: return emptyList()
        val list = state.lists[listId] ?: return emptyList()
        return list.cellIds.mapNotNull { cellId ->
            val childTaskId = state.cells[cellId]?.taskId ?: return@mapNotNull null
            val title = state.tasks[childTaskId]?.title.orEmpty()
            if (title.isBlank()) return@mapNotNull null
            TaskOutlineNode(title, taskSubtreeOutline(state, childTaskId, depth + 1))
        }
    }

    /** How deep [taskSubtreeOutline] descends before it stops. */
    private const val TASK_OUTLINE_MAX_DEPTH = 12

    /**
     * PRD §8 calendar edit window default selection: unlike the tree (where "New task" is the default),
     * the calendar pre-selects the **first actual task** of the menu — so a panel reuses an existing
     * leaf task by default and only creates a new one when the user explicitly picks the "New task" row.
     * Returns that task's id, or null when the menu offers no real task (only "New task").
     */
    fun calendarDefaultMenuTaskId(entries: List<ChangeTaskMenuEntry>): TaskId? =
        entries.firstOrNull { it.taskId != null }?.taskId

    /**
     * Title suggestions restricted to titles that name at least one **placeable** task ([isPlaceableTask]) —
     * a parent task is never somewhere the app can put the now-line. Same ordering as [titleSuggestions].
     * The PRD §8 calendar block editor and the PRD §7 task picker both ask it.
     */
    fun placeableTaskTitleSuggestions(state: SchedulerState, input: String): List<String> =
        titleSuggestions(state, input).filter { title ->
            state.titleToTaskIds[title].orEmpty().any { isPlaceableTask(state, it) }
        }

    /** The placeable task a chosen title suggestion designates, if any — the calendar editor's and the
     * picker's one answer to "which task is this title". */
    fun placeableTaskIdForTitle(state: SchedulerState, title: String): TaskId? =
        state.titleToTaskIds[title].orEmpty().firstOrNull { isPlaceableTask(state, it) }

    /** PRD §14: a reminder choice for the "add a checked reminder" id menu — its stable id and title. */
    data class ReminderMenuEntry(val id: String, val title: String)

    /**
     * PRD §14: ensure every reminder has a stable, unique [ChoreEntry.id]. Blank ids (legacy entries, or a
     * row freshly added in the manager) are filled with `reminder-{n}` using the smallest free numbers,
     * leaving existing ids untouched. Run on load and whenever the reminders list is set.
     */
    fun assignReminderIds(entries: List<ChoreEntry>): List<ChoreEntry> {
        val used = entries.map { it.id }.filterTo(mutableSetOf()) { it.isNotBlank() }
        var counter = 0
        fun nextId(): String {
            while (used.contains("reminder-$counter")) counter++
            val id = "reminder-$counter"
            used.add(id)
            counter++
            return id
        }
        return entries.map { if (it.id.isBlank()) it.copy(id = nextId()) else it }
    }

    /**
     * PRD §14: the reminder id encoded in a manually-added "add a checked reminder" panel id
     * (`chore-manual/{reminderId}/{suffix}`). Blank for a brand-new (id-less) reminder → null.
     */
    private fun reminderIdOfManualPanel(panelId: String): String? =
        panelId.removePrefix(MANUAL_REMINDER_PREFIX).substringBeforeLast('/').ifBlank { null }

    /**
     * PRD §14: the **stable reminder id** of any chore tag — a manually-added `chore-manual/{reminderId}/{suffix}`
     * panel (via [reminderIdOfManualPanel]) or a generated `chore/{reminderId}/{offset}` panel — read straight
     * from the id segment (no row-index lookup, so it is stable across reorders/detach). Null when the id
     * carries no reminder id.
     */
    /**
     * PRD §11/§14: **how the reminder behind a tag announces itself** — the row's own [AlertSettings].
     *
     * A tag whose reminder is not in [chores] still alerts, with [AlertSettings.REMINDER]: that is a
     * manually placed "add a reminder" tag whose id never became a manager row, or a row struck off while its
     * checked/pinned tag stayed. Falling silent there would be the app quietly dropping a reminder the user
     * placed by hand, which is the one tag they were most deliberate about.
     */
    fun alertForReminderTag(chores: List<ChoreEntry>, tagId: String): AlertSettings {
        val reminderId = reminderIdOfChorePanel(tagId) ?: return AlertSettings.REMINDER
        return chores.firstOrNull { it.id == reminderId }?.alert ?: AlertSettings.REMINDER
    }

    fun reminderIdOfChorePanel(panelId: String): String? = when {
        panelId.startsWith(MANUAL_REMINDER_PREFIX) -> reminderIdOfManualPanel(panelId)
        panelId.startsWith("chore/") -> panelId.removePrefix("chore/").substringBefore('/').ifBlank { null }
        else -> null
    }

    /** PRD §14: the set of reminder ids that have at least one **checked** tag (a completion record). */
    fun checkedReminderIds(state: SchedulerState): Set<String> =
        state.panels.asSequence()
            .filter { it.chore && it.checked }
            .mapNotNull { reminderIdOfChorePanel(it.id) }
            .toSet()

    /**
     * PRD §14: reminder ids kept alive by a calendar tag the user placed by hand — a **checked** tag (a
     * completion) or a **pinned** tag (a placement). These are the persistent references besides the manager
     * rows: such an id survives a row being detached/removed and stays selectable in the id menus.
     */
    fun referencedReminderIds(state: SchedulerState): Set<String> =
        state.panels.asSequence()
            .filter { it.chore && (it.checked || it.pinned) }
            .mapNotNull { reminderIdOfChorePanel(it.id) }
            .toSet()

    /**
     * PRD §14: mint a stable `reminder-{n}` id that is not used by any manager reminder
     * ([SchedulerState.chores]) nor encoded in any existing manually-added "add a checked reminder" panel.
     * "Add a checked reminder" calls this when the user records a brand-new reminder (no id picked) so the
     * tag carries a real identity and shows up in the reminder id menu — a blank id is decoded as `null` by
     * [reminderIdOfManualPanel] and dropped from [allReminderEntries], so it would never be selectable.
     */
    fun freshReminderId(state: SchedulerState): String {
        val used = HashSet<String>()
        for (chore in state.chores) if (chore.id.isNotBlank()) used.add(chore.id)
        // Dodge every reminder id kept alive by a checked or pinned tag, so a brand-new reminder never
        // collides with an existing completion record or pinned placement.
        used.addAll(referencedReminderIds(state))
        var n = 0
        while (used.contains("reminder-$n")) n++
        return "reminder-$n"
    }

    /**
     * PRD §14: every **referenced** reminder identity (stable id + title) — the reminders configured in the
     * reminders manager ([SchedulerState.chores]) plus those referenced *only* by a **checked or pinned** tag
     * on the calendar (a manually-added "add reminder", or a generated tag the user checked, whose row was
     * since removed/detached). A plain unchecked, unpinned generated tag is not a reference (it regenerates
     * from its row), so it is not listed. A manager reminder wins when the same id appears in both; manager
     * reminders come first.
     */
    fun allReminderEntries(state: SchedulerState): List<ReminderMenuEntry> {
        val byId = LinkedHashMap<String, String>()
        for (chore in state.chores) {
            if (chore.id.isNotBlank() && chore.title.isNotBlank() && !byId.containsKey(chore.id)) {
                byId[chore.id] = chore.title
            }
        }
        for (panel in state.panels) {
            if (!panel.chore || !(panel.checked || panel.pinned) || panel.title.isBlank()) continue
            val rid = reminderIdOfChorePanel(panel.id) ?: continue
            if (!byId.containsKey(rid)) byId[rid] = panel.title
        }
        return byId.map { (id, title) -> ReminderMenuEntry(id, title) }
    }

    /**
     * PRD §14 reminder id menu: known reminders ([allReminderEntries]) whose title **exactly** (case-
     * insensitively) matches [draftText]. Empty text matches nothing — mirroring the task Change Task menu
     * ([matchingUserTaskIds], PRD §4): the id menu only offers reusing a reminder whose title IS the typed
     * text, so a partial draft ("y" vs "yoga") never surfaces a longer reminder and an empty field shows no
     * id menu at all. (Partial-as-you-type matches are the *title suggestion* menu's job, not the id menu's.)
     */
    fun reminderMenuEntries(state: SchedulerState, draftText: String): List<ReminderMenuEntry> {
        val q = draftText.trim()
        if (q.isEmpty()) return emptyList()
        return allReminderEntries(state).filter { it.title.equals(q, ignoreCase = true) }
    }

    /**
     * PRD §14 reminder title-suggestion menu: distinct reminder titles matching [input]. The title that IS
     * [input] is left out, exactly as the task menu's [titleSuggestions] does — picking it would only retype
     * what is already there.
     */
    fun reminderTitleSuggestions(state: SchedulerState, input: String): List<String> {
        val q = input.trim()
        return allReminderEntries(state).map { it.title }.distinct()
            .filter { it != input }
            .filter { q.isBlank() || it.contains(q, ignoreCase = true) }
    }

    /**
     * **How a task is NAMED, wherever one is named.** The one answer to "what do I print for this task?",
     * so a blank title cannot read as `(untitled)` on one surface and as nothing at all on the next.
     *
     * A blank title is not an anomaly: emptying a cell *deletes* by blanking its task's title
     * (`docs/invariants/task-tree.md`), and a blanked task stays alive for as long as a panel or a record
     * still points at it — so every surface that can name a task can be handed one of these.
     *
     * The companion rule is that a named task is **drawn in its own colour**
     * ([org.example.project.ui.TaskTitleLabel], ADR 0013): the string and the tint are asked together at
     * every site, which is why they are two functions and not two conventions.
     */
    fun taskTitleLabel(title: String?): String = title.orEmpty().ifBlank { UNTITLED_LABEL }

    /**
     * The same answer for a task the state holds. The tree's root is the one task with a name of its own
     * ([ROOT_LABEL]) — it stands for the whole tree and the user never wrote its title.
     */
    fun taskTitleLabel(state: SchedulerState, taskId: TaskId?): String =
        when (taskId) {
            null -> UNTITLED_LABEL
            WellKnownIds.ROOT_TASK -> ROOT_LABEL
            else -> taskTitleLabel(state.tasks[taskId]?.title)
        }

    /** The tree's own placeholder for a task with no title. */
    const val UNTITLED_LABEL: String = "(untitled)"

    /** What the root is called where it is named at all — the relative-priority and category scope menus: its title. */
    const val ROOT_LABEL: String = ROOT_TASK_TITLE

    /** PRD §14: the reminder id of the first known reminder with this exact [title], if any. */
    fun reminderIdForTitle(state: SchedulerState, title: String): String? =
        allReminderEntries(state).firstOrNull { it.title == title }?.id

    /** PRD §14: the title of the known reminder with this [id], if any. */
    fun reminderTitleForId(state: SchedulerState, id: String): String? =
        allReminderEntries(state).firstOrNull { it.id == id }?.title

    /**
     * The name a task tree carries by default: `tree-YYYY-MM-DD` for the local day [nowMillis] falls in.
     * What a fresh account's first tree — the task under the root it starts with — is titled (see
     * [org.example.project.scheduler.ui.TaskSchedulerViewModel.prepareLoadedState], [TaskTreesAsTasks.seeded]).
     */
    fun defaultTaskTreeTitle(
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): String = "tree-" + Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(timeZone).date

    fun changeTaskMenuSelectedIndex(
        entries: List<ChangeTaskMenuEntry>,
        selectedAssignTaskId: TaskId?,
    ): Int {
        if (entries.isEmpty()) return -1
        if (selectedAssignTaskId == null) return 0
        return entries.indexOfFirst { it.taskId == selectedAssignTaskId }
    }

    fun titleSimilarity(title: String, input: String): Int {
        if (input.isEmpty()) return 0
        return when {
            title.equals(input, ignoreCase = true) -> 3
            title.startsWith(input, ignoreCase = true) -> 2
            title.contains(input, ignoreCase = true) -> 1
            else -> 0
        }
    }

    fun totalOccurrencesForTitle(state: SchedulerState, title: String): Int =
        state.titleToTaskIds[title]
            .orEmpty()
            .sumOf { state.tasks[it]?.occurrences?.size ?: 0 }

    /**
     * Title suggestions for edit mode (PRD §4 Menu 2).
     * Sort: similarity → alphabetical → taskId count → total occurrence count.
     */
    fun titleSuggestions(state: SchedulerState, input: String): List<String> =
        state.titleToTaskIds
            // The global root names no task a cell can hold (user rule 2026-11-19: renamed "Task trees", it was offered
            // for every "a" or "e" typed): only a title some other task bears.
            .filterValues { ids -> ids.any { !isRootTask(it) } }.keys
            .filter { it != input }
            .filter { input.isEmpty() || it.contains(input, ignoreCase = true) }
            .sortedWith(
                compareByDescending<String> { titleSimilarity(it, input) }
                    .thenBy { it }
                    .thenBy { state.titleToTaskIds[it]?.size ?: 0 }
                    .thenBy { totalOccurrencesForTitle(state, it) },
            )

    fun linkChildUnderParent(
        tasks: Map<TaskId, Task>,
        parentId: TaskId,
        childId: TaskId,
    ): Map<TaskId, Task> {
        val parent = tasks[parentId] ?: return tasks
        if (childId in parent.childTaskIds) return tasks
        val linked = tasks + (parentId to parent.copy(childTaskIds = parent.childTaskIds + childId))
        // PRD §9 (user rule 2026-10-03): a task with a set of tasks that gets children hands it to them — the set is a
        // child's by default, unless it has one of its own. The parent stops being schedulable, so the set it held is
        // only ever worth time through them.
        val child = linked[childId] ?: return linked
        if (parent.fulfilment.isEmpty() || child.fulfilment.isNotEmpty()) return linked
        return linked + (childId to child.copy(fulfilment = parent.fulfilment - childId))
    }

    fun addTitleMapping(
        titleToTaskIds: Map<String, List<TaskId>>,
        title: String,
        taskId: TaskId,
    ): Map<String, List<TaskId>> {
        val updated = (titleToTaskIds[title].orEmpty() + taskId).distinct()
        return titleToTaskIds + (title to updated)
    }

    fun removeTitleMapping(
        titleToTaskIds: Map<String, List<TaskId>>,
        title: String,
        taskId: TaskId,
    ): Map<String, List<TaskId>> {
        val remaining = titleToTaskIds[title].orEmpty() - taskId
        return if (remaining.isEmpty()) titleToTaskIds - title else titleToTaskIds + (title to remaining)
    }

    /**
     * PRD §9 (user rule 2026-10-03): [kept] grown by **the tasks a set of tasks keeps** ([Task.fulfilment]) — a task whose
     * set holds a kept task is referenced by it ("listen to Spanish" in the tree keeps the pathless "watch videos
     * explaining chemistry in Spanish" that fulfils it), and so on down a chain, to a fixed point.
     */
    fun keptWithTheirSets(tasks: Map<TaskId, Task>, kept: Set<TaskId>): Set<TaskId> {
        val withSets = tasks.values.filter { it.fulfilment.isNotEmpty() }
        if (withSets.isEmpty()) return kept
        val result = kept.toHashSet()
        var grew = true
        while (grew) {
            grew = false
            for (task in withSets) {
                if (task.id !in result && task.fulfilment.keys.any { it in result }) {
                    result += task.id
                    grew = true
                }
            }
        }
        return result
    }

    /**
     * PRD §9 / `docs/scheduler_score.md` § *Sets of tasks*: **what an hour of [source] counts as for every other task**,
     * through its set of tasks ([Task.fulfilment]) and theirs — transitive, a chain multiplying its fractions, the best
     * chain where several reach the same task, a cycle cut. Only the tasks in [among] (the plan's tasks) are named.
     */
    fun fulfilmentCredits(tasks: Map<TaskId, Task>, source: TaskId, among: Set<TaskId>): Map<TaskId, Double> {
        val best = HashMap<TaskId, Double>()
        fun walk(id: TaskId, rate: Double, path: Set<TaskId>) {
            for ((target, fraction) in tasks[id]?.fulfilment.orEmpty()) {
                if (target == source || target in path) continue
                val r = rate * fraction.coerceIn(0.0, 1.0)
                if (r <= 0.0 || r <= (best[target] ?: 0.0)) continue
                best[target] = r
                walk(target, r, path + target)
            }
        }
        walk(source, 1.0, setOf(source))
        return best.filterKeys { it in among }
    }

    fun purgeOrphanTasks(state: SchedulerState): SchedulerState {
        // PRD §4: a childless task that loses all its cell pointers is purged *unless* it has a task
        // record (§8) — such tasks linger only to keep showing their recorded periods in the calendar.
        // A task referenced by a calendar panel is also kept, so a scheduled task deleted from the tree
        // survives until the next refresh cuts and records its in-progress period (§9).
        // A **detached parent** ([isDetachedParentTask]) is kept too: its sub-tree is real user data that
        // belongs to the task id, so re-assigning that id restores it.
        val withCells = taskIdsWithCells(state)
        // User rule 2026-12-01 (*"deleted would mean the user removed the id of the task from anywhere in the db. The user
        // can remove a task from a task tree easily and still add it to the calendar, but completely wiping it out should
        // need some navigations in a tree of rows"*): **a titled task the user made is kept** when its last cell goes —
        // it is in no tree, no more. Only what an open Edit Mode typed through and left (A, then AB: [SchedulerEditSession.
        // draftTaskIds]) and a blank-titled task are collected here; the rest leaves by "Delete" in its own actions
        // ([org.example.project.scheduler.state.SchedulerIntent.WipeTasks]).
        val drafts = (state.editSession?.draftTaskIds.orEmpty() + state.searchEditSession?.draftTaskIds.orEmpty()).toSet()
        val made = state.tasks.values.filter { it.title.isNotBlank() && it.id !in drafts }.map { it.id }
        val referenced =
            (
                withCells + made +
                    setOf(WellKnownIds.ROOT_TASK) +
                    state.tasks.filterValues { it.record.isNotEmpty() }.keys +
                    state.panels.mapNotNull { it.taskId } + state.hiddenPanels.mapNotNull { it.panel.taskId } +
                    state.tasks.keys.filter { isDetachedParentTask(state, it, withCells) }
                ).let { keptWithTheirSets(state.tasks, it) }
        // User rule 2026-11-03: *"There should not be placeholder for things that are deleted"*. A task no cell holds
        // keeps no sub-list of placeholders alone: the list and its empty cells go, and naming the task in a cell again
        // makes a new one, as for any task without one. Its rows were sent to the server for nothing.
        val emptyLists =
            state.tasks.values.mapNotNull { task ->
                task.childListId?.takeIf { task.id !in withCells && !isRootTask(task.id) }
                    ?.let { id -> state.lists[id] }
                    ?.takeIf { list -> list.cellIds.all { state.cells[it]?.taskId == null } }
            }
        val gone = emptyLists.mapTo(HashSet()) { it.id }
        val goneCells = emptyLists.flatMapTo(HashSet()) { it.cellIds }
        val tasks =
            state.tasks
                .filterKeys { it in referenced }
                .mapValues { (_, task) ->
                    task.copy(
                        childTaskIds = task.childTaskIds.filter { it in referenced },
                        childListId = task.childListId?.takeIf { it !in gone },
                    )
                }
        val titleToTaskIds = buildTitleIndex(tasks)
        if (gone.isEmpty()) return state.copy(tasks = tasks, titleToTaskIds = titleToTaskIds)
        return state.copy(
            tasks = tasks,
            titleToTaskIds = titleToTaskIds,
            lists = state.lists - gone,
            cells = state.cells - goneCells,
            expanded = state.expanded - goneCells,
        )
    }

    /**
     * PRD §4: drop every cell, sublist, and task of a subtree *detached from the root* — the children left
     * dangling under a cell that was emptied (in this model only a titled cell owns a child sublist, so an
     * emptied parent's subtree is no longer part of the tree). Without this, those orphaned cells keep their
     * tasks alive, so a "removed" task id still surfaces in the title / id suggestion menus.
     *
     * Reachability walks the tree from the root list, descending into a cell's child sublist only when its
     * task has a **non-blank** title. Whatever it doesn't reach is detached and removed, then [purgeOrphanTasks]
     * drops the now cell-less tasks. Call only at committed edit boundaries ([evaluatePostEditCleanup] — exit
     * edit / empty selection / move), never mid-keystroke, so a transient blank while renaming a parent (which
     * the live tree shows between keystrokes) does not delete its children.
     */
    fun pruneDetachedTree(state: SchedulerState): SchedulerState {
        val reachableCells = mutableSetOf<CellId>()
        val reachableLists = mutableSetOf<CellListId>()
        // PRD §4: the root list, plus the sub-list of every **detached parent** — a titled task whose last
        // cell was re-pointed at another id ([isDetachedParentTask]). Its sub-tree is not reachable from the
        // root anymore, but it is not detached *from its task* either, so it is kept alive to come back with
        // the id. A cell emptied to delete it blanks the title, which is exactly what excludes it here.
        val withCells = taskIdsWithCells(state)
        val detachedRoots =
            state.tasks.keys.mapNotNull { taskId ->
                state.tasks[taskId]?.childListId?.takeIf { isDetachedParentTask(state, taskId, withCells) }
            }
        // [WellKnownIds.ROOT_LIST] is seeded as well as [SchedulerState.rootListId]: every tree in the
        // account is rooted there (SchedulerState.empty, withTaskTreeLoaded, projectDefaultSubtree), so for
        // all of them this is the same list twice. It matters for the ONE projection that re-roots the state
        // elsewhere — an expanded Search row's sub-tree
        // ([org.example.project.scheduler.state.projectSearchSubtree]), rooted at a task's own sub-list: a
        // cell of the real root is reachable from neither that root nor a detached parent, and without this
        // seed the first edit boundary in that window would prune it out of the tree.
        // [WellKnownIds.ROOT_CELL_LIST] joins them for the same reason: the root cell is reachable from
        // neither [SchedulerState.rootListId] (it sits ABOVE it) nor a detached parent, so without this seed
        // the first edit boundary would prune the row the whole tree is drawn under — and, in a Search
        // sub-tree, would prune it out of the live tree.
        val queue =
            ArrayDeque(
                listOf(state.rootListId, WellKnownIds.ROOT_LIST, WellKnownIds.ROOT_CELL_LIST) + detachedRoots,
            )
        while (queue.isNotEmpty()) {
            val listId = queue.removeFirst()
            if (!reachableLists.add(listId)) continue
            val list = state.lists[listId] ?: continue
            for (cellId in list.cellIds) {
                reachableCells.add(cellId)
                val task = state.cells[cellId]?.taskId?.let { state.tasks[it] } ?: continue
                if (task.title.isNotBlank()) task.childListId?.let { queue.add(it) }
            }
        }
        // Nothing detached → only the regular orphan-task purge is needed (and the common case stays cheap).
        if (reachableCells.size == state.cells.size && reachableLists.size == state.lists.size) {
            return purgeOrphanTasks(state)
        }
        val cells = state.cells.filterKeys { it in reachableCells }
        val lists = state.lists.filterKeys { it in reachableLists }
        val tasks =
            state.tasks.mapValues { (_, task) ->
                task.copy(
                    occurrences = task.occurrences.filter { it in reachableCells },
                    childListId = task.childListId?.takeIf { it in reachableLists },
                )
            }
        val expanded = state.expanded.filterTo(mutableSetOf()) { it in reachableCells }
        return purgeOrphanTasks(state.copy(cells = cells, lists = lists, tasks = tasks, expanded = expanded))
    }

    /**
     * PRD §7 *Search*: [taskId] renamed to [title]. A **task-level** rename, for the surfaces that rename a task they may
     * have no cell for (a task cut from the tree). The title index is rebuilt with it. The receiver itself when nothing
     * changes; the caller refuses a blank title (a blank title is how a CELL deletes).
     */
    fun withTaskRenamed(state: SchedulerState, taskId: TaskId, title: String): SchedulerState {
        val task = state.tasks[taskId]?.takeIf { it.title != title } ?: return state
        val tasks = state.tasks + (taskId to task.copy(title = title))
        return state.copy(tasks = tasks, titleToTaskIds = buildTitleIndex(tasks))
    }

    fun buildTitleIndex(tasks: Map<TaskId, Task>): Map<String, List<TaskId>> {
        val byTitle = mutableMapOf<String, MutableList<TaskId>>()
        for (task in tasks.values) {
            byTitle.getOrPut(task.title) { mutableListOf() }.add(task.id)
        }
        return byTitle.mapValues { (_, ids) -> ids.distinct() }
    }

    // ----- PRD §4 tree copy / paste serialization --------------------------------------------

    /**
     * A copied cell: its [title], the (populated) subtree beneath it, plus the PRD §4 priority-weight
     * table values needed to reproduce it — [rowWeights] is this cell's per-column value row (aligned to
     * its parent sub-list's columns) and [childHeader] is the weight-column header of the sub-list it
     * parents — together, the weight **table** of every sub-list the copy walks. With the deep-copy
     * window's "priority tables" switch off, [rowWeights] instead holds the single share the table
     * produced (`[0.375]` for 37.5 % of its sub-list) and [childHeader] stays the default one column, so
     * the paste rebuilds those percentages without the table that encoded them. [minMinutes] is the PRD §10 minimum time of this node's task (null when the clipboard text
     * carried no min-time appendix entry for it, e.g. a plain title tree, so paste keeps the default).
     *
     * [taskId] is the copied cell's own task **identity**, so pasting back into the tree lands on that very
     * task rather than on a duplicate of it (ADR 0012). Null when the clipboard text carried no id line —
     * a plain title tree, or a pre-1.6.0 payload — and paste then mints a fresh task as it always did.
     *
     * PRD §13 "copy" / "deep copy" additionally carry everything the cell's Edit window holds:
     * [resilience] (`side-dev/README.md`'s per-kind multipliers — what the two screen switches used to be),
     * [scheduleUnit] and [text]. All three default to the *empty* value, which is also what a task the
     * clipboard said nothing about keeps, so they round-trip exactly and never need a null.
     */
    data class CopiedNode(
        val title: String,
        val children: List<CopiedNode>,
        val taskId: TaskId? = null,
        val rowWeights: List<Double> = listOf(1.0),
        val childHeader: List<Double> = listOf(1.0),
        val minMinutes: Int? = null,
        /** `side-dev/README.md`: the task's resilience overrides, kind by kind. Empty = every default. */
        val resilience: Map<String, Double> = emptyMap(),
        /**
         * PRD §5: the **titles** of the categories the task carries. Titles rather than ids because the
         * clipboard is text a person reads, and because a category is attached BY NAME everywhere else in
         * the app — a paste therefore lands on the category of that name where the account already has one
         * and mints it where it has not, which is exactly what typing the name into the row's field does.
         */
        val categories: List<String> = emptyList(),
        val scheduleUnit: List<ScheduleUnitEntry> = emptyList(),
        val text: String = "",
        /**
         * PRD §13 **"copy task id"**: this node is a bare **reference** to a task — the id and nothing else,
         * the shape `Ctrl+C` and the cell menu write ([TASK_ID_REFERENCE_PREFIX]). It says nothing about a
         * title, a field or a child, so the only thing a paste can make of it is a **mirror**: an id naming
         * no live titled task, or one the target cell cannot hold, is a no-op rather than a task rebuilt
         * under the blank title that deletes (PRD §4).
         */
        val reference: Boolean = false,
    )

    /** PRD §4 default priority-weight row/column header — omitted from the serialized text. */
    private val DEFAULT_WEIGHTS: List<Double> = listOf(1.0)

    /**
     * PRD §4 separator between the tree section and the trailing title-keyed appendices, as builds before
     * 1.6.0 wrote them. A lone form-feed line. Nothing emits it any more — the clipboard text is now the
     * readable shape below — but [parseTreeText] still reads it, so text copied by an older build pastes.
     */
    const val COPY_SECTION_SEPARATOR: String = "\u000C"
    const val COPIED_TASKS_SECTION_HEADER: String = "Copied tasks:"

    /**
     * PRD §4/§13 **"copy task id (ctrl c)"**: the whole of that clipboard shape — this prefix and the task
     * id, one line per task, and nothing else. It is a sentence no other application writes, which is the
     * point: a paste can tell it apart from text the user copied elsewhere, so the chord and the menu entry
     * can hand a cell an identity with no window and no confirmation. A title that happens to read like one
     * is escaped ([escapeTitleField]), exactly as a title that reads like an attribute line is.
     */
    const val TASK_ID_REFERENCE_PREFIX: String = "OmniApp task id: "

    /**
     * PRD §13 "deep copy": the depth a fresh account starts at, and the value the window's **reset** button
     * returns to. A depth of 1 is the cell alone (what the menu's plain "copy" takes), 2 is the cell and its
     * children. The live value is [SchedulerState.deepCopyMaxDepth] — one number for the whole account, which
     * the deep-copy window edits and §4's Ctrl+X then copies by without asking.
     */
    const val DEEP_COPY_DEFAULT_DEPTH: Int = 20

    /** The deep-copy depth the window (and therefore the account setting) accepts. */
    val DEEP_COPY_DEPTH_RANGE: IntRange = 1..999

    /**
     * PRD §4 `Ctrl+X`: the whole sub-tree, however deep it runs. The account's
     * [SchedulerState.deepCopyMaxDepth] is the **deep-copy window's** number — the chord asks nobody and
     * cuts nothing off. (`Ctrl+C` no longer copies a sub-tree at all: see [taskIdReferenceText].)
     */
    const val FULL_SUBTREE_DEPTH: Int = Int.MAX_VALUE

    /**
     * PRD §13 deep-copy window: **what** a copy carries, beside how deep it goes. Three switches, one
     * account-wide answer each ([SchedulerState.copyIncludeIds], [SchedulerState.copyPriorityTables],
     * [SchedulerState.copyIncludeText]) — the window edits them and every copy in the app then obeys them,
     * exactly as the depth setting already worked. Editing them in the window and finding `Ctrl+X` still
     * carrying what they turned off is the drift the one-answer-per-account rule exists to prevent. They say
     * what a copy of a TASK carries, so "copy task id" ([taskIdReferenceText]) obeys none of them.
     *
     * - [includeIds] off ⇒ no `- id:` line. The copy is then indistinguishable from text the app did not
     *   write, which is the point: it pastes back as **new** tasks (and, PRD §7, seeds the default sub-tree
     *   under the leaves it mints), never as a mirror or a restore of the tasks it came from.
     * - [priorityTables] off ⇒ the sub-list weight **tables** (the cell's weight row and the header of the
     *   sub-list it parents) are replaced by the one number they exist to produce: the cell's **percentage
     *   of its own sub-list**. Pasting that back reproduces the percentages — a single weight column whose
     *   values are the shares — but not the table that happened to encode them.
     * - [includeText] off ⇒ no `- text:` block. Everything else the edit window holds still travels.
     */
    data class CopyOptions(
        val includeIds: Boolean = true,
        val priorityTables: Boolean = true,
        val includeText: Boolean = true,
        val includePriorityPercentages: Boolean = true,
        val includeMinimumTime: Boolean = true,
        /**
         * User 2026-11-27 (*"all the tree with only the id for each node"*): off, a node that has an id is written as its
         * id alone — a task as the reference a paste turns back into it ([TASK_ID_REFERENCE_PREFIX]) — in place of its
         * title; a node without one keeps its title, so the tree keeps its shape.
         */
        val includeTitles: Boolean = true,
        val excludeTitle: String = "",
    ) {
        companion object {
            /** The account's answers (what every copy uses unless a caller says otherwise). */
            fun from(state: SchedulerState): CopyOptions =
                CopyOptions(
                    includeIds = state.copyIncludeIds,
                    priorityTables = state.copyPriorityTables,
                    includeText = state.copyIncludeText,
                    includePriorityPercentages = state.copyIncludePriorityPercentages,
                    includeMinimumTime = state.copyIncludeMinimumTime,
                    includeTitles = state.copyIncludeTitles,
                    excludeTitle = state.copyExcludeTitle,
                )
        }
    }

    /**
     * An attribute line's marker. Everything indented one level under a title line and starting with it
     * describes that task; anything else at that indent is a child task. A title that really starts with
     * `- ` is escaped (`\- `), so a task can never be read as one of its own attributes.
     */
    private const val ATTR_MARKER: String = "- "

    // The attribute names. They are prose on purpose — the clipboard text is meant to be read by a human —
    // and this is their only copy: the parser matches against these same constants.
    private const val ATTR_ID: String = "id"
    private const val ATTR_MIN_TIME: String = "minimum time"
    /** The pre-resilience switch. Still READ so an older clipboard pastes; nothing writes it. */
    private const val ATTR_NO_SCREEN: String = "can be done during a no-screen period"

    /**
     * PRD §5: `- category: <title>`, one line per category the task carries. One line each rather than a
     * comma-separated list, so a title holding a comma needs no second escaping rule.
     */
    private const val ATTR_CATEGORY: String = "category"

    /**
     * `side-dev/README.md` § *Restrictive Period*: one line per resilience override, `- resilience to <kind>:
     * <n> %`. The kind is spelled out because it is what a person reading the clipboard needs; the value is a
     * percentage because that is what the multiplier means — 0 % is forbidden, 100 % is unaffected.
     *
     * It is written in the kind's own name and READ through [PeriodKinds.migrateStoredKind], so a clipboard
     * cut before the 2026-09-12 rename still pastes onto the kind it meant.
     */
    private const val ATTR_RESILIENCE: String = "resilience to"
    private const val ATTR_WEIGHTS: String = "priority weights"
    private const val ATTR_COLUMNS: String = "sub-list weight columns"
    private const val ATTR_SHARE: String = "priority in its sub-list"
    private const val ATTR_UNIT: String = "schedule unit"
    private const val ATTR_TEXT: String = "text"

    /** True when the cell points at a task with a non-blank title (a real, copyable cell). */
    private fun isPopulated(state: SchedulerState, cellId: CellId): Boolean {
        val taskId = state.cells[cellId]?.taskId ?: return false
        return state.tasks[taskId]?.title?.isNotBlank() == true
    }

    /**
     * Build the copied subtree rooted at [cellId] from the task's shared child list (populated cells).
     * [remainingDepth] counts the levels still to take, this node included — so 1 stops here.
     *
     * [options] is what the copy carries (PRD §13): the id and the text are simply dropped when their
     * switch is off, and with [CopyOptions.priorityTables] off the weight table is replaced by the single
     * number it produces — the cell's **share of its own sub-list**, stored as its one weight so that
     * pasting the forest back reproduces exactly those percentages.
     */
    private fun copiedSubtree(
        state: SchedulerState,
        cellId: CellId,
        remainingDepth: Int,
        options: CopyOptions,
        /** The tasks above, on this path: a task met again (a cycle, allowed since 2026-12-20) is copied without its children. */
        above: Set<TaskId> = emptySet(),
    ): CopiedNode? {
        val cell = state.cells[cellId]
        val taskId = cell?.taskId
        val task = taskId?.let { state.tasks[it] }
        val title = task?.title.orEmpty()
        if (options.excludeTitle.isNotBlank() && title == options.excludeTitle) return null
        val childList = task?.childListId?.let { state.lists[it] }
        val rowWeights =
            if (options.priorityTables) cell?.priorityWeights ?: DEFAULT_WEIGHTS
            else listOf(roundedShare(RelativePriorityDomain.cellShare(state, cellId)))
        // Without the tables there is no header to carry: the shares above ARE the single column.
        val childHeader = if (options.priorityTables) childList?.weightColumns ?: DEFAULT_WEIGHTS else DEFAULT_WEIGHTS
        val children =
            if (remainingDepth <= 1 || taskId == null || taskId in above) emptyList()
            else childList?.cellIds.orEmpty()
                .filter { isPopulated(state, it) }
                .mapNotNull { copiedSubtree(state, it, remainingDepth - 1, options, above + taskId) }
        return CopiedNode(
            title = title,
            children = children,
            taskId = taskId.takeIf { options.includeIds },
            rowWeights = rowWeights,
            childHeader = childHeader,
            minMinutes = task?.minimumMinutes,
            resilience = task?.resilience.orEmpty(),
            categories = task?.categoryIds.orEmpty().mapNotNull { state.categoryById(it)?.title },
            scheduleUnit = task?.scheduleUnit.orEmpty(),
            text = if (options.includeText && taskId != null) MdDomain.copiedText(state, taskId) else "",
        )
    }

    /**
     * PRD §13 cell contextual menu "deep copy": the cells' tasks serialized to the same text
     * [copyTreeText] produces — so they paste back (Ctrl+V) with their schedule unit, their text, their
     * no-screen switch, their minimum time and their weight row restored.
     *
     * [maxDepth] is how many levels are taken, each cell itself counting as the first: 1 is the cells alone
     * (what the menu's "copy" took before it became "copy task id"), the deep-copy window's own number is
     * anything above, and [FULL_SUBTREE_DEPTH] is §4's Ctrl+X. Empty when nothing in [cellIds] holds a titled task, or when [maxDepth] is below 1 (there is
     * then nothing to copy).
     *
     * [options] defaults to the account's three switches — what the deep-copy window last asked for.
     */
    fun copyCellsText(
        state: SchedulerState,
        cellIds: List<CellId>,
        maxDepth: Int = 1,
        options: CopyOptions = CopyOptions.from(state),
    ): String {
        if (maxDepth < 1) return ""
        val nodes = cellIds.filter { isPopulated(state, it) }
            .mapNotNull { copiedSubtree(state, it, maxDepth, options) }
        if (nodes.isEmpty()) return ""
        return renderCopiedNodes(nodes, options)
    }

    /**
     * PRD §4/§13 **"copy task id"** — the cell menu's entry and `Ctrl+C`, which are one gesture: [cellIds]'
     * tasks as the bare [TASK_ID_REFERENCE_PREFIX] reference lines [parseTreeText] reads back. One line per
     * DISTINCT task, in the cells' own order, so a block that mirrors one task twice names it once. Empty
     * when nothing in [cellIds] holds a task the app itself minted — the copy is then a no-op.
     *
     * The deep-copy window's three switches deliberately do **not** apply: they say what a copy of a *task*
     * carries, and this copy is the identity alone (`copyIncludeIds` off would leave nothing to write).
     */
    fun taskIdReferenceText(state: SchedulerState, cellIds: List<CellId>): String =
        cellIds.filter { isPopulated(state, it) }
            .mapNotNull { state.cells[it]?.taskId }
            .filter { isUserTaskId(it) }
            .distinct()
            .joinToString("\n") { TASK_ID_REFERENCE_PREFIX + it.value }

    /**
     * PRD §13: the cells a right-click's "copy task id" / "deep copy" acts on. Right-clicking **inside** a
     * multi-selection copies the whole block — the very block §4's Ctrl+C takes, so the menu and the chord
     * never disagree — while a right-click on a cell outside the selection copies that cell alone.
     */
    fun contextMenuCopyTargets(
        state: SchedulerState,
        selection: SchedulerSelection,
        cellId: CellId,
    ): List<CellId> {
        if (!isInActiveSelection(selection, cellId)) return listOf(cellId)
        val block = orderedActiveSelectionInList(state, selection)?.second.orEmpty()
        return if (cellId in block) block else listOf(cellId)
    }

    /**
     * PRD §13 deep-copy window: the titles along ONE path down to the deepest level a copy of [maxDepth]
     * levels would reach — the deepest branch under whichever of [cellIds] reaches furthest, cut to
     * [maxDepth] entries (that cell's own title being the first). Shorter when the sub-tree runs out first,
     * empty when none of them holds a titled task. The window prints it so the number reads as a real place
     * in the tree, and taking the deepest of the copied cells keeps it the path the depth actually bites on.
     */
    fun deepCopyPathTitles(state: SchedulerState, cellIds: List<CellId>, maxDepth: Int): List<String> {
        if (maxDepth < 1) return emptyList()
        val path = ArrayList<String>()
        // A mirrored task cannot contain itself, but the walk is guarded anyway: a cycle here would be an
        // unbounded descent on the UI thread, and the window redraws it on every keystroke.
        val seen = HashSet<CellId>()
        var current: CellId? =
            cellIds
                .filter { isPopulated(state, it) }
                .maxByOrNull { subtreeHeight(state, it, maxDepth, seen) }
        while (current != null && path.size < maxDepth && seen.add(current)) {
            val task = state.cells[current]?.taskId?.let { state.tasks[it] } ?: break
            path.add(task.title)
            val children =
                task.childListId?.let { state.lists[it] }?.cellIds.orEmpty()
                    .filter { isPopulated(state, it) && it !in seen }
            // The deepest branch — measured over the whole depth asked for, not just the levels
            // still to show, so raising the number EXTENDS the path instead of switching branches.
            current = children.maxByOrNull { subtreeHeight(state, it, maxDepth, seen) }
        }
        return path
    }

    /** Height of the populated sub-tree at [cellId] (a leaf is 1), never counted beyond [limit]. */
    private fun subtreeHeight(state: SchedulerState, cellId: CellId, limit: Int, seen: Set<CellId>): Int {
        if (limit <= 1) return 1
        val task = state.cells[cellId]?.taskId?.let { state.tasks[it] } ?: return 1
        val children =
            task.childListId?.let { state.lists[it] }?.cellIds.orEmpty()
                .filter { isPopulated(state, it) && it !in seen }
        if (children.isEmpty()) return 1
        return 1 + children.maxOf { subtreeHeight(state, it, limit - 1, seen) }
    }

    private fun formatWeights(weights: List<Double>): String = weights.joinToString(", ") { it.toString() }

    /**
     * A cell's share of its sub-list, rounded to the two decimals of a percentage the clipboard prints
     * (PRD §13, "priority tables off"). Rounding here rather than at the render keeps the copy and the
     * paste at the same number: the text says what the node holds, so a second round trip changes nothing.
     */
    private fun roundedShare(share: Double): Double = (share * 10_000.0).roundToInt() / 10_000.0

    /** `0.375` → `37.5`, with no trailing `.0` — the percentage as a person would write it. */
    private fun formatSharePercent(share: Double): String {
        val percent = (share * 10_000.0).roundToInt() / 100.0
        val whole = percent.toLong()
        return if (percent == whole.toDouble()) whole.toString() else percent.toString()
    }

    /** `37.5 %` (or `37.5`) → `0.375`; null when it is not a number, so the paste is a no-op. */
    private fun parseSharePercent(value: String): Double? {
        val percent = value.removeSuffix("%").trim().toDoubleOrNull() ?: return null
        if (percent < 0.0) return null
        return roundedShare(percent / 100.0)
    }

    /**
     * PRD §4 Cut: the selected cells' subtrees serialized to the app's clipboard text (see
     * [renderCopiedNodes] for the shape). Uses the consecutive selection block when there is one, otherwise
     * the main selection. Empty when nothing populated is selected.
     *
     * Ctrl+X takes the **entire** sub-tree and asks nothing: [maxDepth] defaults to [FULL_SUBTREE_DEPTH].
     * The account's [SchedulerState.deepCopyMaxDepth] belongs to the deep-copy window — the chord is the
     * gesture for "all of it", and the window is the one that cuts a copy short. *What* each node carries
     * is still the account's ([CopyOptions.from]), so the window's three switches govern the chord too.
     */
    fun copyTreeText(
        state: SchedulerState,
        selection: SchedulerSelection,
        maxDepth: Int = FULL_SUBTREE_DEPTH,
        options: CopyOptions = CopyOptions.from(state),
    ): String = copyCellsText(state, copyTreeTargets(state, selection), maxDepth, options)

    /**
     * The cells §4's Ctrl+C / Ctrl+X act on: the consecutive selection block when there is one, otherwise
     * the main selection alone. The id copy, the cut and the menu all need the same list, so they read it
     * from here.
     */
    fun copyTreeTargets(state: SchedulerState, selection: SchedulerSelection): List<CellId> =
        orderedActiveSelectionInList(state, selection)?.second
            ?: selection.main?.let { listOf(it) }.orEmpty()

    /**
     * Serialize a copied forest to the clipboard text [parseTreeText] reads back. **It has to be readable**
     * (PRD §4/§13): what lands in the clipboard is the user's copy of their task as much as it is the app's,
     * so every field is a named line in prose rather than a packed token, and a multi-line task text is
     * carried as its own indented block instead of an escaped one-liner.
     *
     * A tab-indented title line per task, then — one level deeper — one `- <name>: <value>` line per thing
     * the cell holds (its task id, its minimum time, the edit window's screen switch, its priority-weight row, the
     * weight columns of the sub-list it parents), the schedule unit as one `- <step>: <n> min` line per
     * step a level deeper still, and the task text verbatim under `- text:`. The task's children follow at
     * the title line's own indent + 1, after its attributes.
     *
     * Only the id and the minimum time are always written; everything else is omitted at its default value,
     * so an ordinary task stays a title and two lines. [options] drops what the deep-copy window's switches
     * turned off, and swaps the weight table for its percentage.
     */
    private fun renderTaskSummary(nodes: List<CopiedNode>, options: CopyOptions): List<String> {
        val seen = LinkedHashSet<String>()
        val lines = ArrayList<String>()

        fun addIfNeeded(node: CopiedNode) {
            val key = node.taskId?.value ?: node.title
            if (!seen.add(key)) return
            val fields = ArrayList<String>()
            if (options.includeMinimumTime) {
                fields += "minimum time: ${node.minMinutes ?: DEFAULT_MINIMUM_MINUTES} min"
            }
            if (options.includeIds && node.taskId != null) {
                fields += "id: ${node.taskId.value}"
            }
            if (options.includeText && node.text.isNotBlank()) {
                fields += "text: ${escapeField(node.text)}"
            }
            if (fields.isEmpty()) return
            val name = if (!options.includeTitles && node.taskId != null) TASK_ID_REFERENCE_PREFIX + node.taskId.value else escapeTitleField(node.title)
            lines += "- $name: ${fields.joinToString(", ")}"
        }

        fun walk(ns: List<CopiedNode>) {
            for (n in ns) {
                addIfNeeded(n)
                walk(n.children)
            }
        }

        walk(nodes)
        return lines
    }

    private fun renderCopiedNodes(nodes: List<CopiedNode>, options: CopyOptions = CopyOptions()): String {
        val sb = StringBuilder()
        fun line(depth: Int, content: String) {
            repeat(depth) { sb.append('\t') }
            sb.append(content).append('\n')
        }
        fun attribute(depth: Int, name: String, value: String) = line(depth, "$ATTR_MARKER$name: $value")
        fun render(ns: List<CopiedNode>, depth: Int) {
            for (n in ns) {
                val d = depth + 1
                // User 2026-11-27: titles off, a task with its id is its id reference alone.
                val idOnly = !options.includeTitles && n.taskId != null
                line(depth, if (idOnly) TASK_ID_REFERENCE_PREFIX + n.taskId!!.value else escapeTitleField(n.title))
                // The identity first: pasting back into the tree lands on this very task (ADR 0012).
                if (!idOnly) n.taskId?.let { attribute(d, ATTR_ID, it.value) }
                if (options.includeMinimumTime) {
                    attribute(d, ATTR_MIN_TIME, "${n.minMinutes ?: DEFAULT_MINIMUM_MINUTES} min")
                }
                // `side-dev/README.md`: one line per resilience that differs from what a FRESH task carries
                // ([Task.DEFAULT_RESILIENCE]), sorted so a copy is stable. An ordinary on-screen task
                // therefore says nothing about a screen — exactly as its edit window reads — and a kind the
                // destination account has never heard of is harmless because the paste path starts from those
                // same defaults.
                for (kind in (n.resilience.keys + Task.DEFAULT_RESILIENCE.keys).sorted()) {
                    val value = PeriodKinds.resilienceFor(n.resilience, kind)
                    if (value == PeriodKinds.resilienceFor(Task.DEFAULT_RESILIENCE, kind)) continue
                    attribute(d, "$ATTR_RESILIENCE $kind", "${formatSharePercent(value)} %")
                }
                // PRD §5: the categories the task carries, by name and in the order it carries them.
                for (name in n.categories) attribute(d, ATTR_CATEGORY, escapeField(name))
                // PRD §13: the whole weight table of every sub-list travels — this cell's value row, and
                // the weight columns of the sub-list it parents — unless the window's switch asked for the
                // percentage those two produce instead, which is written on every node (it IS the copy).
                if (options.priorityTables) {
                    if (n.rowWeights != DEFAULT_WEIGHTS) attribute(d, ATTR_WEIGHTS, formatWeights(n.rowWeights))
                    if (n.children.isNotEmpty() && n.childHeader != DEFAULT_WEIGHTS) {
                        attribute(d, ATTR_COLUMNS, formatWeights(n.childHeader))
                    }
                } else if (options.includePriorityPercentages) {
                    attribute(d, ATTR_SHARE, "${formatSharePercent(n.rowWeights.firstOrNull() ?: 1.0)} %")
                }
                // Task text is intentionally not part of the tree payload anymore. It is listed once in the
                // human-facing summary below the tree, and the parser still accepts legacy clipboard text
                // blocks for backward compatibility.
                if (n.scheduleUnit.isNotEmpty()) {
                    line(d, "$ATTR_MARKER$ATTR_UNIT:")
                    for (step in n.scheduleUnit) {
                        line(d + 1, "$ATTR_MARKER${escapeField(step.title)}: ${step.spanMinutes} min")
                    }
                }
                render(n.children, depth + 1)
            }
        }
        render(nodes, 0)
        val summary = renderTaskSummary(nodes, options)
        if (summary.isNotEmpty()) {
            sb.append('\n')
            sb.append(COPIED_TASKS_SECTION_HEADER).append('\n')
            for (line in summary) {
                sb.append(line).append('\n')
            }
        }
        return sb.toString()
    }

    private fun parseWeights(csv: String): List<Double>? {
        if (csv.isBlank()) return null
        val result = ArrayList<Double>()
        for (part in csv.split(',')) result.add(part.trim().toDoubleOrNull() ?: return null)
        return result
    }

    /** How many leading tabs [line] carries — its depth in the serialized tree. */
    private fun indentOf(line: String): Int {
        var i = 0
        while (i < line.length && line[i] == '\t') i++
        return i
    }

    /**
     * PRD §4 Paste: parse the app's clipboard text (see [renderCopiedNodes]) into a forest carrying the
     * priority weight values, the per-task minimum times and everything the edit window holds — or null
     * when [text] is not in that format (an unknown attribute, an unparseable value, a real tab inside a
     * title, an indentation jump of more than one level, or nothing populated). The strictness is what
     * makes paste a no-op for arbitrary clipboard text. A plain tab-indented title tree still parses —
     * weights default and min-times stay null, so paste leaves them at their defaults.
     */
    fun parseTreeText(text: String): List<CopiedNode>? {
        if (text.isBlank()) return null
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        // PRD §4/§13 "copy task id" first: a payload of bare id references is not a tree at all, and its
        // nodes carry no title the tree parse below could build one from. The shape is decided BEFORE it is
        // read, so a reference naming an id the app never mints is a no-op — never a task titled after the
        // reference line, which is what falling through to the title-tree parse would have made of it.
        if (isTaskIdReferenceText(lines)) return parseTaskIdReferences(lines)
        // A form-feed section line is the pre-1.6.0 shape (tree + title-keyed appendices). Nothing writes
        // it any more, but a clipboard filled by an older build must still paste.
        if (lines.any { it == COPY_SECTION_SEPARATOR }) return parseLegacyTreeText(lines)
        return parseReadableTreeText(lines)
    }

    /**
     * PRD §4/§13: is [lines] the **"copy task id"** shape at all — every non-blank line a
     * [TASK_ID_REFERENCE_PREFIX] line, and at least one of them? Asked before the ids are read, so that a
     * payload the app plainly wrote is answered by [parseTaskIdReferences] alone and never falls through to
     * the title-tree parse below (which would turn a malformed one into a task *titled* after it).
     */
    private fun isTaskIdReferenceText(lines: List<String>): Boolean {
        val nonBlank = lines.map { it.trim() }.filter { it.isNotEmpty() }
        return nonBlank.isNotEmpty() && nonBlank.all { it.startsWith(TASK_ID_REFERENCE_PREFIX) }
    }

    /**
     * PRD §4/§13 **"copy task id"**: one bare reference node per line — and null on an id [isUserTaskId]
     * refuses, which keeps a paste from ever pointing a cell at the tree's own `task/root`.
     */
    private fun parseTaskIdReferences(lines: List<String>): List<CopiedNode>? =
        lines.map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
            val taskId = TaskId(line.removePrefix(TASK_ID_REFERENCE_PREFIX).trim())
            if (!isUserTaskId(taskId)) return null
            CopiedNode(title = "", children = emptyList(), taskId = taskId, reference = true)
        }

    private fun parseReadableTreeText(lines: List<String>): List<CopiedNode>? {
        val headerAt = lines.indexOfLast { it.trim() == COPIED_TASKS_SECTION_HEADER }
        val effectiveLines = if (headerAt >= 0) lines.take(headerAt) else lines
        val entries = ArrayList<MutableCopiedNode>()
        val depths = ArrayList<Int>()
        var i = 0
        while (i < effectiveLines.size) {
            val depth = indentOf(effectiveLines[i])
            val rest = effectiveLines[i].substring(depth)
            if (rest.isBlank()) {
                i++
                continue
            }
            // An attribute with no task above it, or a real tab inside a title (a spreadsheet row pasted
            // in) → not our format, so paste stays a no-op.
            if (rest.startsWith(ATTR_MARKER) || rest.contains('\t')) return null
            val node = MutableCopiedNode(title = unescapeField(rest))
            entries.add(node)
            depths.add(depth)
            i++
            // Everything marked and indented one level under the title describes THIS task.
            while (i < effectiveLines.size) {
                val d = indentOf(effectiveLines[i])
                val body = effectiveLines[i].substring(d)
                if (body.isBlank()) {
                    i++
                    continue
                }
                if (d != depth + 1 || !body.startsWith(ATTR_MARKER)) break
                i++
                val field = body.removePrefix(ATTR_MARKER)
                when (field) {
                    "$ATTR_UNIT:" -> {
                        // One `- <step>: <n> min` line per step, in order, a level deeper.
                        while (i < effectiveLines.size) {
                            val sd = indentOf(effectiveLines[i])
                            val step = effectiveLines[i].substring(sd)
                            if (step.isBlank()) {
                                i++
                                continue
                            }
                            if (sd != depth + 2 || !step.startsWith(ATTR_MARKER)) break
                            node.scheduleUnit.add(parseUnitStep(step.removePrefix(ATTR_MARKER)) ?: return null)
                            i++
                        }
                    }
                    "$ATTR_TEXT:" -> {
                        // The verbatim block: in the modern format the block is indented deeper than the
                        // marker, but older 1.6-era clipboard payloads kept the text at the same indent as
                        // the attribute itself. Keep accepting both: the block ends before the next task or
                        // attribute line, while blank lines stay part of the text.
                        val textLines = ArrayList<String>()
                        while (i < effectiveLines.size) {
                            val nextDepth = indentOf(effectiveLines[i])
                            val nextBody = effectiveLines[i].substring(nextDepth)
                            if (nextBody.isBlank()) {
                                textLines.add("")
                                i++
                                continue
                            }
                            if (nextDepth <= depth || (nextDepth == depth + 1 && nextBody.startsWith(ATTR_MARKER))) break
                            textLines.add(if (nextDepth >= depth + 2) nextBody else nextBody)
                            i++
                        }
                        node.text = textLines.joinToString("\n")
                    }
                    else -> if (!applyAttribute(node, field)) return null
                }
            }
        }
        return assembleForest(entries, depths)
    }

    /** Apply one `<name>: <value>` attribute to [node]; false when it is not one we write. */
    private fun applyAttribute(node: MutableCopiedNode, field: String): Boolean {
        val colon = field.indexOf(':')
        if (colon < 0) return false
        val name = field.substring(0, colon)
        val value = field.substring(colon + 1).trim()
        when (name) {
            // Only the shape the app itself mints: anything else is not our clipboard text, and paste
            // must stay a no-op rather than build a task under the id the tree reserves (the root).
            ATTR_ID -> node.taskId = TaskId(value).takeIf { isUserTaskId(it) } ?: return false
            ATTR_MIN_TIME -> node.minMinutes = value.removeSuffix(" min").trim().toIntOrNull() ?: return false
            // The pre-resilience switch, read-only: "can be done during a no-screen period" is exactly a
            // resilience of 1 to "no on-screen task" — i.e. NO override, since 1 is that kind's default —
            // and "no" is the 0 an on-screen task carries.
            ATTR_NO_SCREEN -> when (value) {
                "yes" -> node.resilience.remove(PeriodKinds.NO_SCREEN)
                "no" -> node.resilience[PeriodKinds.NO_SCREEN] = 0.0
                else -> return false
            }
            ATTR_CATEGORY -> unescapeField(value).trim().takeIf { it.isNotEmpty() }?.let(node.categories::add)
            ATTR_WEIGHTS -> node.rowWeights = parseWeights(value) ?: return false
            ATTR_COLUMNS -> node.childHeader = parseWeights(value) ?: return false
            // The percentage form of the two above (the deep-copy window's "priority tables" switch, off).
            // It lands as the node's single weight, so a sub-list of shares rebuilds those very shares.
            ATTR_SHARE -> node.rowWeights = listOf(parseSharePercent(value) ?: return false)
            else -> {
                // `- resilience to <kind>: <n> %`. The kind is part of the attribute NAME, so it is matched
                // by prefix rather than by equality — the one attribute of the format whose name varies.
                if (!name.startsWith("$ATTR_RESILIENCE ")) return false
                // Read through [PeriodKinds.migrateStoredKind], exactly as a stored payload's resilience map
                // is: a clipboard written before the 2026-09-12 rename spells the kind `no on-screen task`,
                // and left un-migrated that pastes as a USER-DEFINED kind of that name — whose default is 0,
                // so the `0 %` that made the task on-screen is read as redundant and DROPPED, and the task
                // comes back off-screen. The one reading of a stored kind name, here too.
                val kind = PeriodKinds.migrateStoredKind(name.removePrefix("$ATTR_RESILIENCE "))
                if (kind.isEmpty()) return false
                val parsed = parseSharePercent(value) ?: return false
                val clamped = PeriodKinds.clamp(parsed)
                if (clamped == PeriodKinds.defaultResilience(kind)) node.resilience.remove(kind)
                else node.resilience[kind] = clamped
            }
        }
        return true
    }

    /** `<step title>: <n> min` — the title is taken up to the LAST colon, so a title may hold one. */
    private fun parseUnitStep(field: String): ScheduleUnitEntry? {
        if (!field.endsWith(" min")) return null
        val head = field.dropLast(" min".length)
        val colon = head.lastIndexOf(':')
        if (colon < 0) return null
        val span = head.substring(colon + 1).trim().toIntOrNull() ?: return null
        return ScheduleUnitEntry(unescapeField(head.substring(0, colon)), span)
    }

    /** Nest a flat list of nodes by their indent; null on a jump of more than one level, or on nothing. */
    private fun assembleForest(entries: List<MutableCopiedNode>, depths: List<Int>): List<CopiedNode>? {
        if (entries.isEmpty()) return null
        val roots = ArrayList<MutableCopiedNode>()
        val ancestors = ArrayList<MutableCopiedNode>() // ancestors[d] = current node at depth d
        for (i in entries.indices) {
            val depth = depths[i]
            if (depth > ancestors.size) return null // indentation jumped more than one level
            val node = entries[i]
            if (depth == 0) roots.add(node) else ancestors[depth - 1].children.add(node)
            while (ancestors.size > depth) ancestors.removeAt(ancestors.size - 1)
            ancestors.add(node)
        }
        return roots.map { it.toImmutable() }
    }

    /**
     * The pre-1.6.0 clipboard shape: a tab-indented tree whose lines carry `w=` / `h=` / `ns=` fields, then
     * [COPY_SECTION_SEPARATOR]-delimited appendices keyed by task title (minimum times, schedule units,
     * texts). Kept read-only so a clipboard filled by an older build still pastes; nothing writes it.
     */
    private fun parseLegacyTreeText(allLines: List<String>): List<CopiedNode>? {
        val sections = ArrayList<List<String>>()
        var start = 0
        for (i in allLines.indices) {
            if (allLines[i] == COPY_SECTION_SEPARATOR) {
                sections.add(allLines.subList(start, i))
                start = i + 1
            }
        }
        sections.add(allLines.subList(start, allLines.size))

        // Appendix 1: `<escaped title>\t<minutes>` per distinct task. A malformed line → not our format.
        val minByTitle = HashMap<String, Int>()
        for (line in sections.getOrElse(1) { emptyList() }) {
            if (line.isBlank()) continue
            val tab = line.indexOf('\t')
            if (tab < 0) return null
            val minutes = line.substring(tab + 1).toIntOrNull() ?: return null
            minByTitle[unescapeField(line.substring(0, tab))] = minutes
        }

        // Appendix 2: `<escaped task>\t<escaped step title>\t<minutes>`, one line per step, in order.
        val unitByTitle = HashMap<String, MutableList<ScheduleUnitEntry>>()
        for (line in sections.getOrElse(2) { emptyList() }) {
            if (line.isBlank()) continue
            val fields = line.split('\t')
            if (fields.size != 3) return null
            val span = fields[2].toIntOrNull() ?: return null
            unitByTitle.getOrPut(unescapeField(fields[0])) { ArrayList() }
                .add(ScheduleUnitEntry(unescapeField(fields[1]), span))
        }

        // Appendix 3: `<escaped task>\t<escaped text>` — the text escaped onto one line.
        val textByTitle = HashMap<String, String>()
        for (line in sections.getOrElse(3) { emptyList() }) {
            if (line.isBlank()) continue
            val tab = line.indexOf('\t')
            if (tab < 0) return null
            textByTitle[unescapeField(line.substring(0, tab))] = unescapeField(line.substring(tab + 1))
        }

        val entries = ArrayList<MutableCopiedNode>()
        val depths = ArrayList<Int>()
        for (line in sections[0]) {
            val depth = indentOf(line)
            val rest = line.substring(depth)
            if (rest.isBlank()) continue
            val fields = rest.split('\t')
            val node = MutableCopiedNode(title = unescapeField(fields[0]))
            for (field in fields.drop(1)) {
                when {
                    field.startsWith("w=") -> node.rowWeights = parseWeights(field.removePrefix("w=")) ?: return null
                    field.startsWith("h=") -> node.childHeader = parseWeights(field.removePrefix("h=")) ?: return null
                    // The pre-1.6.0 no-screen flag: `1` = the task needs no screen, which under the
                    // resilience model is simply NO override against "no on-screen task" (its default is 1).
                    field.startsWith("ns=") ->
                        when (field.removePrefix("ns=")) {
                            "1" -> node.resilience.remove(PeriodKinds.NO_SCREEN)
                            "0" -> node.resilience[PeriodKinds.NO_SCREEN] = 0.0
                            else -> return null
                        }
                    else -> return null // a real tab in content / unknown field → not our format
                }
            }
            node.minMinutes = minByTitle[node.title]
            node.scheduleUnit.addAll(unitByTitle[node.title].orEmpty())
            node.text = textByTitle[node.title].orEmpty()
            entries.add(node)
            depths.add(depth)
        }
        return assembleForest(entries, depths)
    }

    private class MutableCopiedNode(
        val title: String,
        val children: MutableList<MutableCopiedNode> = mutableListOf(),
        var rowWeights: List<Double> = listOf(1.0),
        var childHeader: List<Double> = listOf(1.0),
        val resilience: MutableMap<String, Double> = Task.DEFAULT_RESILIENCE.toMutableMap(),
        val categories: MutableList<String> = mutableListOf(),
        var taskId: TaskId? = null,
        var minMinutes: Int? = null,
        val scheduleUnit: MutableList<ScheduleUnitEntry> = mutableListOf(),
        var text: String = "",
    ) {
        fun toImmutable(): CopiedNode =
            CopiedNode(
                title = title,
                children = children.map { it.toImmutable() },
                taskId = taskId,
                rowWeights = rowWeights,
                childHeader = childHeader,
                minMinutes = minMinutes,
                resilience = resilience.toMap(),
                categories = categories.toList(),
                scheduleUnit = scheduleUnit.toList(),
                text = text,
            )
    }

    /** Escapes a title onto one line. A user-written title must never be mistaken for a copied-task
     * attribute, a field entry or the summary footer marker that follows the tree payload.
     */
    private fun escapeTitleField(s: String): String {
        val escaped = escapeField(s)
        // A title that reads like an attribute line, like the summary header, or like a "copy task id"
        // reference is escaped — the three shapes the parser would otherwise read instead of a title.
        val ambiguous =
            escaped.startsWith(ATTR_MARKER) ||
                escaped == COPIED_TASKS_SECTION_HEADER ||
                escaped.startsWith(TASK_ID_REFERENCE_PREFIX)
        return if (ambiguous) "\\$escaped" else escaped
    }

    /** Escapes a tab-separated field (a title, a schedule-unit step name) onto one line. */
    private fun escapeField(s: String): String =
        buildString {
            for (c in s) when (c) {
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\t' -> append("\\t")
                '\u000C' -> append("\\f")
                else -> append(c)
            }
        }

    private fun unescapeField(s: String): String =
        buildString {
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (s[i + 1]) {
                        'n' -> append('\n')
                        't' -> append('\t')
                        'f' -> append('\u000C')
                        '\\' -> append('\\')
                        else -> append(s[i + 1])
                    }
                    i += 2
                } else {
                    append(c)
                    i++
                }
            }
        }
}

/**
 * The instant plans the calendar showed ([SchedulerDomain.instantDisplayPlan]), kept across windows: what a position
 * shows is planned once for what it is a function of (the caller's keys), and scrolling back shows the same thing. Read
 * and written from the display's background fills: each write replaces a whole snapshot, so a lost race only loses an
 * entry, never mixes two. Bounded: one attached plan, and [MAX_CHUNKS] chunks of one key.
 */
class InstantDisplayCache {
    private class Snapshot(
        val attachedKey: Any?,
        val attached: List<TaskPanel>?,
        /** How far [attached] was made: a window reaching further makes it again, further. */
        val attachedUntil: Long,
        val chunkKey: Any?,
        val chunks: Map<Long, List<TaskPanel>>,
    )

    @kotlin.concurrent.Volatile
    private var snapshot = Snapshot(null, null, Long.MIN_VALUE, null, emptyMap())

    /** The plan continuing from the front, made to [until] at least ([compute] is asked to make it to [until]). */
    fun attached(key: Any?, until: Long, compute: (Long) -> List<TaskPanel>): List<TaskPanel> {
        val now = snapshot
        if (now.attached != null && now.attachedKey == key && now.attachedUntil >= until) return now.attached
        val plan = compute(until)
        val after = snapshot
        snapshot = Snapshot(key, plan, until, after.chunkKey, after.chunks)
        return plan
    }

    fun chunk(key: Any?, k: Long, compute: () -> List<TaskPanel>): List<TaskPanel> {
        val now = snapshot
        if (now.chunkKey == key) now.chunks[k]?.let { return it }
        val plan = compute()
        val after = snapshot
        val kept = if (after.chunkKey == key) after.chunks else emptyMap()
        val trimmed = if (kept.size < MAX_CHUNKS) kept else kept.entries.sortedBy { kotlin.math.abs(it.key - k) }.take(MAX_CHUNKS - 1).associate { it.toPair() }
        snapshot = Snapshot(after.attachedKey, after.attached, after.attachedUntil, key, trimmed + (k to plan))
        return plan
    }

    companion object {
        /** Chunks kept: a few windows' worth around where the calendar is. */
        const val MAX_CHUNKS: Int = 16
    }
}

/**
 * **Lines worded only when they are first read** — the rule state a run read and the rules it returned, as the History
 * window shows them ([SchedulerRunRules], `SchedulerRunEntry`). Worded inside the fill they were ~15 % of the
 * instantaneous scheduler's first ten seconds after a launch (R86, 2026-12-11), for a window nobody may open.
 * What they are worded from is immutable, so reading them later reads the same.
 */
internal class LazyLines(compute: () -> List<String>) : AbstractList<String>() {
    private val lines by lazy(compute)
    override val size: Int get() = lines.size
    override fun get(index: Int): String = lines[index]
}
