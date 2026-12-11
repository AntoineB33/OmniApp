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
 * PRD §6 / `docs/scheduler/scheduler_requirements.md`: what one run of the scheduler read and what it answered, kept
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
                if (cellId in state.expanded) {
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
        while (current != null) {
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
     * PRD §1 *Constraint 2* / PRD §4 *Filtering*: the tasks a candidate's own sub-tree must not contain
     * when assigned to [cellId] — **the cell's ancestor path**, and nothing more. A candidate holding one of
     * its own ancestors would be its own descendant, which is the infinite mirrored cycle Constraint 2
     * exists to forbid. Root-level cells have no ancestors, so anything may be assigned there.
     *
     * It used to be the union of the ancestors' whole **sub-trees** (the "parents set"): with a→c and b→c,
     * a cell under b was refused the candidate a, because c would then sit twice inside b's sub-tree. That
     * is a fourth constraint the PRD never states — *Filtering* is "already in the same list, or in the
     * cell's ancestor path", and Constraint 1 forbids a repeat within one **list**, which two different
     * lists under one parent are not. Recurring under many parents is mirroring, the thing the tree is for
     * (Constraint 3), and on a real account that rule hid the id menu for **a third** of the (empty cell,
     * existing title) pairs in the tree — the user types a title that exists and gets no id row at all.
     *
     * It was also the second answer to a question the tree already answered: [canMoveTaskIntoList] asks
     * exactly this one (the target's ancestors against the moving task's descendants), so the very layout
     * the menu refused could be built by dragging the cell there instead. One rule, one funnel.
     */
    private fun assignCollisionScope(state: SchedulerState, cellId: CellId): Set<TaskId> =
        ancestorTaskIds(state, cellId)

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
        val newAncestors = ancestorTaskIds(state, targetCellId)
        val subtree = descendantTaskIds(state, movingTaskId)
        if (newAncestors.any { it in subtree }) return false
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

    /** [withEvolutions] false: the weights' answer alone, what a presence formula's `priority` reads ([PresenceEvolutions]). */
    fun absoluteTaskPriorities(state: SchedulerState, atMillis: Long? = null, withEvolutions: Boolean = true): Map<TaskId, Double> {
        // User rule 2026-11-16: a weight given as a formula of the instant is read at [atMillis] (null: now).
        val at by lazy { atMillis ?: org.example.project.scheduler.state.SchedulerReducer.clock.nowMillis() }
        fun weightOf(cell: org.example.project.scheduler.model.Cell, c: Int): Double =
            if (c == 0 && cell.weightFormula.isNotBlank()) cellWeightAt(cell, at) else cell.priorityWeights.getOrElse(c) { defaultWeightAt(c) }
        val cellsByTask = HashMap<TaskId, MutableList<CellId>>()
        for (cell in state.cells.values) {
            val taskId = cell.taskId ?: continue
            if (!isPopulatedCell(state, cell.id)) continue
            cellsByTask.getOrPut(taskId) { mutableListOf() }.add(cell.id)
        }

        // Per-list cache of (column absolute weights, per-column populated sums).
        val listCache = HashMap<CellListId, Pair<List<Double>, List<Double>>>()
        fun listInfo(listId: CellListId): Pair<List<Double>, List<Double>> =
            listCache.getOrPut(listId) {
                val list = state.lists[listId]
                val absW = columnAbsoluteWeights(list?.weightColumns ?: listOf(1.0))
                val populated =
                    list?.cellIds?.filter { isPopulatedCell(state, it) }.orEmpty()
                val colSums =
                    absW.indices.map { c ->
                        populated.sumOf { weightOf(state.cells[it]!!, c) }
                    }
                absW to colSums
            }

        fun cellWeight(cell: org.example.project.scheduler.model.Cell): Double {
            val (absW, colSums) = listInfo(cell.parentListId)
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
        fun listWeightSum(listId: CellListId): Double {
            val (absW, colSums) = listInfo(listId)
            return absW.indices.sumOf { c -> if (colSums[c] > 0.0) absW[c] else 0.0 }
        }

        val memo = HashMap<TaskId, Double>()
        val visiting = HashSet<TaskId>()

        fun absolute(taskId: TaskId): Double {
            if (taskId == WellKnownIds.ROOT_TASK) return 1.0
            memo[taskId]?.let { return it }
            if (!visiting.add(taskId)) return 0.0 // cycle guard (constraints forbid real cycles)
            var sum = 0.0
            for (cellId in cellsByTask[taskId].orEmpty()) {
                val cell = state.cells[cellId] ?: continue
                val totalWeight = listWeightSum(cell.parentListId)
                if (totalWeight == 0.0) continue
                val parent = parentTaskIdOfList(state, cell.parentListId) ?: continue
                sum += absolute(parent) * (cellWeight(cell) / totalWeight)
            }
            visiting.remove(taskId)
            memo[taskId] = sum
            return sum
        }

        // The root task is left OUT of the answer. It is what every percentage is a share *of* — [absolute]
        // returns 1.0 for it so the walk terminates — not a row that holds a share of its own, and it only
        // reaches [cellsByTask] at all because the PRD §2 root cell points at it. Returning it would put a
        // second 1.0 beside the tasks that divide that 1.0 up, so anything summing this map (the category
        // rules' solve, the tests that assert the leaves fill the tree) would count
        // the whole tree twice.
        val byWeights = cellsByTask.keys.asSequence().filterNot(::isRootTask).associateWith { absolute(it) }
        // User rule 2026-11-19: the presence ratio target evolutions in force at [at] — the one place they are read.
        return if (!withEvolutions || state.presenceEvolutions.isEmpty()) byWeights else PresenceEvolutions.adjust(state, byWeights, at)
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
    private class FormulaTimeline(val state: SchedulerState, val leaves: List<TaskId>) : ScheduleFill.RuleStates {
        private val breakpoints = formulaBreakpoints(state)
        private val formulas =
            parsedFormulas(state).filterNot { it.constant }

        override fun at(x: Long): List<PlanTask> = ruleStateAt(state, leaves, x)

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
     * reads, instead of one walk of the panels per task.
     */
    fun calendarBoxesByTask(state: SchedulerState): Map<TaskId, List<TaskTimeRange>> {
        val boxes = HashMap<TaskId, MutableList<TaskTimeRange>>()
        for (task in state.tasks.values) if (task.record.isNotEmpty()) boxes.getOrPut(task.id) { mutableListOf() }.addAll(task.record)
        for (panel in state.panels) {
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
            state.panels.any { it.taskId == taskId && isUserPlaced(it) }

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
    fun isLeafTask(state: SchedulerState, taskId: TaskId): Boolean {
        val task = state.tasks[taskId] ?: return true
        if (task.childTaskIds.isNotEmpty()) return false
        val childListId = task.childListId ?: return true
        val list = state.lists[childListId] ?: return true
        return list.cellIds.none { state.cells[it]?.taskId != null }
    }

    /**
     * PRD §9: the *schedulable leaf* tasks — leaves of the tree ([isLeafTask]) that are real, titled
     * tasks still in the tree. Empty placeholders, the root task, tasks no longer pointed at by any
     * cell (kept only for their record, PRD §4/§8), and **blank-titled tasks** (a cell emptied to "delete"
     * the task keeps its id and lingers while panels/records still point at it) are all excluded.
     */
    fun schedulableLeaves(state: SchedulerState): List<TaskId> =
        state.tasks.keys.filter { isPlaceableTask(state, it) && state.tasks[it]?.title?.isNotBlank() == true }

    /**
     * Whether [taskId] is a task the scheduler can hand time to by where it lives: a cell of the tree holds it, or — with
     * no path at all — its set of tasks ([Task.fulfilment], user rule 2026-10-03) makes it worth time.
     */
    fun isInTreeOrFulfils(state: SchedulerState, taskId: TaskId): Boolean =
        taskHasCells(state, taskId) || state.tasks[taskId]?.fulfilment?.isNotEmpty() == true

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
     * that matter. It has to reach them, or the calendar contradicts the mode: mode 3 is *"at least one device
     * with the button on and every other one locked"*, so a declared-away stretch on an otherwise locked
     * account IS a stretch carrying both layers — a no-screen period — and the hatch has to show it. And it
     * has to arrive as an assertion, or the seam filter ([MIN_INACTIVITY_BAND_MILLIS]) would silently drop a
     * declaration shorter than a minute, hatching nothing over a period the mode was 3 for.
     *
     * Runtime state, like the flag itself ([org.example.project.scheduler.engine.SchedulerEngine.userAway]):
     * never persisted and never synced, so a restart forgets the episodes and the layer falls back to whatever
     * the OS history says. A PEER's declaration needs no equivalent — no channel carries a peer's lock history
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
     * fused, so a pinned and a non-pinned panel of the same task can sit side by side. Returns the
     * input unchanged (same order, same instance content) when nothing merges.
     */
    fun mergeSameTaskPanels(panels: List<TaskPanel>): List<TaskPanel> {
        if (panels.size < 2) return panels
        val sorted = panels.sortedBy { it.startEpochMillis }
        val result = mutableListOf<TaskPanel>()
        var changed = false
        for (panel in sorted) {
            // Fuse into an already-kept panel of the same task + pin that this one touches/overlaps.
            // Sorted by start, so a different-task panel in between leaves a gap (no overlap, PRD §8)
            // and breaks the adjacency, preventing a merge across it.
            val into = result.indexOfLast {
                it.taskId != null && it.taskId == panel.taskId && it.pinned == panel.pinned &&
                    // Two panels on different tm_levels are two blocks ([TimelineLevels]): fused, the one positioned
                    // on top would take the level of the one underneath and be hidden where that one is.
                    it.tmLevel == panel.tmLevel && it.tmShare == panel.tmShare &&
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
                changed = true
            } else {
                result.add(panel)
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
     * older build wrote with overlapping periods in it is healed rather than surfaced (CLAUDE.md).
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
                head.pinned == panel.pinned &&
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
     * nor shrink the block below [MIN_MANUAL_ENTRY_MILLIS].
     */
    fun clampResize(
        others: List<TaskTimeRange>,
        entry: TaskTimeRange,
        edge: CalendarEdge,
        value: Long,
        minLength: Long = MIN_MANUAL_ENTRY_MILLIS,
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
     * its resilience to that kind is `0`, so it may not run inside. The one reading, asked by the reducer's
     * override rule and by the calendar's drag preview alike.
     *
     * A panel with **no backing task** is refused by every kind: a calendar-only panel is a brand-new task's
     * worth of defaults, and there is nobody to have given it a value above zero for anything else.
     */
    fun periodRefuses(tasks: Map<TaskId, Task>, taskId: TaskId?, kind: String): Boolean {
        val task = taskId?.let { tasks[it] } ?: return true
        return task.resilienceFor(kind) <= 0.0
    }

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
     *
     * **The periods are read as the rules give them at the line in [tpMode]** (anomaly 2026-10-07): a period that gives
     * way to a mode-1 line ([retractsAtLine] — one that is or carries "no screen", the schedule's Sleep window among
     * them) restricts nothing there, which is the very reason the plan holds a task at a line at a screen through the
     * night. Read as stored, the window refused every task, the answer was "nothing can be scheduled", and a line left
     * bare inside a Sleep window (the user dragged its panel away) waited for the whole first stage instead of ten
     * seconds of rules at once.
     */
    fun firstSecondsGapFillable(
        state: SchedulerState,
        nowMillis: Long,
        tpMode: Int = DynamicPeriods.MODE_AT_SCREEN,
    ): Boolean {
        val end = nowMillis + FIRST_DEFINITIVE_MILLIS
        val leaves = schedulableLeaves(state)
        if (leaves.isEmpty()) return false
        val near = state.panels.filter { it.startEpochMillis < end && it.endEpochMillis > nowMillis }
        // A panel the previous rules DERIVED for a task that is no longer schedulable (the edit deleted the task the
        // line was on) covers nothing: any new set of rules drops it.
        val schedulable = leaves.toSet()
        val work = near.filter { isWorkPanel(it) && !(it.auto && it.taskId !in schedulable) }.sortedBy { it.startEpochMillis }
        val edges = near.filter { it.isRestrictivePeriod }.flatMap { listOf(it.startEpochMillis, it.endEpochMillis) }

        val config = state.periodKindConfig
        // The periods a line at a screen makes give way: they restrict nothing over these ten seconds. A screen break never
        // does (default_scheduler_rules.md: no mode condition on the breaks — a line at a screen inside one is covered).
        val retracted =
            if (tpMode != DynamicPeriods.MODE_AT_SCREEN) emptySet()
            else near.filter {
                it.isRestrictivePeriod && !it.screenBreak &&
                    retractsAtLine(RestrictivePeriod(it.startEpochMillis, it.endEpochMillis, it.restrictiveKind), nowMillis, config)
            }.mapTo(HashSet()) { it.id }

        fun kindsAt(at: Long): Set<String> =
            near.asSequence()
                .filter { it.startEpochMillis <= at && at < it.endEpochMillis }
                .filterNot { isDraggedScreenBreak(it) || it.id in retracted }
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
     * near-zero share has an enormous `tau`, and without this a fill would cost O(total history) — CLAUDE.md:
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
        panels.count { isPlanRun(it) && it.endEpochMillis > nowMillis }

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

    /**
     * `docs/scheduler_score.md` § *After a mode flip*: **how long after a flip of the mode class the big scheduler runs
     * again** — `5 min · (1−q)/q`, within [[FLIP_REPLAN_MIN_MILLIS], [FLIP_REPLAN_MAX_MILLIS]] (15 min at 0.25, 5 at
     * 0.5, the floor at 1, the two-hour ceiling at 0). The flip lays the instant schedule's policy at once (the
     * generated script adapting to a foreseen change); this is the script asking the generator for a searched plan
     * again — less often the lower `q` is (*"the current generated script will trigger less frequently a new rules
     * generator run"*), and never never.
     */
    fun flipReplanDelayMillis(q: Double): Long {
        val share = if (q.isNaN()) 0.0 else q.coerceIn(0.0, 1.0)
        if (share <= 0.0) return FLIP_REPLAN_MAX_MILLIS
        return (FLIP_REPLAN_SCALE_MILLIS * (1.0 - share) / share).toLong().coerceIn(FLIP_REPLAN_MIN_MILLIS, FLIP_REPLAN_MAX_MILLIS)
    }

    /**
     * **When the run a flip at [flipAtMillis] armed starts**: [flipReplanDelayMillis] after the flip, and — so a line
     * flapping between the mode classes never keeps the big scheduler busy more than `q` of the time — no sooner than the
     * last run from scratch's own work ([lastRunWorkMillis], ended at [lastRunEndedAtMillis]) times `(1−q)/q` after it
     * ended. Never later than [FLIP_REPLAN_MAX_MILLIS] after the flip: the script always asks again.
     *
     * R94, the probability finder ([ModeProbability]): [usualModeLengthMillis] is how long the mode flipped into usually
     * lasts, learned from the account's mode transitions. The run waits `(1 − q)` of it after the flip, so with a low `q`
     * it is spent once the new mode is likely to hold rather than on a mode about to flip back; at `q = 1` it waits nothing.
     */
    fun flipReplanDueMillis(
        flipAtMillis: Long,
        q: Double,
        lastRunEndedAtMillis: Long?,
        lastRunWorkMillis: Long,
        usualModeLengthMillis: Long? = null,
    ): Long {
        val share = if (q.isNaN()) 0.0 else q.coerceIn(0.0, 1.0)
        val byFlip = flipAtMillis + flipReplanDelayMillis(q)
        val byFinder =
            usualModeLengthMillis?.takeIf { it > 0L }
                ?.let { minOf(flipAtMillis + (it * (1.0 - share)).toLong(), flipAtMillis + FLIP_REPLAN_MAX_MILLIS) }
                ?: byFlip
        if (lastRunEndedAtMillis == null || lastRunWorkMillis <= 0L) return maxOf(byFlip, byFinder)
        val rest = if (share <= 0.0) FLIP_REPLAN_MAX_MILLIS else (lastRunWorkMillis * (1.0 - share) / share).toLong()
        val byDuty = minOf(lastRunEndedAtMillis + rest, flipAtMillis + FLIP_REPLAN_MAX_MILLIS)
        return maxOf(byFlip, byDuty, byFinder)
    }

    /** The scale of [flipReplanDelayMillis]: five minutes at `q = 0.5`. */
    const val FLIP_REPLAN_SCALE_MILLIS: Long = 5L * 60 * 1000

    /** The shortest wait after a flip before the big scheduler runs again: the rule-change debounce. */
    const val FLIP_REPLAN_MIN_MILLIS: Long = 1_000L

    /** The longest: two hours, whatever `q` is — a flip never leaves the policy standing for good. */
    const val FLIP_REPLAN_MAX_MILLIS: Long = 2L * 60 * 60 * 1000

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
     * Two halves, both needed. *Auto*: only the fill's own picks are the scheduler's answer — a pinned or
     * hand-drawn panel is § *Starting timeline* input, as fixed past the front as before it, and so is a
     * materialized record of what happened. *Past the front*: a panel whose END is beyond it is not covered by
     * the guarantee, including one straddling it — the guarantee is over `t < t_1`, so a run whose length the
     * front did not bound is unsettled as a whole.
     */
    fun isProvisionalPanel(panel: TaskPanel, definitiveFrontMillis: Long): Boolean =
        panel.auto && panel.endEpochMillis > definitiveFrontMillis

    /**
     * PRD §9 calculation event #1 (the line moving on): how far the plan may fall short of `now + 168 h` before it is
     * extended (1 hour) — so the rolling goal is met by one extension per hour of the line, not one per tick. Without
     * the slack the plan would be short again the instant its fill finished and re-fire forever — the self-retriggering
     * shape that kept the release app's window from ever presenting (2026-07-28).
     */
    const val HORIZON_REFILL_MARGIN_MILLIS: Long = 60L * 60 * 1000

    /**
     * PRD §9 calculation event #1 (rolling horizon): the instant the plan materialized in [panels] stops covering
     * $t_{goal}$ ([scheduleGoalEndMillis], `now + 168 h`) by more than [HORIZON_REFILL_MARGIN_MILLIS] — the engine
     * extends it once `now` reaches this instant. A value at or before [nowMillis] means "due now". Coverage is
     * [firstFreeMoment], the end of the contiguous chain of panels covering `now`. [reachMillis] is how far a run goes
     * past the line (a test's engine bounds it). [displayedEndMillis] and [timeZone] are kept for the callers' shape.
     */
    @Suppress("UNUSED_PARAMETER")
    fun horizonRefillDueMillis(
        panels: List<TaskPanel>,
        nowMillis: Long,
        displayedEndMillis: Long?,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
        reachMillis: Long = SCHEDULE_HORIZON_MILLIS,
    ): Long = firstFreeMoment(panels, nowMillis) - (reachMillis - minOf(HORIZON_REFILL_MARGIN_MILLIS, reachMillis / 2))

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
     * PRD §15: the hardcoded set of screen breaks — periodic activities placed on the calendar with a real
     * spanning time. The §9 fill weaves them in without letting them reduce the surrounding task's minimum.
     */
    val DEFAULT_SCREEN_BREAKS: List<ScreenBreak> = listOf(
        // The 20-20-20 micro-break. Its interval IS the requirements' own bar: after the end of a 20 s break, no
        // 20 s break in the next 20 minutes — and only a 20 s break bars it (`docs/scheduler/scheduler_requirements.md`
        // § *screen breaks*). Nothing has to "serve" it — the break machine reads what the line has crossed.
        ScreenBreak(
            "look 20 feet away",
            intervalMillis = 20L * 60_000,
            durationMillis = 20L * 1_000,
            key = LOOK_AWAY_KEY,
            // `side-dev` test 11's sliding 20 s window: a period that accepts nothing.
        ),
        // The rest poses: after a pause of at least their length, the next one is due an interval later. The
        // 5-min pose merges up into the 15-min pose when their windows would overlap (PRD §15). Their [key]s are
        // the two break types the server configures (`break_config`) and the phone cue names.
        ScreenBreak(
            "take a 5min pose and blink hard",
            intervalMillis = 60L * 60_000,
            durationMillis = 5L * 60_000,
            restBreak = true,
            key = FIVE_MIN_BREAK_KEY,
            // `side-dev` test 11's five-minute stretch, verbatim: "1min: nothing" then "4min: only A".
        ),
        ScreenBreak(
            "take a 15min pose",
            // `docs/scheduler/default_scheduler_rules.md`: a 15min break at least 2 hours after 15 minutes of continuous
            // "no screen" — and a 15min break IS one (the three breaks induce "no screen").
            intervalMillis = 2L * 60L * 60_000,
            durationMillis = 15L * 60_000,
            restBreak = true,
            key = FIFTEEN_MIN_BREAK_KEY,
            // NOT a longer copy of the 5-minute pose: a plain fifteen-minute period accepting every task that
            // needs no screen. No closed head (a quarter of an hour is not a stretch one has to be eased into)
            // and no *doable during a break* gate (it is real off-screen working time, not a pose to fill).
        ),
    )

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
     * **This is the whole of the rule.** No task is scheduled here because every task's resilience to the
     * kind defaults to `0` ([PeriodKinds.defaultResilience]); a task the user hands a value above zero works
     * through the wind-down, and there is nothing else anywhere that says so. The panel carries the KIND and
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
     * each stretch of a night that resumes after a block the user placed in it** (`default_scheduler_rules.md`:
     * `"sleep" → "1h before bed" on [l − 1h, l) where possible`). The night gives way to the block
     * ([placedRefusing], R96: *"edits from the user win over what is on the line"*), so where it resumes is a left
     * edge `l` of "sleep" like its bedtime is. Where the block itself stands the hour cannot be chosen; the readers
     * cut it there as they cut the night ([projectedSleepPeriods], the calendar's [retractOverAtScreenPast]).
     */
    fun beforeBedPanels(state: SchedulerState, fromMillis: Long, toMillis: Long, timeZone: TimeZone): List<TaskPanel> {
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
     * ([retractOverAtScreenPast]).
     */
    fun placedRefusing(state: SchedulerState, kind: String, fromMillis: Long, toMillis: Long, timeZone: TimeZone): List<TaskTimeRange> =
        mergeOccupied(
            PanelRepeats.expand(state.panels, fromMillis, toMillis, timeZone).filter {
                it.endEpochMillis > it.startEpochMillis && it.endEpochMillis > fromMillis && it.startEpochMillis < toMillis &&
                    !it.chore && isUsersEdit(it) &&
                    if (it.isRestrictivePeriod) removalRefusesKind(it.restrictiveKind, kind, state.periodKindConfig)
                    else it.taskId != null && periodRefuses(state.tasks, it.taskId, kind)
            }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) },
        )

    /**
     * Whether a period of [removalKind] — the "x -> no B" of a period B removed ([PeriodKinds.noPeriodKind],
     * `docs/scheduler/calendar_requirements.md`) — refuses an element of [kind]: B's own kind, and, where B is "no
     * screen", every kind that is or carries it (*"sleep → no screen"*, *"1h before bed → no screen"*: a night there
     * would bring back the "no screen" the user removed).
     */
    fun removalRefusesKind(removalKind: String, kind: String, config: PeriodKindConfig): Boolean {
        val refused = PeriodKinds.refusedPeriodOf(removalKind) ?: return false
        return refused == kind || (refused == PeriodKinds.NO_SCREEN && config.isOrImpliesNoScreen(kind))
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
     * PRD §15: the LIVE rest evidence — the pause this device is observing right now (or the one it just
     * finished, until a derive covers it). [gap] starts at the last session finalize (the walk-away
     * instant) and, while the device stays inactive ([ongoing]), ends at the now-line, so it grows with
     * `now` exactly like the display Inactivity tail ([displayInactivityGaps] draws the same range). Once
     * the user is back the end freezes at the reopened session's start ([ongoing] = false) and the gap
     * holds until a derive retires the tail. [ongoing] says whether the gap is still growing, which is what
     * [liveRestPeriod] hands the bars: an ongoing pause reaches them as a period running to the now-line, a
     * held one only as what it actually contained.
     */
    data class LiveRest(val gap: TaskTimeRange, val ongoing: Boolean)

    /**
     * PRD §15: the device's pending local pause as [LiveRest] evidence — see [LiveRest]. Null when the
     * device has no pending local pause (no walk-away instant, or the range is empty/inverted).
     */
    fun liveRestGap(inactiveSinceMillis: Long?, activeSinceMillis: Long?, nowMillis: Long): LiveRest? {
        val start = inactiveSinceMillis ?: return null
        val end = activeSinceMillis ?: nowMillis
        return if (start < end) LiveRest(TaskTimeRange(start, end), ongoing = activeSinceMillis == null) else null
    }

    /**
     * `side-dev/README.md`: the live pause as a **restrictive period**, which is the only shape the
     * recurrence bars know how to read.
     *
     * A pause the user is in the middle of is a stretch of the timeline nobody is working in, so it is a
     * period of [PeriodKinds.INACTIVITY] behind (and up to) the now-line — and the bars then do the rest by
     * themselves: it is a *rest stretch*, so a pause of five minutes bars the 5-min period for an hour and
     * one of a quarter of an hour bars the 15-min period for two. That replaces the old placement overlay,
     * which folded the gap into every break's stored rest anchor and re-derived the grid from there.
     *
     * An **ongoing** pause is drawn to the now-line, which is what makes the grid move with the user as they
     * stay away rather than freezing at the instant they left.
     */
    fun liveRestPeriod(liveRest: LiveRest?): RestrictivePeriod? {
        val gap = liveRest?.gap ?: return null
        if (gap.endEpochMillis <= gap.startEpochMillis) return null
        return RestrictivePeriod(
            startMillis = gap.startEpochMillis,
            endMillis = gap.endEpochMillis,
            kind = PeriodKinds.INACTIVITY,
            label = "Inactivity",
            // An ONGOING pause is drawn to the now-line and the line is inside it — the user has not come
            // back yet. So it covers its end, which is what makes `t_p` genuinely covered while the device is
            // locked, and therefore what makes mode 2's own rule hold wherever the app has live evidence for
            // it (the fill's away cover then has nothing left to cover). A pause that has ENDED stops at
            // the instant the user returned, exclusive, like every other period.
            closedEnd = liveRest.ongoing,
        )
    }

    /**
     * `side-dev/README.md` § *3 Dynamic Restrictive Period*: **what the devices OBSERVED, as restrictive
     * periods** — the third of the three ways a pause reaches the recurrence bars, and the one that was
     * missing.
     *
     * A rest stretch is read out of the timeline itself (ADR 0003: there is no stored `lastRest` any more),
     * so a pause has to BE on the timeline for the bars to see it at all. Two routes put it there and both
     * are narrow: a period the user drew by hand, and the pause **this device is living through right now**
     * ([liveRestPeriod], off `inactiveSince`/`activeSince`). Neither covers a pause that has simply *ended* —
     * a derive retires the live tail, and a restart clears it outright — so a quarter of an hour away from
     * every device left no mark on the placement whatsoever. The bars went on counting from the last
     * *recorded* break, which is why a 5-minute pose fell due well inside the hour the README bars it in
     * (observed 2026-08-29: both layers locked 12:15–12:28, a 5-min pose owed at 12:40 instead of 13:28).
     *
     * [regions] is [observedNoScreenRegions] — both calendar layers' OS lock/standby evidence intersected —
     * so the placement, the §9 record bank and the calendar's panel clipping are all answering the same
     * reading of "nobody was at a screen here" and cannot drift apart.
     *
     * The kind is [PeriodKinds.NO_SCREEN] and not [PeriodKinds.INACTIVITY], because that is exactly what the
     * evidence says: nobody was at a SCREEN. An off-screen task may legitimately have run there (§9 exempts
     * one from the record ban for that very reason), and the README's clause is *"covered by the period 'no
     * on-screen task' **without any task**"* — so the stretch is a rest on an account whose tasks are all
     * on-screen, and correctly is not one where somebody could have been working through it.
     *
     * Nothing here is stored, drawn or synced: it is derived evidence handed to a placement, like the live
     * pause beside it.
     */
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

    /**
     * **mode 1**: *"$now line$ must not be covered by
     * the period 'no on-screen task'. This means that if it reaches one of those periods, the passing of the
     * $now line$ line creates task panels not covered by the period."* — **the spans those periods give up to a
     * line that stays at a screen**, and the ONE place the clause is read for the fill. Its consequence example:
     * *"a 'no screen' period that extends to [t1;t2] … become[s] ]$now line$;t2] when $now line$ is in [t1;t2[. When
     * $now line$ >= t2, then this 'no screen' period is removed."*
     *
     * - For a "no screen" period, the span of the one the line is IN runs from the line to its end, not one millisecond: the
     *   rules it returns are *"task A from 00:40 to $now line$, until 01:25"*, and naming 01:25 means searching past
     *   the line. Those runs are held AT THE LINE ([TaskPanel.lineBound], read by [atLine]): nothing is laid ahead
     *   of the line, so the band there reads ]$now line$;t2].
     * - **A period AHEAD gives up its whole span too.** These are the rules for the line going on at a screen, and
     *   a line that does reaches it in mode 1 — so what the rules say for that (x, mode 1) has to be the task
     *   panels its passing creates, found now. Planned around instead, it left the line nobody to run when it got
     *   there, and the check at the line re-planned, rewriting a schedule § *Progressive Calculation* had made
     *   definitive. A lock before it lays the rules' answer for the covered path (the instant policy, at the flip);
     *   the display hides what the line has not reached.
     * - It is empty in **modes 2 and 3**, whose clause is the opposite one — the line must BE covered — which is
     *   why the fill covers the continuation with "no screen" in them and why nothing here may fire in them.
     */
    fun retractedAtLineSpans(
        periods: List<RestrictivePeriod>,
        nowMillis: Long,
        tpMode: Int,
        config: PeriodKindConfig,
    ): List<TaskTimeRange> {
        if (tpMode != DynamicPeriods.MODE_AT_SCREEN) return emptyList()
        return mergeOccupied(
            periods.filter { retractsAtLine(it, nowMillis, config) && it.endMillis > nowMillis }
                .map {
                    // A CARRIER the line is in (a night, the hour before bed) gives way at the chip, not over the rest of it:
                    // *"A 'mode rule' … can add or remove elements only at the position of the chip"*, and the sleep formula
                    // still requires the rest (user 2026-10-01: *"the sleep period must retract to the now line"*; 2026-11-06:
                    // eaten by the line *as it moves*). What a line still at a screen is on there is the mode-1 branch's
                    // ([lineBranchPanels]), as for a night ahead. Until 2026-12-11 the whole rest gave way: the plan worked
                    // through the night the line was in (21:38 → 06:28 on account 3) while every later night stood.
                    if (it.kind == PeriodKinds.NO_SCREEN) TaskTimeRange(maxOf(it.startMillis, nowMillis), it.endMillis)
                    else TaskTimeRange(nowMillis, nowMillis + 1)
                },
        )
    }

    /**
     * Whether [period] **gives way to a mode-1 line at [nowMillis]** — the one predicate [retractedAtLineSpans] and
     * [retractAtLine] are both written against, so the span a period contributes and the span it loses can never
     * be two different sets.
     *
     * **Every period that IS or CARRIES a [PeriodKinds.NO_SCREEN] period** ([PeriodKindConfig.isOrImpliesNoScreen])
     * — the clause names the no-screen period (*"$now line$ must not be covered by the period 'no on-screen
     * task'"*), and a period whose kind brings one (`when sleep then no screen`) cannot stand at the line without
     * its no-screen period standing there too (user rule, 2026-10-01). So a user still at a screen when a §17
     * sleep window was scheduled retracts the WINDOW at the line, not only its companion; the same for `before
     * bed` and any kind the account's rules make carry `no screen`. A kind that carries none (`inactivity` by
     * default, an account's own kind) never gives way.
     *
     * **A carrier gives way only where the line is IN it, and there only AT the chip** (2026-12-11, [retractedAtLineSpans]:
     * a mode rule acts at the chip; the rest of the night the line is in stands as a night ahead does, its line
     * covered by the mode-1 branch). A night still ahead stays an obstacle in the plan (user
     * rule, 2026-10-01). Retracting it too would plan every future night and wind-down hour as working time — the
     * morning's plan, the shares and the repeating cycle all built as if nobody slept. What a line that reaches bedtime
     * still at a screen is on there is found beside the plan, ahead of time — the mode-1 branch ([isLineBranch], user rule
     * 2026-11-06) — so nothing re-plans when it gets there. The [PeriodKinds.NO_SCREEN]
     * periods themselves keep giving up their whole span ahead ([retractedAtLineSpans] says why) — a future night's
     * companion included, which is why [retractAtLine] must ask this with the same [nowMillis], or that companion's
     * span would carve the night it belongs to.
     *
     * Only the single-kind closure counts: a no-screen period a TWO-kind rule brings ([PeriodKindConfig.closeRegions])
     * is a companion that retracts itself, and which of its two causes should give way is not the clause's to say.
     *
     * History: until 2026-09-28 `sleep` retracted whole on PRD §17's *"carved by activity"*; 2026-09-28 to
     * 2026-10-01 only the companion lifted and the window stayed over the line.
     */
    private fun retractsAtLine(period: RestrictivePeriod, nowMillis: Long, config: PeriodKindConfig): Boolean =
        config.isOrImpliesNoScreen(period.kind) && (period.kind == PeriodKinds.NO_SCREEN || period.startMillis <= nowMillis)

    /**
     * Whether [panel] is a period the USER stated that **gives way to a mode-1 line**: placed by hand
     * ([isUserPlaced]) and is or carries "no screen" ([PeriodKindConfig.isOrImpliesNoScreen], the predicate
     * [retractedAtLineSpans] gives way by). The periods a rule lays (the sleep schedule's) are cut where they are
     * drawn, off the devices' own evidence ([retractOverAtScreenPast]).
     */
    fun retractsAtScreen(panel: TaskPanel, config: PeriodKindConfig): Boolean =
        panel.isRestrictivePeriod && isUserPlaced(panel) && config.isOrImpliesNoScreen(panel.restrictiveKind)

    /**
     * **the periods as they stand once a mode-1 line has
     * crossed them** — each period the user stated that is or carries "no screen" ([retractsAtScreen]) less what the
     * line crossed of it at a screen ([crossings], and [live]: the stretch it is walking now, not banked yet). So a
     * period the line is in reads ]$now line$;t2], and one it has left is gone. The ONE reading of it: the plan, the
     * break machine, the calendar and the Search window all take their periods through here.
     *
     * A piece under a minute is no period ([MIN_MANUAL_ENTRY_MILLIS]). Where the line crossed the middle of a period
     * (in mode 1 between two stretches away), it stands in two pieces; the first keeps the panel's id.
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
     * `docs/scheduler/scheduler_requirements.md`: *"one line per account"*. **What the line crossed at a screen of each
     * period that gives way ([retractsAtScreen]), over `[fromMillis, untilMillis)`, derived again from the account's
     * [pauses]**: the line was at a screen wherever no pause covers it, from when the user last stated the period
     * ([TaskPanel.statedAtMillis], synced) on — joined to what this device's own line crossed there (a stretch only it
     * saw at a screen is not in the pauses yet). Every device that holds the same pauses and panels holds at least the
     * same crossings, and the same once each device's sessions are in the pauses.
     */
    fun atScreenCrossingsOfAccount(state: SchedulerState, fromMillis: Long, untilMillis: Long, pauses: List<TaskTimeRange>): SchedulerState {
        if (untilMillis <= fromMillis) return state
        val config = state.periodKindConfig
        val atScreen = subtractRegions(listOf(TaskTimeRange(fromMillis, untilMillis)), mergeOccupied(pauses))
        var crossings = state.periodCrossings
        val held = HashSet<String>()
        for (panel in state.panels) {
            if (!retractsAtScreen(panel, config)) continue
            held += panel.id
            val entry = crossings[panel.id] ?: org.example.project.scheduler.state.PeriodCrossing()
            val since = maxOf(entry.sinceMillis, panel.statedAtMillis ?: Long.MIN_VALUE)
            val crossed = intersectRegions(atScreen, listOf(TaskTimeRange(maxOf(since, panel.startEpochMillis), panel.endEpochMillis)))
            // (joined to what this device's line crossed: a stretch at a screen only it saw is not in the pauses yet)
            val ranges = mergeOccupied(entry.ranges + crossed)
            if (ranges != entry.ranges || since != entry.sinceMillis) crossings = crossings + (panel.id to entry.copy(sinceMillis = since, ranges = ranges))
        }
        val kept = if (crossings.keys.all { it in held }) crossings else crossings.filterKeys { it in held }
        return if (kept == state.periodCrossings) state else state.copy(periodCrossings = kept)
    }


    /**
     * [state] once a mode-1 line has walked `[fromMillis, untilMillis)` ([SchedulerIntent.RecordAtScreenCrossing]):
     * the part of it inside each period that gives way ([retractsAtScreen]), from the instant the user last stated
     * that period on, joins what the line crossed of it. The crossings of panels the state no longer holds are
     * dropped here, so the map is bounded by the periods. The same instance when nothing was crossed.
     */
    fun withAtScreenCrossing(state: SchedulerState, fromMillis: Long, untilMillis: Long): SchedulerState {
        if (untilMillis <= fromMillis) return state
        val config = state.periodKindConfig
        var crossings = state.periodCrossings
        val held = HashSet<String>()
        for (panel in state.panels) {
            if (!retractsAtScreen(panel, config)) continue
            held += panel.id
            val entry = crossings[panel.id] ?: org.example.project.scheduler.state.PeriodCrossing()
            val from = maxOf(fromMillis, entry.sinceMillis, panel.statedAtMillis ?: Long.MIN_VALUE, panel.startEpochMillis)
            val until = minOf(untilMillis, panel.endEpochMillis)
            if (until <= from) continue
            val merged = mergeOccupied(entry.ranges + TaskTimeRange(from, until))
            if (merged != entry.ranges) crossings = crossings + (panel.id to entry.copy(ranges = merged))
        }
        val kept = if (crossings.keys.all { it in held }) crossings else crossings.filterKeys { it in held }
        return if (kept == state.periodCrossings) state else state.copy(periodCrossings = kept)
    }

    /**
     * The next instant after [atMillis] a period that gives way to a mode-1 line ends ([retractsAtScreen]) — the
     * interpreter's armed trigger for banking what the line crossed; `Long.MAX_VALUE` when there is none. Asked when
     * the trigger is armed (the rules or the panels changed, a trigger fired), never as the line moves.
     */
    fun nextStatedNoScreenEndAfter(state: SchedulerState, atMillis: Long): Long =
        state.panels.filter { it.endEpochMillis > atMillis && retractsAtScreen(it, state.periodKindConfig) }
            .minOfOrNull { it.endEpochMillis } ?: Long.MAX_VALUE

    /**
     * [retractedAtLineSpans] applied: the periods that **give their remainder up** ([retractsAtLine], where
     * the whole rule and its reasons live) with those spans taken out of them — a `sleep` window or a `before bed`
     * hour the line is in as well as its companion. Every other period is returned untouched.
     */
    fun retractAtLine(
        periods: List<RestrictivePeriod>,
        retracted: List<TaskTimeRange>,
        nowMillis: Long,
        config: PeriodKindConfig,
        /**
         * The mode-1 branch's reading ([lineBranchPanels]): a carrier gives up all of [retracted], the span it searches
         * as a line at a screen inside it. Otherwise a carrier gives way at the chip only ([retractedAtLineSpans]), so a
         * span its own no-screen companion gives up ahead does not carve it.
         */
        carriersGiveUpAll: Boolean = false,
    ): List<RestrictivePeriod> {
        if (retracted.isEmpty()) return periods
        val atChip = listOf(TaskTimeRange(nowMillis, nowMillis + 1)).takeIf { retracted.any { it.startEpochMillis <= nowMillis && nowMillis < it.endEpochMillis } }.orEmpty()
        return periods.flatMap { period ->
            if (!retractsAtLine(period, nowMillis, config)) {
                listOf(period)
            } else {
                val cut = if (carriersGiveUpAll || period.kind == PeriodKinds.NO_SCREEN) retracted else atChip
                subtractRegions(listOf(TaskTimeRange(period.startMillis, period.endMillis)), cut)
                    .map { period.copy(startMillis = it.startEpochMillis, endMillis = it.endEpochMillis) }
            }
        }
    }

    fun observedNoScreenPeriods(regions: List<TaskTimeRange>): List<RestrictivePeriod> =
        regions.mapNotNull { region ->
            if (region.endEpochMillis <= region.startEpochMillis) {
                null
            } else {
                RestrictivePeriod(
                    startMillis = region.startEpochMillis,
                    endMillis = region.endEpochMillis,
                    kind = PeriodKinds.NO_SCREEN,
                    label = "Inactivity",
                )
            }
        }

    /**
     * `side-dev/README.md` § *3 Dynamic Restrictive Period*: **the environment the three are placed over**,
     * assembled once.
     *
     * The break machine reads the no-screen stretches of the timeline, so two callers handed two different timelines
     * get two different placements — and the app would then announce a break at an instant the calendar does not draw
     * one at. So there is one funnel: the standing periods a
     * set of panels holds ([restrictivePeriodsOf]), the live pause ([liveRestPeriod]) and what the devices
     * observed ([observedNoScreenPeriods]). The cue sweep, the pause cue's published due and the calendar's
     * display all ask through here; [fillSchedule] builds the same three parts out of the panels it is
     * keeping, plus the §17 sleep windows it is about to place.
     */
    fun dynamicPeriodBase(
        panels: List<TaskPanel>,
        config: PeriodKindConfig,
        liveRest: LiveRest? = null,
        noScreenEvidence: List<TaskTimeRange> = emptyList(),
    ): List<RestrictivePeriod> =
        restrictivePeriodsOf(panels, config) +
            listOfNotNull(liveRestPeriod(liveRest)) +
            observedNoScreenPeriods(noScreenEvidence)

    /**
     * Everything a placement reads, as one value: the periods, the pre-placed blocks, the tasks (who may run where,
     * for the check at the line), and the banked record with the break machine the line carries.
     */
    data class BreakEnvironment(
        val periods: List<RestrictivePeriod>,
        val blocks: List<PlanBlock>,
        val tasks: List<PlanTask>,
        val frozen: FrozenScreenBreaks?,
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
     *   its horizon), the live pause ([liveRestPeriod]) and what the devices observed ([observedNoScreenPeriods]).
     *   An ONGOING pause is left out while the account is in mode 1: some device of the account is unlocked, so the
     *   line is not covered by "no on-screen task", and this device's own pause is no rest of the account's.
     * - **blocks**: the pre-placed tasks ([isSchedulerFixed]) — a pre-placed task is a task, so a stretch it fills is
     *   not a rest.
     * - **tasks**: the rule state at the line ([planTasksOf]).
     */
    fun breakEnvironment(
        state: SchedulerState,
        nowMillis: Long,
        untilMillis: Long,
        timeZone: TimeZone,
        liveRest: LiveRest? = null,
        noScreenEvidence: List<TaskTimeRange> = emptyList(),
        mode: Int = DynamicPeriods.MODE_AT_SCREEN,
        frozen: FrozenScreenBreaks? = null,
        tasks: List<PlanTask> = planTasksOf(state, nowMillis),
    ): BreakEnvironment {
        // Every occurrence of a repeating period or block over what the machine reads, from the lookback to [untilMillis].
        val panels =
            PanelRepeats.expand(statedPanels(state), nowMillis - DYNAMIC_PLACEMENT_LOOKBACK_MILLIS, maxOf(nowMillis, untilMillis), timeZone)
        val standing =
            panels.filterNot { (it.sleep && it.id.startsWith("sleep/")) || it.id.startsWith(BEFORE_BED_PANEL_ID_PREFIX) }
        val live = liveRest?.takeUnless { it.ongoing && mode == DynamicPeriods.MODE_AT_SCREEN }
        val base =
            restrictivePeriodsOf(standing, state.periodKindConfig) +
                projectedSleepPeriods(state, nowMillis, maxOf(nowMillis, untilMillis), timeZone) +
                listOfNotNull(liveRestPeriod(live)) +
                observedNoScreenPeriods(noScreenEvidence) +
                breakRefusals(panels, state.tasks)
        // The user's rules hold with the default ones (R43): what they place is on the line the machine reads, with the
        // companions its kind carries, as a period drawn there would be.
        val ruled =
            if (state.userRules.isBlank()) emptyList()
            else UserRules.outputs(state, userRulesItems(state, panels, base, nowMillis, untilMillis), nowMillis, untilMillis, mode).periods
        val periods = if (ruled.isEmpty()) base else base + ruled + companionPeriods(ruled, state.periodKindConfig)
        return BreakEnvironment(periods, preplacedBlocks(panels), tasks, frozen)
    }

    /**
     * **The plan at the line, checked against the rules there**: what the plan holds at [nowMillis] no longer
     * matches what the rules say is there — or null when it does. Two ways, and only these:
     *  - **idle**: no task at the line, no break the line is in, somebody may run here, and the plan did not DECIDE
     *    to leave this instant to nobody ([SchedulerState.plannedIdle] — `docs/scheduler/scheduler_requirements.md` requires no
     *    task anywhere, so an empty stretch the score chose is the plan, not a mismatch) — so a break the plan was
     *    built around has moved on (the requirements' chain rule pulls a pose back onto the start of the stretch
     *    the line is in, in an away mode), or a period it planned around is gone;
     *  - **a task inside a break**: a break the line is in refuses the auto task the plan put here.
     *
     * The answer is a KEY describing the mismatch, so a caller re-planning on it can tell the same mismatch from a
     * new one and never re-plan twice for one (the fill is the authority; this only asks it again).
     *
     * The periods are the fill's own ([restrictivePeriodsOf], the §17 windows projected at the line, mode 1's
     * retraction, the away modes' cover); a stretch the plan does not reach yet is the extension's, not this.
     */
    fun planMismatchAtLine(state: SchedulerState, nowMillis: Long, mode: Int, env: BreakEnvironment, timeZone: TimeZone): List<Any?>? {
        if (!state.automaticSchedule) return null
        val work = state.panels.filter { it.taskId != null && !it.chore && !it.isRestrictivePeriod }
        val nextAuto = work.filter { it.auto && it.endEpochMillis > nowMillis }.minOfOrNull { it.startEpochMillis } ?: return null
        val atLine = work.firstOrNull { it.startEpochMillis <= nowMillis && nowMillis < it.endEpochMillis }
        val breaksHere =
            breaksTheLineWillMeet(state.screenBreaks, nowMillis, nowMillis + 1, env.periods, mode, env.frozen)
                .filter { it.startEpochMillis <= nowMillis && nowMillis < it.endEpochMillis }
        val breakKey = breaksHere.map { it.title to it.startEpochMillis }
        if (atLine != null) {
            val task = atLine.taskId?.let { state.tasks[it] }
            val refused = atLine.auto && !atLine.pinned &&
                breaksHere.any { band -> breakRefusedRanges(band, task).any { it.startEpochMillis <= nowMillis && nowMillis < it.endEpochMillis } }
            return if (refused) listOf("task inside a break", atLine.id, breakKey) else null
        }
        if (breaksHere.isNotEmpty()) return null
        if (state.plannedIdle.any { it.startEpochMillis <= nowMillis && nowMillis < it.endEpochMillis }) return null
        val standingPanels =
            statedPanels(state).filterNot { it.screenBreak || (it.sleep && it.id.startsWith("sleep/")) || it.id.startsWith(BEFORE_BED_PANEL_ID_PREFIX) }
        val standing =
            restrictivePeriodsOf(standingPanels, state.periodKindConfig) +
                projectedSleepPeriods(state, nowMillis, nowMillis + 1, timeZone)
        val periods =
            retractAtLine(standing, retractedAtLineSpans(standing, nowMillis, mode, state.periodKindConfig), nowMillis, state.periodKindConfig) +
                listOfNotNull(
                    RestrictivePeriod(nowMillis, nowMillis, PeriodKinds.NO_SCREEN, "no screen", closedEnd = true)
                        .takeIf { DynamicPeriods.lineIsCoveredAt(mode) },
                )
        if (env.tasks.isEmpty() || !DynamicPeriods.Base(periods, env.blocks, env.tasks).anybodyAt(nowMillis)) return null
        return listOf("idle", nextAuto)
    }

    /**
     * **Where a screen break cannot be chosen** (`docs/scheduler/scheduler_requirements.md` R42: *"first x … for R"* takes
     * only an R that *"can be chosen"*, *"without removing what a generated script must not remove"*; R78: what the user
     * added): over each block the user placed ([isUserPlaced]) of a task whose tree rules refuse a break — its resilience
     * to the break's own kind, or to the "no screen" every break implies, is `0` (`task >0% → no …`) — a marker period of
     * [PeriodKinds.breakRefusedKind] for that break's label. The break machine reads them as [DynamicPeriods.Spec.refused]
     * ([dynamicPeriodSpecs]): a break due inside such a block starts at its end. A 20s break's kind is not editable, so
     * every task refuses it; a 5min or 15min break is refused unless the task was given a resilience to it.
     */
    fun breakRefusals(panels: List<TaskPanel>, tasks: Map<TaskId, Task>): List<RestrictivePeriod> =
        panels.flatMap { p ->
            // `docs/scheduler/calendar_requirements.md`: a period B removed leaves "x -> no B". Where B is a break's own
            // kind, that break is not chosen in x; where B is "no screen", neither break that implies it (the 5min and
            // 15min: "5min break → no screen"). The 20s break implies "not on computer" and "not on phone", not "no screen".
            // `calendar_requirements.md`: a period of a break's kind the user placed (added, or a break dragged) is that
            // break on the line — the machine enters it there ([DynamicPeriods.Spec.placed]).
            if (p.isRestrictivePeriod && p.restrictiveKind in PeriodKinds.BREAK_KINDS && !p.screenBreak && p.endEpochMillis > p.startEpochMillis && isUsersEdit(p)) {
                return@flatMap listOfNotNull(
                    breakLabelOfKind(p.restrictiveKind)?.let { RestrictivePeriod(p.startEpochMillis, p.endEpochMillis, PeriodKinds.breakPlacedKind(it), p.title) },
                )
            }
            PeriodKinds.refusedPeriodOf(p.restrictiveKind)?.let { refused ->
                if (!p.isRestrictivePeriod || p.endEpochMillis <= p.startEpochMillis || !isUsersEdit(p)) return@flatMap emptyList()
                val labels = listOf(DynamicPeriods.LABEL_20S, DynamicPeriods.LABEL_5MIN, DynamicPeriods.LABEL_15MIN)
                return@flatMap labels
                    .filter { label ->
                        refused == DynamicPeriods.breakKind(label) ||
                            (refused == PeriodKinds.NO_SCREEN && label != DynamicPeriods.LABEL_20S)
                    }
                    .map { RestrictivePeriod(p.startEpochMillis, p.endEpochMillis, PeriodKinds.breakRefusedKind(it), p.title) } +
                    // ("no B" of the break's own kind: a break banked there is no more — [DynamicPeriods.Spec.removed])
                    labels.filter { refused == DynamicPeriods.breakKind(it) }
                        .map { RestrictivePeriod(p.startEpochMillis, p.endEpochMillis, PeriodKinds.breakRemovedKind(it), p.title) }
            }
            val task = p.taskId?.let { tasks[it] }
            if (task == null || p.chore || p.isRestrictivePeriod || p.endEpochMillis <= p.startEpochMillis || !isUsersEdit(p)) return@flatMap emptyList()
            val withoutScreen = task.resilienceFor(PeriodKinds.NO_SCREEN) > 0.0
            listOf(DynamicPeriods.LABEL_20S, DynamicPeriods.LABEL_5MIN, DynamicPeriods.LABEL_15MIN)
                .filter { !withoutScreen || task.resilienceFor(DynamicPeriods.breakKind(it)) <= 0.0 }
                .map { RestrictivePeriod(p.startEpochMillis, p.endEpochMillis, PeriodKinds.breakRefusedKind(it), p.title) }
        }

    /** The pre-placed tasks as the recurrence bars read them: every fixed task block ([isSchedulerFixed]). */
    fun preplacedBlocks(panels: List<TaskPanel>): List<PlanBlock> =
        panels.asSequence()
            .filter { it.taskId != null && !it.chore && !it.isRestrictivePeriod && isSchedulerFixed(it) }
            .map { PlanBlock(it.taskId, it.startEpochMillis, it.endEpochMillis) }
            .filter { it.endMillis > it.startMillis }
            .sortedBy { it.startMillis }
            .toList()

    /**
     * `side-dev/README.md` § *$t_p$ 3 modes* — **which mode the line is in**, and the one place it is decided.
     *
     * The rule is the user's, and it is two questions asked in order:
     *  * **mode 1** while ANY device of the account is unlocked — somebody is at a screen;
     *  * otherwise **mode 3** if the user has pressed **"I'm away"**, and **mode 2** if they have not.
     *
     * The second question is what mode 3 adds, and it is the difference between *no screen is in use* and *a
     * break is being taken*. It no longer changes where the three dynamic periods GO — the requirements state
     * modes 2 and 3 in one clause, so both cover the line and neither drags
     * ([DynamicPeriods.lineIsCoveredAt]). What it decides is whether a break is ANNOUNCED
     * ([DynamicPeriods.breaksAreNotifiedAt]): a locked machine with no declaration behind it has nobody to
     * tell, while mode 3 is the account saying a break is being taken and is the mode the server cues the end
     * of one from.
     *
     * It is not the Sleep/Work toggle (which is a statement about the night, not about a screen). The "I'm
     * away" button reaches BOTH halves: it declares its own device idle, which is how it reaches
     * [anyDeviceUnlockedAt] like a lock does, and it is [awayDeclared] here — which is why pressing it on the
     * one device of a single-device account lands in mode 3 rather than mode 2, and why pressing it while a
     * phone is still unlocked leaves the account in mode 1. An unlock clears it
     * (`SchedulerEngine.noteScreenSignal`), so the mode comes back on its own.
     *
     * **[awayDeclared] is the ACCOUNT's answer, not this device's flag**: *at least one device with the button
     * on*. That is the spec's own wording, and it is why the flag is published and read back
     * (`PauseCueGateway.syncDeviceAway`) instead of staying local — a peer that is merely locked has to reach
     * the same mode as the device the button was pressed on, or the two place the dynamic periods differently.
     * It arrives with the same reconcile-bounded staleness as that peer's activity does for the other half.
     */
    fun tpMode(anyDeviceUnlocked: Boolean, awayDeclared: Boolean = false, lookAwayHold: Boolean = false): Int =
        when {
            // *"When $now line$ enters a '20s screen break'
            // restrictive period in mode 1, it gets in mode 3, and when it leaves it, it gets in mode 1"* — and it
            // *"can't go in mode 1 during a '20s screen break'"* ([lookAwayHold]).
            anyDeviceUnlocked -> if (lookAwayHold) DynamicPeriods.MODE_ON_BREAK else DynamicPeriods.MODE_AT_SCREEN
            awayDeclared -> DynamicPeriods.MODE_ON_BREAK
            else -> DynamicPeriods.MODE_AWAY
        }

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
     * `docs/scheduler/scheduler_requirements.md` says the scheduler returns *a set of rules*, and everything the
     * calendar draws is read out of that set. So the display is a **piecewise affine** function of the
     * now-line, and nothing about it is a reason to recompute on a timer:
     *
     *  • **Nothing in the past is a function of the line.** The past is frozen; a break the app conducted,
     *    a period the user drew and a banked record are facts, and only an EVENT (a "look away now", an edit)
     *    changes one.
     *  • **Nothing in the future is either, between two boundaries.** A panel says what happens from t1 to
     *    t2; the line crossing t1 is what changes the picture, and t1 is a number the rules already gave us.
     *  • **What does follow the line follows it AFFINELY** — a pose the line drags in mode 1 sits at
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
     * The right edge is inclusive here, unlike everywhere else. An ongoing pause's tail ends AT the now-line
     * ([displayInactivityGaps] grows it with `now`), so a half-open test would report the device unlocked at
     * the one instant the question is being asked about.
     *
     * The peers reach this with reconcile-bounded staleness, and the live tail is a local presumption that a
     * derive later shrinks over any peer activity — the same bound [displayInactivityGaps] documents for the
     * band itself. A host that cannot report a lock at all (a non-Windows JVM, iOS) simply never opens a tail,
     * so it stays in mode 1 unless the user says otherwise with the "I'm away" button.
     */
    fun anyDeviceUnlockedAt(
        inactivityGaps: List<TaskTimeRange>,
        inactiveSinceMillis: Long?,
        activeSinceMillis: Long?,
        nowMillis: Long,
    ): Boolean =
        displayInactivityGaps(inactivityGaps, inactiveSinceMillis, activeSinceMillis, nowMillis)
            .none { it.startEpochMillis <= nowMillis && nowMillis <= it.endEpochMillis }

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
     *
     * [atScreenPast] is the past the line crossed in **mode 1** (a device unlocked, "I'm away" off). A period a RULE
     * laid ([PanelOutline.Pattern]: a §17 sleep window, a wind-down hour, a repeating period's occurrence) that is or
     * carries "no screen" retracted to the line there ([retractedAtLineSpans]), so it states nothing over it — else a
     * sleep window the user worked through laid "not on a computer" behind the line with the button never pressed
     * (user report, 2026-10-01). A period the user DREW keeps its whole span: drawn over hours already elapsed, it is
     * their word about that past ([declaredLayerRegions]).
     */
    fun statedKindRegions(
        panels: List<TaskPanel>,
        config: PeriodKindConfig,
        away: Map<String, List<TaskTimeRange>> = emptyMap(),
        knownAbsent: Map<String, List<TaskTimeRange>> = emptyMap(),
        atScreenPast: List<TaskTimeRange> = emptyList(),
        /**
         * The screen breaks drawn on the calendar (user rule 2026-10-02): each is *"always accompanied by the 'no
         * screen' period"*, and that period counts as STATED — so the account's "when no screen then …" rule lays the
         * layers over it like over a period the user drew, "not on a …" where the OS saw the device unlocked (a
         * 20 s break crossed in mode 3). Display only: the scheduler never reads a materialized break.
         */
        breaks: List<TaskTimeRange> = emptyList(),
        /**
         * The task panels the user placed WHERE THEY STAND ([placedTasksOutsideBreaks]) — what a rule-laid period gives
         * way to ([retractOverAtScreenPast]). Null: the placed panels among [panels], less the [breaks] (every one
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
            placedTasks ?: panels.filter { it.taskId != null && !it.isRestrictivePeriod && isUserPlaced(it) }.flatMap { panel ->
                if (breaks.isEmpty()) listOf(panel)
                else subtractRegions(listOf(TaskTimeRange(panel.startEpochMillis, panel.endEpochMillis)), mergeOccupied(breaks))
                    .map { panel.copy(startEpochMillis = it.startEpochMillis, endEpochMillis = it.endEpochMillis) }
            }
        for (panel in retractOverAtScreenPast(panels, atScreenPast, config, placedTasks = standing)) {
            val kind = panel.restrictiveKind
            if (kind.isEmpty() || panel.endEpochMillis <= panel.startEpochMillis) continue
            val span = TaskTimeRange(panel.startEpochMillis, panel.endEpochMillis)
            own.getOrPut(kind) { ArrayList() } += span
            if (isUserStated(panel)) manual.getOrPut(kind) { ArrayList() } += span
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
     * **What the mode-1 retraction left BEHIND the line**: every period a rule laid ([PanelOutline.Pattern]) that is
     * or carries "no screen" ([PeriodKindConfig.isOrImpliesNoScreen], the predicate [retractedAtLineSpans] gives way
     * by) with [atScreenPast] — the past the line crossed at a screen — cut out of it, in as many pieces as are left.
     * Every other panel is returned untouched. The one reading the Sleep band, the wind-down hour and the layers
     * they lay ([statedKindRegions]) share, so the band and its hatch cannot disagree.
     */
    /**
     * **The task panels the user placed, where they actually STAND** — each less the screen breaks that refuse its
     * task ([periodRefuses] of the break's own kind): `docs/scheduler/scheduler_requirements.md` gives a break no task, so a
     * panel put across one is retracted there (the calendar draws the hole, `layoutWithBreakHoles`). What a
     * rule-laid period gives way to ([retractOverAtScreenPast]) is this, not the panel's stored span — or the Sleep
     * band drew back from a stretch where the panel is not (user, 2026-10-08: *"strangely the sleep block retracts
     * even though it is not replaced by the task panel"*).
     */
    fun placedTasksOutsideBreaks(panels: List<TaskPanel>, breaks: List<TaskPanel>, tasks: Map<TaskId, Task>): List<TaskPanel> {
        val placed = panels.filter { it.taskId != null && !it.isRestrictivePeriod && isUserPlaced(it) }
        if (placed.isEmpty() || breaks.isEmpty()) return placed
        return placed.flatMap { panel ->
            val refusing =
                breaks.filter {
                    it.endEpochMillis > panel.startEpochMillis && it.startEpochMillis < panel.endEpochMillis &&
                        periodRefuses(tasks, panel.taskId, it.restrictiveKind.ifEmpty { PeriodKinds.INACTIVITY })
                }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
            if (refusing.isEmpty()) listOf(panel)
            else subtractRegions(listOf(TaskTimeRange(panel.startEpochMillis, panel.endEpochMillis)), refusing)
                .map { panel.copy(startEpochMillis = it.startEpochMillis, endEpochMillis = it.endEpochMillis) }
        }
    }

    fun retractOverAtScreenPast(
        panels: List<TaskPanel>,
        atScreenPast: List<TaskTimeRange>,
        config: PeriodKindConfig,
        /**
         * Anomaly 2026-10-08 (*"the sleep block right after the $now line$ must retract to the task panel"*): **the
         * task panels the USER placed** ([isUserPlaced]) — a period a rule laid gives way to one it refuses, as it
         * does to the past the line crossed at a screen: the panel is the user's word, the window is a rule's. So the
         * Sleep band starts where a task panel dragged onto the line ends. By default the ones among [panels];
         * a caller that hands in the rule's periods alone names them.
         */
        placedTasks: List<TaskPanel> = panels,
        /** The tasks, for what a period refuses ([periodRefuses]); with none, every task is refused — the default. */
        tasks: Map<TaskId, Task> = emptyMap(),
    ): List<TaskPanel> {
        val placed = placedTasks.filter { it.taskId != null && !it.isRestrictivePeriod && isUserPlaced(it) }
        if (atScreenPast.isEmpty() && placed.isEmpty()) return panels
        return panels.flatMap { panel ->
            if (panelOutline(panel) != PanelOutline.Pattern || !config.isOrImpliesNoScreen(panel.restrictiveKind)) {
                listOf(panel)
            } else {
                val given =
                    atScreenPast + placed.filter { periodRefuses(tasks, it.taskId, panel.restrictiveKind) }
                        .map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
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
    ): List<RestrictivePeriod> {
        // Each cut where a block the user placed refuses it ([placedRefusing], R96): the night is a rule's, the block
        // the user's edit. With its companions taken from what is left, the "no screen" goes with it.
        fun givenWay(spans: List<TaskTimeRange>, kind: String): List<TaskTimeRange> {
            val placed = placedRefusing(state, kind, fromMillis - MILLIS_PER_DAY, toMillis + MILLIS_PER_DAY, timeZone)
            return if (placed.isEmpty()) spans else subtractRegions(spans, placed)
        }
        val own =
            givenWay(sleepRegions(state.sleep, fromMillis, toMillis, timeZone), PeriodKinds.SLEEP).map {
                // The user's Sleep schedule, so `manual` ([isUserStated]: orange).
                RestrictivePeriod(it.startEpochMillis, it.endEpochMillis, PeriodKinds.SLEEP, SLEEP_PANEL_TITLE, manual = true)
            } +
                beforeBedPanels(state, fromMillis, toMillis, timeZone).flatMap { hour ->
                    givenWay(listOf(TaskTimeRange(hour.startEpochMillis, hour.endEpochMillis)), hour.restrictiveKind).map {
                        RestrictivePeriod(it.startEpochMillis, it.endEpochMillis, hour.restrictiveKind, hour.title, manual = true)
                    }
                }
        return own + companionPeriods(own, state.periodKindConfig)
    }

    /**
     * The schedulable leaves of [state] as the plan layer sees them at [nowMillis] — priority, minimum time
     * and, above all, the **resilience map** that says where each of them may run and at what share.
     *
     * The same list [fillSchedule] builds, exposed because the recurrence bars need it too: whether a stretch
     * is a REST (the README's "without any task") is a question about the tasks, not about the period.
     */
    fun planTasksOf(state: SchedulerState, nowMillis: Long): List<PlanTask> {
        val leaves = schedulableLeaves(state)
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
     * **The break machine at the line [nowMillis]**, in [mode] ([BreakMachine]) — the state every question about the
     * three breaks is asked of. Continued from the banked record's machine where it can be
     * ([FrozenScreenBreaks.continuesAt]); otherwise started rested at the line, its bars raised by what the record
     * holds and by the stretches of "no screen" behind the line ([BreakMachine.absorbHistory]).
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
    ): BreakMachine.State {
        val specs = dynamicPeriodSpecs(screenBreaks, basePeriods)
        val chains = BreakMachine.chainsOf(basePeriods)
        // The machine the line carries, read at an instant a hair behind it (the engine moved it on a clock read a few
        // milliseconds later than the caller's) is still the line's: predicting from a fresh one there would place every
        // break a few milliseconds off the ones drawn and banked.
        // A machine an older build wrote (no `dues`) carries the old rules' bars — rested starts, dragged poses: it is not
        // continued from, the dues are rebuilt from history instead (default_scheduler_rules.md, 2026-11-29).
        val carried =
            frozen?.machine?.takeIf {
                it.dues != null &&
                frozen.untilMillis >= nowMillis - FrozenScreenBreaks.STALE_AFTER_MILLIS &&
                    it.atMillis <= nowMillis + CARRIED_MACHINE_LEAD_MILLIS
            }
        val state =
            if (carried != null) {
                BreakMachine.advance(BreakMachine.withSpecs(carried, specs), nowMillis, chains, specs)
            } else {
                startedMachine(specs, frozen, nowMillis, basePeriods, chains, mode, runtime = false)
            }
        // What is due at the line is met as the LINE meets it (a pose at a screen is held there, [BreakMachine.Event.Owed]),
        // never as the probable path ahead would take it: a machine rebuilt from history has not been moved yet.
        return BreakMachine.advance(BreakMachine.switchMode(state, mode, chains, specs), nowMillis, chains, specs)
    }

    /** How far ahead of the caller's instant the machine the line carries may be and still be the line's. */
    private const val CARRIED_MACHINE_LEAD_MILLIS: Long = 60_000L

    /**
     * A machine with nothing to continue from. Each break's dues are what the anchors in the past it can see make — the
     * banked record, the breaks the app conducted, the stretches of "no screen" behind the line
     * ([BreakMachine.absorbHistory]). A break that past says nothing about has no due: the rules place none from nothing
     * (`docs/scheduler/default_scheduler_rules.md`; until 2026-11-29 it started rested, one cadence on).
     */
    private fun startedMachine(
        specs: List<DynamicPeriods.Spec>,
        frozen: FrozenScreenBreaks?,
        nowMillis: Long,
        basePeriods: List<RestrictivePeriod>,
        chains: List<DynamicPeriods.Span>,
        mode: Int,
        /**
         * The runtime's step ([stepScreenBreaks], the record's one writer): only there is "no record" the program's
         * absolute start. A reader with no record ([breakMachineAt] before the first step, a test) seeds nothing.
         */
        runtime: Boolean,
    ): BreakMachine.State {
        // `default_scheduler_rules.md` *"start: not user edit: 'no computer unlocked', 'no phone unlocked' … on (−∞, +∞)"*:
        // with no record at all, the line before this first moment is one stretch of "no screen" from −∞, every device
        // locked — the machine starts there, away, and the step switches it to [mode] at this first moment as at any return
        // to a screen: the 20s break of i = −∞ due there starts at it, so the stretch runs on through it and ends where
        // it ends (the `i` of a 5min break an hour on, of a 15min two hours on).
        val fresh = runtime && frozen == null
        val blank =
            if (fresh) {
                BreakMachine.initial(nowMillis, specs, DynamicPeriods.MODE_AWAY).copy(stretchStart = BreakMachine.START_OF_LINE)
            } else {
                BreakMachine.initial(nowMillis, specs, mode)
            }
        val history =
            BreakMachine.absorbHistory(
                blank,
                chains,
                specs,
                banked = frozen?.breaks.orEmpty(),
                dynamic = basePeriods.filter { it.dynamic }.map { DynamicPeriods.Span(it.startMillis, it.endMillis) },
                stretches = chains.filter { it.endMillis <= nowMillis },
                minusInfinity = runtime,
            )
        // The breaks the record says the line is inside are the ones it is in (two labels may overlap).
        val inside =
            frozen?.breaks.orEmpty()
                .filter { b -> b.startMillis <= nowMillis && nowMillis < b.endMillis && specs.any { it.label == b.label } }
                .sortedWith(compareBy({ it.startMillis }, { it.label }))
                .map { BreakMachine.Active(it.label, it.startMillis, it.endMillis, listOf(it.label)) }
        if (inside.isEmpty()) return history
        return history.copy(
            active = inside.first(),
            others = inside.drop(1),
            stretchStart = history.stretchStart ?: inside.first().startMillis,
        )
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
        /** The mode the line moved in before the switch; [events] before [switchIndex] happened in it. */
        val advancedMode: Int = DynamicPeriods.MODE_AT_SCREEN,
        /** The mode the line switched to at the end of the step; [events] from [switchIndex] on happened in it. */
        val switchedMode: Int = advancedMode,
        val switchIndex: Int = events.size,
    )

    /**
     * **the line moves to [nowMillis]** — the
     * runtime's one step of the break machine, and the one writer of what is banked.
     *
     * The machine is advanced in the mode it was in, applying each transition at the instant it was armed for, and the
     * mode is switched at [nowMillis] (the engine steps at every mode edge, so the switch lands on the edge). Every
     * break the line enters is banked whole, from its start; the chain rule re-banks the break the line is in as the
     * longest of its chain; the one removal the requirements allow (a pose a line at a screen is inside) un-banks it.
     * Nothing behind the line is ever placed or moved otherwise: the record IS the past.
     */
    fun stepScreenBreaks(
        screenBreaks: List<ScreenBreak>,
        frozen: FrozenScreenBreaks?,
        nowMillis: Long,
        basePeriods: List<RestrictivePeriod>,
        mode: Int,
        /** [basePeriods]' no-screen stretches, when the caller holds them compiled ([BreakMachine.chainsOf]). */
        chains: List<DynamicPeriods.Span> = BreakMachine.chainsOf(basePeriods),
    ): BreakStep {
        val floor = nowMillis - SCREEN_BREAK_HISTORY_RETENTION_MILLIS
        val specs = dynamicPeriodSpecs(screenBreaks, basePeriods)
        if (frozen != null && frozen.untilMillis > nowMillis) {
            return BreakStep(frozen, emptyList(), emptyList(), emptyList(), mode)
        }
        val events = ArrayList<BreakMachine.Event>()
        val carried = frozen?.machine?.takeIf { frozen.continuesAt(nowMillis) && it.atMillis <= nowMillis }
        var machine =
            if (carried != null) {
                BreakMachine.advance(BreakMachine.withSpecs(carried, specs), nowMillis, chains, specs, events)
            } else {
                // (what is due at the line — the 20s break of i = −∞ on a fresh start — starts at this first step)
                BreakMachine.advance(startedMachine(specs, frozen, nowMillis, basePeriods, chains, mode, runtime = true), nowMillis, chains, specs, events)
            }
        // (a fresh start's machine starts away, every device locked: [startedMachine])
        val advancedMode = carried?.baseMode ?: if (frozen == null) DynamicPeriods.MODE_AWAY else mode
        val switchIndex = events.size
        machine = BreakMachine.switchMode(machine, mode, chains, specs, events)
        return banked(frozen, machine, events, nowMillis, floor).copy(
            advancedMode = advancedMode,
            switchedMode = mode,
            switchIndex = switchIndex,
        )
    }

    /**
     * `docs/scheduler/scheduler_requirements.md`: *"one line per account"*, *"Delays in syncing between devices can modify
     * data retroactively"*. **The past from [fromMillis] to [nowMillis] walked again from what every device of the
     * account shares**, so two devices hold the same breaks behind the line once they hold the same inputs:
     *  - the mode at each instant is the account's — every device locked inside one of [pauses] (the pauses derived
     *    from every device's sessions), else at a screen — switched at their edges ([BreakMachine.walk]);
     *  - the periods are the state's ([basePeriods]: the user's edits, the breaks they placed and removed, the sleep
     *    schedule, the conducted look-aways), with nothing one device observed alone (its OS lock log, its live rest);
     *  - the machine at [fromMillis] is rebuilt from the record before it ([startedMachine]).
     * What was banked from [fromMillis] on is replaced by what this walk banks; the machine it ends with is switched to
     * [liveMode], the mode the line is in now. Its events are history: none is announced.
     */
    fun replayScreenBreaks(
        screenBreaks: List<ScreenBreak>,
        frozen: FrozenScreenBreaks,
        fromMillis: Long,
        nowMillis: Long,
        basePeriods: List<RestrictivePeriod>,
        pauses: List<TaskTimeRange>,
        liveMode: Int,
    ): BreakStep {
        val specs = dynamicPeriodSpecs(screenBreaks, basePeriods)
        val floor = nowMillis - SCREEN_BREAK_HISTORY_RETENTION_MILLIS
        // (a banked break the walk starts inside is walked again whole: the walk starts at its start)
        var from = maxOf(fromMillis, floor)
        while (true) {
            val inside = frozen.breaks.filter { it.startMillis < from && from < it.endMillis }.minOfOrNull { it.startMillis } ?: break
            from = inside
        }
        if (from >= nowMillis || specs.isEmpty()) return BreakStep(frozen, emptyList(), emptyList(), emptyList(), liveMode)
        val locked = mergeOccupied(pauses.filter { it.endEpochMillis > it.startEpochMillis })
        fun modeAt(t: Long): Int =
            if (locked.any { it.startEpochMillis <= t && t < it.endEpochMillis }) DynamicPeriods.MODE_AWAY else DynamicPeriods.MODE_AT_SCREEN
        val chains = BreakMachine.chainsOf(basePeriods)
        val kept = frozen.breaks.filter { it.startMillis < from }
        val before = FrozenScreenBreaks(kept, from, from, null)
        val start =
            startedMachine(specs, before, from, basePeriods, chains, modeAt(from), runtime = false).let { m ->
                // The account's pauses before the walk are history too: the stretches of "no screen" it lived.
                BreakMachine.absorbHistory(
                    m, chains, specs, banked = kept,
                    stretches = BreakMachine.chainsOfSpans(locked.filter { it.endEpochMillis <= from }.map { DynamicPeriods.Span(it.startEpochMillis, it.endEpochMillis) }),
                    minusInfinity = false,
                )
            }
        val events = ArrayList<BreakMachine.Event>()
        val edges = locked.flatMap { listOf(it.startEpochMillis, it.endEpochMillis) }.filter { it > from && it <= nowMillis }
        var machine = BreakMachine.walk(start, nowMillis, chains, specs, ::modeAt, edges, events)
        machine = BreakMachine.switchMode(machine, liveMode, chains, specs, events)
        val walked = FrozenScreenBreaks(kept, frozen.untilMillis, frozen.lineMillis, null)
        val walkedStep = banked(walked, machine, events, nowMillis, floor)
        // What the line banked from where the walk stops on is the line's: kept as it is.
        val ahead = frozen.breaks.filter { it.startMillis >= nowMillis }
        val step = walkedStep.copy(record = walkedStep.record.copy(breaks = (walkedStep.record.breaks.filter { it.startMillis < nowMillis } + ahead).sortedBy { it.startMillis }))
        // What the store is told: against what it held.
        val old = frozen.breaks.toSet()
        val now = step.record.breaks.toSet()
        return BreakStep(step.record, emptyList(), added = (now - old).toList(), removed = (old - now).toList(), advancedMode = liveMode)
    }

    /**
     * PRD §15 **"Look away now"** on the machine the line carries ([BreakMachine.conduct]): the conducted 20 s break
     * starts at [nowMillis]. The line is moved there first, like any other step.
     */
    fun conductScreenBreak(
        screenBreaks: List<ScreenBreak>,
        frozen: FrozenScreenBreaks?,
        nowMillis: Long,
        basePeriods: List<RestrictivePeriod>,
        mode: Int,
    ): BreakStep {
        val step = stepScreenBreaks(screenBreaks, frozen, nowMillis, basePeriods, mode)
        val machine = step.record.machine ?: return step
        val specs = dynamicPeriodSpecs(screenBreaks, basePeriods)
        val events = ArrayList(step.events)
        val conducted = BreakMachine.conduct(machine, BreakMachine.chainsOf(basePeriods), specs, events)
        return banked(frozen, conducted, events, nowMillis, nowMillis - SCREEN_BREAK_HISTORY_RETENTION_MILLIS).copy(
            advancedMode = step.advancedMode,
            switchedMode = step.switchedMode,
            switchIndex = step.switchIndex,
        )
    }

    /**
     * History was rewritten behind the line — a pause observed late ([observed], the stretches of "no screen" the
     * devices saw) or a break the app conducted ([dynamic]): the machine's bars are raised to cover it
     * ([BreakMachine.absorbHistory]). § *Rule Structure*: a trigger of its own, never a tick.
     */
    fun absorbScreenBreakHistory(
        screenBreaks: List<ScreenBreak>,
        frozen: FrozenScreenBreaks?,
        observed: List<TaskTimeRange>,
        /** The no-screen periods at the line ([BreakMachine.chainsOf]): what the drag is re-derived under. */
        chains: List<DynamicPeriods.Span>,
        dynamic: List<TaskTimeRange> = emptyList(),
        /** The breaks with where each cannot be chosen ([dynamicPeriodSpecs] over the periods [chains] came from). */
        specs: List<DynamicPeriods.Spec> = dynamicPeriodSpecs(screenBreaks),
    ): FrozenScreenBreaks? {
        val record = frozen ?: return null
        val machine = record.machine ?: return record
        val absorbed =
            BreakMachine.absorbHistory(
                machine,
                chains,
                specs,
                dynamic = dynamic.map { DynamicPeriods.Span(it.startEpochMillis, it.endEpochMillis) },
                stretches = observed.map { DynamicPeriods.Span(it.startEpochMillis, it.endEpochMillis) },
            )
        return if (absorbed == machine) record else record.copy(machine = absorbed)
    }

    /**
     * a new set of rules drops what the old one
     * deduced but history does not hold — the machine's bars are rebuilt from the banked breaks, the breaks the app
     * conducted ([dynamic]) and the "no screen" the devices observed ([observed]) ([BreakMachine.rebuildFromHistory]).
     * The line moves on from there to the clock at the runtime's next step.
     */
    fun rebuildScreenBreaksFromHistory(
        screenBreaks: List<ScreenBreak>,
        frozen: FrozenScreenBreaks?,
        observed: List<TaskTimeRange>,
        /** The no-screen periods at the line ([BreakMachine.chainsOf]): what the drag is re-derived under. */
        chains: List<DynamicPeriods.Span>,
        dynamic: List<TaskTimeRange> = emptyList(),
        /** The breaks with where each cannot be chosen ([dynamicPeriodSpecs] over the periods [chains] came from). */
        specs: List<DynamicPeriods.Spec> = dynamicPeriodSpecs(screenBreaks),
    ): FrozenScreenBreaks? {
        val record = frozen ?: return null
        val machine = record.machine ?: return record
        val rebuilt =
            BreakMachine.rebuildFromHistory(
                BreakMachine.withSpecs(machine, specs),
                chains,
                specs,
                banked = record.breaks,
                dynamic = dynamic.map { DynamicPeriods.Span(it.startEpochMillis, it.endEpochMillis) },
                stretches = observed.map { DynamicPeriods.Span(it.startEpochMillis, it.endEpochMillis) },
            )
        return if (rebuilt == machine) record else record.copy(machine = rebuilt)
    }

    /** The record after the machine moved: [events] banked and un-banked, pruned, the front and the machine at the line. */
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
                is BreakMachine.Event.Started ->
                    // (one the user placed is their period, drawn and synced as such: nothing to bank)
                    if (!e.conducted && !e.byUser) bank(BankedBreak(e.label, e.startMillis, e.endMillis))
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
            )
        return BreakStep(record, events, added, removed.filter { it in stored })
    }

    /**
     * **the mode the line is in**, given the mode the devices
     * report — mode 1 cannot be inside a 20 s break (*"When $now line$ enters a '20s screen break' restrictive period in
     * mode 1, it gets in mode 3"*), which the machine the line carries knows ([BreakMachine.effectiveMode]).
     */
    fun effectiveTpMode(frozen: FrozenScreenBreaks?, baseMode: Int, nowMillis: Long): Int {
        val machine = frozen?.machine ?: return baseMode
        val inside = BreakMachine.activesOf(machine).filter { it.startMillis <= nowMillis && nowMillis < it.endMillis }
        if (inside.isEmpty()) return baseMode
        return BreakMachine.effectiveMode(machine.copy(baseMode = baseMode, active = inside.first(), others = inside.drop(1)))
    }

    /**
     * The suffix a dynamic period's panel id carries when the now-line is **DRAGGING** it — the half-open
     * `(t_p, t_p + d]` that mode 1 pushes ahead of the line ([BreakMachine.Placed.openStart]).
     *
     * It is in the id and not in a field of its own because a dynamic period's panel is DERIVED: every fill
     * cuts the three and regenerates them ([fillSchedule]'s `kept` filter), so nothing persisted ever has to
     * carry it, and every reader already has the id in hand. Read it through [isDraggedScreenBreak].
     */
    const val DRAGGED_BREAK_ID_SUFFIX: String = "/dragged"

    /** A 5min or a 15min break (a pose): what a line at a screen holds at the line ([BreakMachine.Event.Owed]). */
    fun isPose(panel: TaskPanel): Boolean =
        panel.screenBreak && (panel.restrictiveKind == PeriodKinds.BREAK_5MIN || panel.restrictiveKind == PeriodKinds.BREAK_15MIN)

    /**
     * Whether [panel] is one of the three dynamic periods that the now-line is **dragging**, rather than one
     * simply placed where the machine put it.
     *
     * The distinction matters for exactly one reason, and it is a rule of the plan rather than of the
     * drawing: **a dragged period never happens.** Mode 1 says `t_p` may not be covered by one of the three,
     * so a pose the line reached is pushed to `(t_p, t_p + d]` and goes on being pushed at every position of
     * the line — no instant of the timeline is ever inside it. So [fillSchedule] draws it and does not plan
     * around it.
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
    ): List<TaskPanel> {
        val titleOfLabel = dynamicPeriodTitles(screenBreaks)
        val indexOfTitle = screenBreaks.withIndex().associate { (i, side) -> side.title to i }
        return placed
            .filter { it.coveredUntilMillis > fromMillis && it.coveredFromMillis <= toMillis }
            .map { p ->
                val title = titleOfLabel[p.label] ?: p.label
                // The half-open `(t_p, t_p + d]` of a dragged break, in the app's discrete milliseconds: the instant
                // `t_p` itself is genuinely left free, which is the whole of mode 1's rule.
                screenBreakPanel(
                    indexOfTitle[title] ?: 0, title, p.coveredFromMillis, p.coveredUntilMillis,
                    dragged = p.openStart,
                    kind = DynamicPeriods.breakKind(p.label),
                )
            }
            .sortedBy { it.startEpochMillis }
    }

    /**
     * **the three ahead of the line as they are
     * drawn** — the break the line is in, the one it drags (`]now line; now line + d]`, [isDraggedScreenBreak]), and every
     * one the machine places from there for a line that takes each break where it falls and is away in every known
     * no-screen period ([BreakMachine.predictExpected]). What the calendar draws and what the server is told.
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
    ): List<TaskPanel> {
        val specs = dynamicPeriodSpecs(screenBreaks, basePeriods)
        if (specs.isEmpty() || horizonMillis < nowMillis) return emptyList()
        val machine = breakMachineAt(screenBreaks, frozen, nowMillis, basePeriods, mode)
        val placed = BreakMachine.predictExpected(machine, horizonMillis + 1, BreakMachine.chainsOf(basePeriods), specs)
        return placedPanels(screenBreaks, placed, nowMillis, horizonMillis)
    }

    /**
     * **The breaks the line will meet on its PROBABLE path** — what a plan is built around: the breaks the calendar draws
     * ([screenBreakPanels], [BreakMachine.predictExpected]), less a 20s break mode 2 holds at the line (it obstructs
     * nothing). A line at a screen stays there to the next edge of a known no-screen period and is then expected away in
     * each (the night, the hour before bed) and at a screen elsewhere; an away line goes on away.
     *
     * User rule 2026-12-01 (*"use the scenarios that are probable to happen to stay efficient"*): until then a line at a
     * screen was held there through every night ahead ([BreakMachine.predict]), so the big scheduler spent its work on a
     * path the first lock threw away — and, since every pose of it falls in the nights, on splitting each night's
     * mode-1 branch at every pose. The at-screen answer inside a night is still there: the mode-1 branch
     * ([lineBranchPanels]), and the machine at the line. Any other path is a flip, where the engine lays the instant
     * policy (`SchedulerReducer.reduceSwitchTpMode`) and the big scheduler runs again.
     */
    fun breaksTheLineWillMeet(
        screenBreaks: List<ScreenBreak>,
        nowMillis: Long,
        horizonMillis: Long,
        basePeriods: List<RestrictivePeriod>,
        mode: Int,
        frozen: FrozenScreenBreaks?,
    ): List<TaskPanel> {
        val specs = dynamicPeriodSpecs(screenBreaks, basePeriods)
        if (specs.isEmpty() || horizonMillis < nowMillis) return emptyList()
        val machine = breakMachineAt(screenBreaks, frozen, nowMillis, basePeriods, mode)
        val placed =
            BreakMachine.predictExpected(machine, horizonMillis + 1, BreakMachine.chainsOf(basePeriods), specs)
                .filterNot { it.openStart }
        return placedPanels(screenBreaks, placed, nowMillis, horizonMillis)
    }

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
         * `calendar_requirements.md`) is no more, on every device whatever each banked ([breakRefusals]' removed markers).
         */
        panels: List<TaskPanel> = emptyList(),
    ): List<TaskPanel> {
        if (toMillis < fromMillis || frozen == null) return emptyList()
        val removals =
            breakRefusals(panels.filter { it.endEpochMillis > fromMillis && it.startEpochMillis <= toMillis && PeriodKinds.isRemovalKind(it.restrictiveKind) }, emptyMap())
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
            val label = DYNAMIC_BAR_LABELS.getOrNull(i) ?: side.title
            val kind = PeriodKinds.breakRefusedKind(label)
            DynamicPeriods.Spec(
                label = label,
                durationMillis = side.durationMillis,
                cadenceMillis = side.intervalMillis,
                // Where it cannot be chosen ([breakRefusals]), merged and sorted.
                refused = BreakMachine.chainsOfSpans(periods.filter { it.kind == kind }.map { DynamicPeriods.Span(it.startMillis, it.endMillis) }),
                // Where the user placed it, and removed it ([breakRefusals] too), merged and sorted.
                placed = PeriodKinds.breakPlacedKind(label).let { placedKind ->
                    BreakMachine.chainsOfSpans(periods.filter { it.kind == placedKind }.map { DynamicPeriods.Span(it.startMillis, it.endMillis) })
                },
                removed = PeriodKinds.breakRemovedKind(label).let { removedKind ->
                    BreakMachine.chainsOfSpans(periods.filter { it.kind == removedKind }.map { DynamicPeriods.Span(it.startMillis, it.endMillis) })
                },
            )
        }
    }

    /** Which of the account's breaks each bar label stands for — the inverse of [dynamicPeriodSpecs]. */
    fun dynamicPeriodTitles(screenBreaks: List<ScreenBreak>): Map<String, String> {
        val valid = screenBreaks.filter { isValidScreenBreak(it) }.sortedBy { it.durationMillis }
        return valid.mapIndexed { i, side -> (DYNAMIC_BAR_LABELS.getOrNull(i) ?: side.title) to side.title }.toMap()
    }

    /** The README's three, shortest first — the roles the recurrence bars are written against. */
    private val DYNAMIC_BAR_LABELS: List<String> =
        listOf(DynamicPeriods.LABEL_20S, DynamicPeriods.LABEL_5MIN, DynamicPeriods.LABEL_15MIN)

    /**
     * **the panels as the rules give them
     * at the line, with the breaks ahead of it** — [atLine], and a run does not hold where a break ahead of the line
     * refuses its task.
     *
     * A break is a rule parameterized by the line like any other (*"this 5min break becomes ]$now line$; $now line$ +
     * 5min]"*): the one the line drags is at `]line, line + d]` at every position of the line, so no stored span could
     * say where it is — it is read here, with the rules, wherever the break stands when the question is asked. The
     * runs the fill itself placed under a break are laid line-bound ([TaskPanel.lineBound]); this covers what no fill
     * could know, the break the line has carried on to since.
     *
     * Refuses, not covers: what a break takes from a run is decided per TASK — is this one's resilience to the
     * break's kind zero? ([breakRefusedRanges]). A task that has been given a non-zero one keeps its run through the
     * break, and the calendar draws that part hollow.
     *
     * It only ever reaches FORWARD: every refusing region begins at or after the line, so a run straddling it keeps
     * its elapsed head — the requirements' *"task panels in its passing"*. Only [isRegeneratedPanel] panels are
     * concerned: a pinned/manual block and a chore are pre-placed blocks no period moves. Each resumed piece takes a
     * distinct id so two blocks never share one.
     */
    fun atLine(
        panels: List<TaskPanel>,
        breakPanels: List<TaskPanel>,
        nowMillis: Long,
        // PRD §15: the break definitions the [breakPanels] were projected from, and the task attributes, so a
        // pose's OPEN period keeps the work it accepts instead of being cut like its closed head. Left empty
        // (tests, and any caller with no configuration in hand) every break reads as closed end to end, which
        // is the conservative answer: the whole span is cut, exactly as before.
        screenBreaks: List<ScreenBreak> = emptyList(),
        tasks: Map<TaskId, Task> = emptyMap(),
    ): List<TaskPanel> {
        // EVERY break ahead of the line, not only the one sitting on it. The plan is built for the line going on
        // in the mode it is in ([breaksTheLineWillMeet]): at the screen a pose the line reaches is dragged and
        // never happens, so the plan runs straight through the poses ahead — and this clip is the whole of what
        // makes each of them read as the period it is on screen, exactly as for the one the line is dragging.
        // Every refusing region begins at or after the now-line (the dragged one at `t_p + 1`, the half-open
        // `(t_p, t_p + d]`), so the clip only ever reaches forward.
        val chain = breakPanels.filter { it.endEpochMillis > nowMillis }
        if (chain.isEmpty()) return atLine(panels, nowMillis)
        val end = chain.maxOf { it.endEpochMillis }
        // What the chain refuses THIS task: `side-dev/README.md`'s resilience, and nothing else. A dynamic
        // period has no shape any more — it is one span of "no task allowed" end to end — so the question is
        // no longer "which part of the break is open" but the plain one every kind is asked: is this task's
        // resilience to that kind above zero? A task that IS resilient to it is not cut at all, and the
        // calendar draws that part hollow for exactly that reason.
        val refusedByTask = HashMap<TaskId?, List<TaskTimeRange>>()
        fun refusedRegions(taskId: TaskId?): List<TaskTimeRange> = refusedByTask.getOrPut(taskId) {
            val task = taskId?.let { tasks[it] }
            val out = mutableListOf<TaskTimeRange>()
            for (band in chain) {
                for (r in breakRefusedRanges(band, task)) {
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
                !isRegeneratedPanel(panel) || panel.isRestrictivePeriod -> listOf(panel)
                // Wholly past, or already past the break: untouched.
                panel.endEpochMillis <= nowMillis || panel.startEpochMillis >= end -> listOf(panel)
                // Every refusing region starts at/after the now-line, so a straddling panel keeps its elapsed
                // head (that time really was worked) and what survives resumes under a distinct id.
                else -> panel.minus(refusedRegions(panel.taskId))
            }
        }
    }

    /**
     * **mode 1**: **the panels as the rules give them at the
     * line** — every panel as it is, and the stretches of a run held at the line ([TaskPanel.heldAtLine], *"task B at
     * $now line$"*) with the line's extent: absent before the line reaches them, up to the line while it is in one,
     * whole once passed.
     * What the calendar draws and locks on: a "no screen" period still ahead reads whole because no task is laid in
     * it, not because one is cut out of the drawing.
     *
     * Bounded by what it is handed (the visible span on the display path), and the same list when no run holds at
     * the line at all.
     */
    fun atLine(panels: List<TaskPanel>, nowMillis: Long): List<TaskPanel> {
        if (panels.none { it.lineBound }) return panels
        return panels.flatMap { panel ->
            // A block the user placed is a pre-placed block no period moves: it is whole wherever it stands. (Anomaly
            // 2026-10-08: a run laid at the line, dragged by hand, kept the stretches it held there — and dragged
            // back onto a mode-1 line it was cut at the line. The reducer drops them now; one stored before is read so.)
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
     * PRD §8/§9: the panels with every ON-SCREEN task's work cut out of [noScreenRegions] — the stretches the
     * devices OBSERVED nobody at a screen for ([observedNoScreenRegions]).
     *
     * **A stretch carrying both calendar layers IS a "no on-screen task" period** (ADR 0002 pins that
     * identity), and a no-screen period overrides the on-screen task panels it covers — the same rule a
     * hand-drawn "No screen" panel already follows. Only that half of the rule was implemented: §9 refused to
     * BANK a record over an observed no-screen stretch, but the panel that record would have come from went on
     * being drawn straight across the hatch. So the calendar showed an on-screen task running on a machine the
     * OS reported asleep, which is the thing the bank rule exists to deny.
     *
     * Who is cut is the resilience and nothing else: a task is on-screen exactly when
     * [org.example.project.scheduler.model.Task.onScreen] — a `0` against [PeriodKinds.NO_SCREEN]. §9 lets an
     * off-screen task run in a no-screen period, so its panel is true there and is left alone; so is every
     * restrictive period (a period is not work) and every panel of no task at all.
     *
     * Display-side, like [atLine] and [carveSleepPanels]: the regions are the past
     * (`[floor, now]`), the fill only ever places ahead of the now-line, and what the devices report is not a
     * user edit — nothing here belongs in the stored plan. Whatever the cut vacates is then idle time and the
     * calendar draws it as a derived "Inactivity" band, exactly as any other uncovered past stretch.
     */
    fun clipRecordsForObservedNoScreen(
        records: List<TaskTimeRange>,
        task: Task?,
        noScreenRegions: List<TaskTimeRange>,
    ): List<TaskTimeRange> {
        if (noScreenRegions.isEmpty()) return records
        val regions = mergeOccupied(noScreenRegions)
        if (regions.isEmpty()) return records
        if (task == null || !task.onScreen) return records
        return records.flatMap { record ->
            subtractRegions(listOf(TaskTimeRange(record.startEpochMillis, record.endEpochMillis)), regions)
        }
    }

    fun clipPanelsForObservedNoScreen(
        panels: List<TaskPanel>,
        tasks: Map<TaskId, Task>,
        noScreenRegions: List<TaskTimeRange>,
    ): List<TaskPanel> {
        if (noScreenRegions.isEmpty()) return panels
        val regions = mergeOccupied(noScreenRegions)
        if (regions.isEmpty()) return panels
        return panels.flatMap { panel ->
            val task = panel.taskId?.let { tasks[it] }
            // A panel the user PLACED ([isUserPlaced]) is their own word that the work happened there, which the
            // OS's evidence does not overrule: it keeps its length and the derived period gives way instead (user
            // rule 2026-10-02) — the pre-placed block no period may move, as in [atLine].
            if (task == null || panel.isRestrictivePeriod || !task.onScreen || isUserPlaced(panel)) listOf(panel)
            else panel.minus(regions)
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
     * PRD §15 / CLAUDE.md "each fires exactly once, **in order**": the cue boundaries the line crossed, as a single list
     * sorted by their true boundary [CueCrossing.instant]. This is the pure core the engine's one cue sweep drives.
     *
     * **The breaks are the machine's own transitions** ([BreakMachine.Event], `docs/scheduler/scheduler_requirements.md` §
     * *Rule Structure*): the line entering the 20 s break is its start ([CueKind.LookAwayStart], resumed at its end); a
     * pose falls due where the line meets it — owed at a line that drags it ([BreakMachine.Event.Owed]), entered at one
     * that does not ([BreakMachine.Event.Started]), or grown out of the break the line was in by the chain rule
     * ([BreakMachine.Event.Grew]). Nothing here asks where a break falls: the machine said so as the line moved.
     *
     * A pose due already in [alreadyNotifiedPoseDues] is omitted, so a sweep that revisits an instant announces once;
     * a look-away carries its resume instant as [CueCrossing.endInstant].
     *
     * **In `t_p` mode 2 a screen break is not announced at all** ([DynamicPeriods.breaksAreNotifiedAt], asked with the
     * [mode] the line crossed it in) — every screen of the account is locked and nobody has said they are taking a
     * break. The break is still placed and banked. The **wind-down** and the reminders are unaffected.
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
                            if (!e.conducted && title != null) {
                                out += CueCrossing(e.startMillis, CueKind.LookAwayStart, title, e.endMillis)
                            }
                        } else if (!e.fromDrag) {
                            pose(e.label, e.startMillis)
                        }
                    // A pose held at a line at a screen is announced where it fell due; taken later, it is not again.
                    is BreakMachine.Event.Owed -> pose(e.label, e.dueMillis)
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
     * What is listed is what the calendar places there ([panels], a repeating one's occurrences derived over the window
     * by [PanelRepeats.expand]): the tasks, the reminder tags still to do and the restrictive periods — never a screen
     * break (the notification is about one, and a 20 s look-away every 20 minutes would drown the list), never a grey
     * inactivity stretch, and never the period itself. A block already running when the period begins is said at the
     * period's start; consecutive blocks of one title are one line. "Right after" is what begins first at or after the
     * period's end (everything beginning at that same instant), looked for over [NEXT_BREAK_SEARCH_MILLIS].
     */
    fun periodTimelineLines(
        panels: List<TaskPanel>,
        kind: String,
        startMillis: Long,
        endMillis: Long,
        tz: TimeZone,
    ): List<String> {
        if (endMillis < startMillis) return emptyList()
        val horizon = endMillis + NEXT_BREAK_SEARCH_MILLIS
        val candidates =
            PanelRepeats.expand(panels, startMillis, horizon, tz).filter { p ->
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
        else periodTimelineLines(state.panels, kind, startMillis, endMillis, tz)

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
     * This is the one query the server's whole copy of the schedule comes out of, and both readings of it are taken
     * here so they cannot name different breaks: the **windows** the mode-3 evaluation compares the line against —
     * mode 3 drags no pose, so where one is placed is where it happens — and the two **dues**, the first window of each
     * kind. A window straddling [nowMillis] is kept; one wholly elapsed is not.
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
        val machine = breakMachineAt(screenBreaks, frozen, nowMillis, basePeriods, mode)
        // A pose a line at a screen holds is OWED ([BreakMachine.Event.Owed]): it is the whole of what the rules say until
        // the line takes it, and where the breaks after it fall depends on when that is. So the published set is that one
        // window, from its due and one length long — a fixed pair, so the rules do not move with the line at every
        // sample; the line taking it (a mode edge) publishes again.
        BreakMachine.dragsOf(machine).filter { it.label != DynamicPeriods.LABEL_20S }.minByOrNull { it.dueMillis }?.let { owed ->
            val key = titleOfLabel[owed.label]?.let { keyOfTitle[it] } ?: return emptyList()
            val length = specs.firstOrNull { it.label == owed.label }?.durationMillis ?: return emptyList()
            return listOf(PoseWindow(key, owed.dueMillis, owed.dueMillis + length))
        }
        val placed =
            BreakMachine.predictExpected(machine, nowMillis + NEXT_BREAK_SEARCH_MILLIS, BreakMachine.chainsOf(basePeriods), specs)
        return placed
            .mapNotNull { p ->
                val key = titleOfLabel[p.label]?.let { keyOfTitle[it] } ?: return@mapNotNull null
                if (p.coveredUntilMillis <= nowMillis) return@mapNotNull null
                PoseWindow(key, p.startMillis, p.coveredUntilMillis)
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

    /**
     * **the restrictive periods a screen-break panel is** — the one
     * reading the fill, the check at the line, the calendar clip and the record banking all ask. Its own kind
     * ([DynamicPeriods.breakKind]) end to end, and for the 5 min break *"the first minute that allow no tasks"* as an
     * [PeriodKinds.INACTIVITY] period over its first minute. (The "no screen" period every break is accompanied by is its
     * kind's companion, [PeriodKinds.defaultStyle].)
     */
    fun screenBreakPeriods(panel: TaskPanel): List<RestrictivePeriod> {
        val kind = panel.restrictiveKind
        val own = RestrictivePeriod(panel.startEpochMillis, panel.endEpochMillis, kind, panel.title)
        if (kind != PeriodKinds.BREAK_5MIN) return listOf(own)
        val closedEnd = minOf(panel.endEpochMillis, panel.startEpochMillis + DynamicPeriods.BREAK_5MIN_NO_TASK_MILLIS)
        return listOf(own, RestrictivePeriod(panel.startEpochMillis, closedEnd, PeriodKinds.INACTIVITY, panel.title))
    }

    /**
     * The parts of the break [band] that REFUSE [task] ([screenBreakPeriods]): the whole break when the task's
     * resilience to its kind is `0` (or there is no task), else only a 5 min break's first minute.
     */
    fun breakRefusedRanges(band: TaskPanel, task: Task?): List<TaskTimeRange> =
        screenBreakPeriods(band)
            .filter { task == null || task.resilienceFor(it.kind) <= 0.0 }
            .map { TaskTimeRange(it.startMillis, it.endMillis) }
            .let(::mergeOccupied)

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
                            .flatMap { breakRefusedRanges(it, task) },
                    )
                if (refused.isEmpty()) return@mapValues task
                val cut = subtractRegions(task.record, refused)
                if (cut == task.record) task else task.copy(record = cut).also { changed = true }
            }
        return if (changed) state.copy(tasks = tasks) else state
    }

    /** [breakRefusedRanges] for a banked break, read off its role ([BankedBreak.label]). */
    fun breakRefusedRanges(banked: BankedBreak, task: Task?): List<TaskTimeRange> =
        breakRefusedRanges(bankedBreakPanel(banked), task)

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
        panels.firstOrNull { it.startEpochMillis <= nowMillis && nowMillis < it.endEpochMillis }

    /**
     * PRD §11: the panel covering [nowMillis] (pinned or auto) — what to notify as the current task.
     *
     * **Asked with the MODE, because that is what the schedule is parameterized by.**
     * *"Mode 2 & 3: $now line$ must be covered by
     * the period 'no on-screen task'"* — a constraint on the line at EVERY instant it is in one of those
     * modes, not only at the instant the last fill happened to run. The fill now covers the whole continuation in an
     * away mode and a flip re-plans at the flip, but a plan can still be read in the moment between a flip and its
     * re-plan — and when the cover was zero wide the line walked straight into the on-screen task the plan put after
     * the first run: the app **announced "Task to do now" in the middle of a declared-away spell** (account 3,
     * 15:08:40 on 2026-09-12, away since 14:54:15).
     *
     * So the mode is applied HERE, where the question is asked, rather than by trying to keep a stored plan
     * continuously true: in either away mode an ON-SCREEN task is not scheduled at the line, whatever a plan
     * built under mode 1 says. Who survives is the resilience and nothing else ([Task.onScreen] — a `0`
     * against [PeriodKinds.NO_SCREEN]), the same predicate [clipPanelsForObservedNoScreen] cuts the display
     * with and [clipRecordsForObservedNoScreen] refuses to bank a record with. Those two shipped and this one
     * did not, which is why the calendar drew no task across the stretch, the bank stored none, and the app
     * still spoke one.
     *
     * A period, a screen break, a reminder tag or a panel of no task at all is not work and is returned
     * unchanged — the mode says nothing about them.
     */
    fun currentPanel(
        state: SchedulerState,
        nowMillis: Long,
        tpMode: Int = DynamicPeriods.MODE_AT_SCREEN,
    ): TaskPanel? = currentPanelOf(panelAt(state.panels, nowMillis), state, tpMode)

    /**
     * [currentPanel] for the panel the rules already hold at the line — the runtime cursor's
     * ([RuleProgram.Cursor.panel]), so the mode is applied in one place whoever found the panel.
     */
    fun currentPanelOf(panel: TaskPanel?, state: SchedulerState, tpMode: Int): TaskPanel? {
        if (panel == null) return null
        if (!DynamicPeriods.lineIsCoveredAt(tpMode)) return panel
        val task = panel.taskId?.let { state.tasks[it] } ?: return panel
        return if (task.onScreen) null else panel
    }

    /**
     * PRD §7 **"Switch task"**: the task the now-line is actually **on** — the panel covering [nowMillis]
     * that stands for real work, or null when there is none.
     *
     * Everything else the calendar draws across the now-line is not a task and so is nothing to switch away
     * from: a screen break, a sleep band, a grey inactivity or a no-screen period (all of which carry no
     * [TaskPanel.taskId] anyway) and a zero-duration §14 reminder tag. Unlike [currentPanel] this is not "the
     * first panel here" but "the task here", so a task panel drawn under one of those overlays is still found.
     */
    fun taskAtNowLine(state: SchedulerState, nowMillis: Long): TaskId? =
        state.panels.firstOrNull {
            isWorkPanel(it) && it.startEpochMillis <= nowMillis && nowMillis < it.endEpochMillis
        }?.taskId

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
     * **A period the line is DRAGGING is not one of them** ([isDraggedScreenBreak],
     * `docs/invariants/screen-breaks.md`) — the same drop `fillSchedule` makes when it builds its
     * `restrictions`, and for the same reason: mode 1 pushes an owed pose ahead of the line at every position
     * of the line, so no instant of the timeline is ever inside it and it obstructs nothing. It is drawn, it
     * is cued and it still says a break is owed; what it is not is a restriction on the task running now.
     * Asking this without the drop is how the §7 picker came to paint every task red while the line was
     * dragging a 15-minute pose: the panel is materialized as `[t_p + 1, t_p + d + 1)` at the instant of the
     * fill, and the line then sweeps into it long before the next re-plan pushes it forward again.
     *
     * One thing it deliberately does NOT see: mode 2's `no on-screen task` cover, which is an environment period
     * the fill builds for itself and never a
     * panel. That is a restriction this answer misses while the user is AWAY — which is a state the chord
     * that asks this question is not struck in.
     */
    fun restrictiveKindsAt(state: SchedulerState, nowMillis: Long): Set<String> =
        state.panels.asSequence()
            .filter { it.startEpochMillis <= nowMillis && nowMillis < it.endEpochMillis }
            .filterNot { isDraggedScreenBreak(it) }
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
     * A scan, asked when the state or the loop changes, never per tick.
     */
    fun quotaPeriods(state: SchedulerState, fromMillis: Long, toMillis: Long, timeZone: TimeZone): List<TaskPanel> {
        if (toMillis <= fromMillis) return emptyList()
        val scheduled = setOf(PeriodKinds.SLEEP, PeriodKinds.BEFORE_BED)
        val held = PanelRepeats.expand(state.panels, fromMillis, toMillis, timeZone).filter { panel ->
            panel.isRestrictivePeriod && !isDraggedScreenBreak(panel) &&
                panel.startEpochMillis < toMillis && panel.endEpochMillis > fromMillis &&
                // A night or a wind-down hour the fill laid is the projection's, and a break the machine placed is
                // nobody's to count; one the user drew is their own.
                // (A look-away the app CONDUCTED is a record, kept behind the line only: one-sided too.)
                !panel.conductedBreak &&
                (isUserPlaced(panel) || (panel.restrictiveKind !in scheduled && !panel.screenBreak))
        }
        return held + sleepPanels(state.sleep, fromMillis, toMillis, timeZone) + beforeBedPanels(state, fromMillis, toMillis, timeZone)
    }

    /**
     * A task's **resilience multiplier** inside [kinds] — `1` where nothing restricts it, `0` where it is
     * forbidden, and a fraction where its share is merely scaled. [PeriodKinds.multiplier] is the whole of
     * it; this overload exists only so a caller asking it of many tasks reads the kinds once.
     */
    fun taskResilienceIn(state: SchedulerState, taskId: TaskId, kinds: Set<String>): Double =
        PeriodKinds.multiplier(state.tasks[taskId]?.resilience.orEmpty(), kinds, taskId)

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
     * is replayed from) is what keeps CLAUDE.md's resume contract: a chain of re-plans over the refusal reaches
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
     * history the frozen past is replayed from — is what keeps CLAUDE.md's resume contract. A marker stamped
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
     * CLAUDE.md reconstructibility rule: true for a panel [fillSchedule] **regenerates** deterministically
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
        panel.screenBreak || panel.sleep || panel.id.startsWith(BEFORE_BED_PANEL_ID_PREFIX) ||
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
     * **An element the user added** (`scheduler_requirements.md` R78: *"never … remove elements added by the user"*;
     * R96: *"edits from the user … win over what is on the line"*): a panel the user placed ([isUserPlaced]) or an
     * occurrence of one the user set repeating ([PanelRepeats.isOccurrence]) — the repeat is the user's edit, each
     * occurrence an element it adds. What the rules give way to and never choose a break inside ([breakRefusals],
     * [placedRefusing]); [isUserPlaced] stays the outline's and the pin box's question.
     */
    fun isUsersEdit(panel: TaskPanel): Boolean =
        isPinnedByUser(panel) &&
            (isUserPlaced(panel) || (PanelRepeats.isOccurrence(panel) && !panel.auto && !panel.chore && !panel.screenBreak && !panel.sleep))

    /**
     * The pin box checked (`calendar_requirements.md`: a block the user unpins is no longer outlined in blue and the
     * generated script can remove it): a task panel's [TaskPanel.pinned], its existence pin; a period's
     * [TaskPanel.periodUnpinned], the only pin a period carries.
     */
    fun isPinnedByUser(panel: TaskPanel): Boolean = if (panel.isRestrictivePeriod) !panel.periodUnpinned else panel.pinned

    /** The pins a panel SHOWS and an edit starts from: a period's existence pin is [isPinnedByUser]'s. */
    fun pinsOf(panel: TaskPanel): PanelPins =
        if (panel.isRestrictivePeriod) panel.pins.copy(existence = isPinnedByUser(panel)) else panel.pins

    /**
     * **A period the generated script may remove** (`calendar_requirements.md`): one the user placed and then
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
         * Stated in a **window off the left menu**, as a rule the app then applies wherever it falls: the
         * §17 sleep schedule's windows and the wind-down hours it implies, and the §18 Alarms window's
         * alarms and timers ([ringOutline]). Drawn ORANGE.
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
     * is (a task panel, a period of any kind), and what is left over is orange exactly when it is a
     * restrictive period — because the only periods the app lays by itself are the ones a repeating rule puts
     * there (the §17 sleep windows and the wind-down hours measured back from them). So there is no list of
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
        // "Look away now" is the user's edit (`calendar_requirements.md`: *"When a user edits an interval of an element,
        // it becomes outlined in blue"*): the press adds a "20s break" on [press, press + 20 s], which nothing but the
        // user may place there (R73). Unpinned, it is no longer blue, like any block of the user's.
        panel.conductedBreak -> if (isPinnedByUser(panel)) PanelOutline.User else PanelOutline.None
        panel.screenBreak -> PanelOutline.Dynamic
        // What the hole rule laid where a dragged block had stood is nobody's statement: no outline (anomaly
        // 2026-10-10, *"an 'Inactivity' blue outlined block filling the vacated time interval"*).
        panel.tmFill -> PanelOutline.None
        // `calendar_requirements.md`: *"If the user unpins a block outlined in blue, it is not outlined in blue anymore
        // and the generated script can remove it."*
        isUserPlaced(panel) -> if (isPinnedByUser(panel)) PanelOutline.User else PanelOutline.None
        panel.isRestrictivePeriod -> PanelOutline.Pattern
        else -> PanelOutline.None
    }

    /**
     * **A period the USER stated** — on the calendar (blue, [PanelOutline.User]) or as a rule in a window off the left
     * menu (orange, [PanelOutline.Pattern]: the §17 sleep windows and wind-down hours, a repeating period's
     * occurrences) — as opposed to one the app placed by itself (the dynamic breaks, grey). These are the periods a
     * combination rule's "then … or …" fires from (`PeriodKindConfig.closeRegions`' `manual`): the user's rule was
     * *"when the user manually adds the period in the calendar"*, and a sleep window is the user's period too — over
     * what is left of it: where the line crossed it in mode 1 it retracted, and states nothing
     * ([statedKindRegions]' `atScreenPast`).
     */
    fun isUserStated(panel: TaskPanel): Boolean =
        when (panelOutline(panel)) {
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
     * `docs/scheduler/calendar_requirements.md`: *"When a user edits an interval of an element, it becomes outlined in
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
        // The device's live ongoing/held pause, if any ([liveRestGap]). Handed to the recurrence bars as the
        // restrictive period it is ([liveRestPeriod]), so the grid moves with a pause the derives have not
        // banked yet — and nothing is stored.
        liveRest: LiveRest? = null,
        // What the DEVICES observed about whether anybody was at a screen ([observedNoScreenRegions], through
        // `SchedulerReducer.noScreenEvidence`). Handed to the recurrence bars as the restrictive periods it is
        // ([observedNoScreenPeriods]), so a pause the app was not watching from the inside — one that ended, one
        // a derive has retired, anything at all before a restart — still bars the breaks the README says it does.
        noScreenEvidence: List<TaskTimeRange> = emptyList(),
        // The instant to materialize the plan out to — **the horizon follows what is displayed**, never a
        // fixed 168h. Live callers pass [scheduleHorizonEndMillis] of the displayed span (the reducer, via
        // `SchedulerReducer.scheduleHorizonEndMillis`), so a calendar showing today computes only up to its
        // end, and a closed one twenty minutes. A DISPLAY caller viewing a week past the 168h ceiling passes that week's end
        // directly. The work is O(horizon); a distant week is meant to be filled off the UI thread (it "takes
        // time to display", never freezes), and nothing beyond the requested horizon is retained, so
        // navigating back simply refills the nearer window. The default is the ceiling, for tests and for any
        // caller that genuinely wants the maximum span.
        horizonMillis: Long = nowMillis + SCHEDULE_HORIZON_MILLIS,
        // PRD §9 / CLAUDE.md trigger rule: when non-null, this is an **extension**, not a re-plan — the auto
        // panels already materialized before this instant are KEPT (replayed as served time, exactly as if the
        // fill had just placed them) and only the tail past them is generated. The
        // rolling-horizon / calendar-navigation refills use it so that merely *displaying* more days never
        // rewrites the plan the user is already looking at; only a change to the scheduling rules
        // ([schedulingSignature]) re-plans from `now` (null).
        keepExistingUntilMillis: Long? = null,
        // `side-dev/README.md` § *$t_p$ 3 modes*: which mode the now-line is in — mode 1 while a device of the
        // account is unlocked, mode 2 otherwise ([tpMode] / [anyDeviceUnlockedAt]). It decides where the three
        // dynamic periods sit relative to the line and nothing else. The engine injects it through
        // `SchedulerReducer.tpMode`; the default is mode 1, which is what a shell with no device signal
        // (tests, a headless host that cannot read a lock) should assume — somebody is at a screen.
        tpMode: Int = DynamicPeriods.MODE_AT_SCREEN,
        // PRD §6/§9: where this fill reports what it read and what it ANSWERED — the two halves
        // `docs/scheduler/scheduler_requirements.md` names separately and which must never be confused for each other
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
        // The mode-1 branch over the no-screen carriers ahead ([lineBranchPanels]): the runs held in reserve for a line
        // that reaches a night still at a screen. Wholly held at the line, so nothing of them is drawn ahead of it
        // ([atLine]): a DISPLAY fill of a window past the definitive front ([instantDisplayPlan]) has no line in it and
        // leaves them out — on a real account they were nine tenths of its cost (a search per break-cut piece of every
        // night, each replaying the whole lookback: 16 s for a week five days out, 2026-11-30).
        lineBranches: Boolean = true,
    ): List<TaskPanel> {
        var ruleState: List<String> = emptyList()
        fillObserver?.invoke()
        // Only the fill itself is measured: describing it is a diagnostic the two plan reductions ask for,
        // and folding its cost into `scheduler.fillSchedule` would misreport what a re-plan costs a user
        // (CLAUDE.md — the section is how the re-plan cost is checked rather than assumed).
        fun fillOnce(
            planned: List<TaskPanel>,
            held: List<RestrictivePeriod> = emptyList(),
            read: ((UserRules.Outputs) -> Unit)? = null,
        ): List<TaskPanel> =
            fillScheduleUninstrumented(
                state, nowMillis, timeZone, liveRest, noScreenEvidence, horizonMillis,
                keepExistingUntilMillis, tpMode, if (rulesSink == null) null else ({ ruleState = it }), cycleSink,
                adoptedPlacements, adoptedCycle, searchBudget = searchBudget, extraSeeds = extraSeeds,
                searchSink = searchSink, repeatBeyondMillis = repeatBeyondMillis, frozenBreaks = frozenBreaks,
                idleSink = idleSink, unrollOnly = unrollOnly, instant = instant,
                noPast = noPast, lineBranches = lineBranches, userRulesPlanned = planned,
                userRulesHeld = held, userRulesSink = read,
            )
        val panels =
            Perf.measure("scheduler.fillSchedule") {
                var out = fillOnce(emptyList())
                // The user's rules hold all at once (R43): they also read what the plan placed. Each pass reads the
                // plan the last one returned, until what the rules require of it stops moving ([USER_RULES_PASSES]:
                // C32, the user's rules run unoptimized). An account without any does one pass, as it always did.
                //
                // Read on each plan alone, the passes need not settle: refusing B after where A ended moves where A ends
                // (2026-12-10, `RulesHoldOnThePlanTest`: 216 of 550 readings broken with three passes, 113 of 430 with
                // twelve). So the refusals ("no B") read on every plan so far are KEPT for the passes after it: they
                // only grow, and a refusal places nothing — it only keeps a task out where the plan then lays another.
                // A plan is sound when no run of it is in a refusal the rules read on it; the last sound one is what
                // the fill returns when the passes run out before the plan stops moving (40 random sets of refusals between two
                // tasks: 0 of 1,259 readings broken with [USER_RULES_PASSES] = 16, one set not settled and its last sound plan
                // returned; 8 passes still broke 8).
                if (state.userRules.isNotBlank()) {
                    val held = ArrayList<RestrictivePeriod>()
                    var sound: List<TaskPanel>? = null
                    var settled = false
                    for (pass in 1 until USER_RULES_PASSES) {
                        val planned = out.filter { it.auto && it.taskId != null && !it.isRestrictivePeriod && it.endEpochMillis > nowMillis }
                        var read = UserRules.Outputs()
                        val next = fillOnce(planned, held.toList()) { read = it }
                        // `read`: what the rules require of `out`.
                        val refusals = read.periods.filter { PeriodKinds.refusedTaskOf(it.kind) != null }
                        if (!runsInRefusals(out, refusals, nowMillis)) sound = out
                        if (next.map { Triple(it.taskId, it.startEpochMillis, it.endEpochMillis) } ==
                            out.map { Triple(it.taskId, it.startEpochMillis, it.endEpochMillis) }
                        ) {
                            settled = true
                            break
                        }
                        for (r in refusals) if (r !in held) held += r
                        out = next
                    }
                    if (!settled) {
                        sound?.let { out = it }
                            ?: org.example.project.scheduler.platform.Diagnostics.log("user rules: the plan did not settle in $USER_RULES_PASSES passes; a run may stand in a refusal")
                    }
                }
                out
            }
        // The returned set of rules is read off what the fill RETURNED, here, rather than collected inside
        // it: the fill has several exits and a rule list assembled at one of them would be a second, partial
        // reading of the same answer (CLAUDE.md *one rule, one funnel*).
        rulesSink?.invoke(
            SchedulerRunRules(
                ruleState = ruleState,
                rules = LazyLines { describeScheduleRules(panels, nowMillis, tpMode, state.tasks) },
            ),
        )
        return panels
    }

    /**
     * **the instant schedule the calendar shows over the displayed span
     * `[windowStartMillis, windowEndMillis)` past the definitive front** — the one place that question is answered.
     *
     * The requirement is about what is SHOWN: *"the user goes to see thousands of years in the future: the schedule
     * displayed doesn't break any rules, and the ratio targets and minimum lengths are roughly respected"*. So its cost
     * follows the window, never its distance from the line (CLAUDE.md, *cost follows the screen*).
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
        state.panels.asSequence()
            .filter { isPlanRun(it) && it.endEpochMillis > nowMillis }
            .sortedBy { it.startEpochMillis }
            .map { org.example.project.scheduler.model.RulePlacement(it.taskId!!, it.startEpochMillis, it.endEpochMillis, it.alternativeTaskId, it.alternativeSpans) }
            .toList()

    fun instantDisplayPlan(
        state: SchedulerState,
        nowMillis: Long,
        frontMillis: Long,
        windowStartMillis: Long,
        windowEndMillis: Long,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
        liveRest: LiveRest? = null,
        noScreenEvidence: List<TaskTimeRange> = emptyList(),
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
                    liveRest = liveRest,
                    noScreenEvidence = noScreenEvidence,
                    keepExistingUntilMillis = frontMillis,
                    tpMode = tpMode,
                    frozenBreaks = frozenBreaks,
                    instant = true,
                    lineBranches = false,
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
                    lineBranches = false,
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
                    isPlanRun(p) && p.endEpochMillis > from -> p.copy(startEpochMillis = from)
                    else -> null
                }
            }
        }
        return stated.values.toList() + decided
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
                    !isInstantDecision(it) -> null
                    it.startEpochMillis >= from && it.startEpochMillis < until -> it
                    isPlanRun(it) && it.startEpochMillis < from && it.endEpochMillis > from -> it.copy(startEpochMillis = from)
                    else -> null
                }
            }

        /** Its breaks begun in its warm-up and going on at its start: shown whole, the segment before stopping there. */
        fun straddlers(): List<TaskPanel> =
            if (from == Long.MIN_VALUE) emptyList() else raw.filter { it.screenBreak && it.startEpochMillis < from && it.endEpochMillis > from }

        /** [own], stopping where the next segment's [straddlers] start: a run is cut there, a break over it goes. */
        fun trimmedBy(next: List<TaskPanel>): List<TaskPanel> {
            val cut = next.minOfOrNull { it.startEpochMillis } ?: return own()
            return own().mapNotNull { p ->
                when {
                    p.endEpochMillis <= cut -> p
                    isPlanRun(p) && p.startEpochMillis < cut -> p.copy(endEpochMillis = cut)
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

    /** What an instant plan DECIDED (a run, a break it walked to) rather than what the state states (shown once). */
    internal fun isInstantDecision(panel: TaskPanel): Boolean = isPlanRun(panel) || panel.screenBreak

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
    fun isPlanRun(panel: TaskPanel): Boolean =
        panel.auto && !panel.pinned && !panel.chore && panel.taskId != null && !panel.isRestrictivePeriod && !isLineBranch(panel)

    /** Id prefix of a run of the mode-1 branch over a night or wind-down hour ahead ([isLineBranch]). */
    const val LINE_BRANCH_ID_PREFIX: String = "line/"

    /**
     * User rule 2026-11-06: **a run the rules hold for a line that reaches a no-screen carrier ahead (a night, the hour
     * before bed) still at a screen** — laid by the mode-1 fill, held at the line over its whole span
     * ([TaskPanel.heldAtLine]), so nothing of it is drawn before the line gets there. It is the answer for that
     * (line, mode 1), not the plan the score continues from: never a seed, never published to a peer, never the plan a
     * flip leaves (each mode-1 fill makes it again, the one laid at a flip included).
     */
    fun isLineBranch(panel: TaskPanel): Boolean = panel.id.startsWith(LINE_BRANCH_ID_PREFIX)

    /** The plan's own runs ([isPlanRun]) from [nowMillis] on, a run the line is inside starting at the line. */
    fun placementsAhead(panels: List<TaskPanel>, nowMillis: Long): List<org.example.project.scheduler.model.RulePlacement> =
        panels.asSequence()
            .filter { isPlanRun(it) && it.endEpochMillis > nowMillis }
            .sortedBy { it.startEpochMillis }
            .map {
                org.example.project.scheduler.model.RulePlacement(
                    it.taskId!!, maxOf(it.startEpochMillis, nowMillis), it.endEpochMillis, it.alternativeTaskId,
                    it.alternativeSpans,
                )
            }
            .toList()

    /**
     * **does a flip from [from] to [to] change the plan?** Only
     * a change of CLASS does. Modes 2 and 3 place everything identically — they differ in the cue alone
     * ([DynamicPeriods.breaksAreNotifiedAt]) — so a flip between them has nothing to lay and nothing to re-plan, and a
     * re-plan there only rewrote a definitive schedule with a search that could land elsewhere.
     */
    fun tpModeFlipChangesPlan(from: Int, to: Int): Boolean =
        DynamicPeriods.lineIsCoveredAt(from) != DynamicPeriods.lineIsCoveredAt(to)

    /**
     * The user, 2026-10-08: *"Switching to $now line$ mode 3 doesn't change the input in itself … The previous set of
     * rules output is therefore still applied and the schedule in the future doesn't change."*
     *
     * **The mode the PLAN is for, the line having moved into [mode]**, [held] being the one it was for: mode 3 keeps
     * it — whatever plan is in force goes on, and the line crossing a panel whose task has no resilience to "no
     * screen" only retracts that panel as it moves (the display clips it, the bank refuses it). Modes 1 and 2 are
     * their own. So a plan is laid or made for another class only where the line arrives in mode 1 or in mode 2 and
     * the plan in force is the other's ([tpModeFlipChangesPlan] of the two plan modes): 1 → 3 → 1 changes nothing,
     * 2 → 3 → 1 lays the at-screen plan at the last step. Never mode 3: no fill is asked for that mode.
     */
    fun planModeAfter(held: Int, mode: Int): Int = if (mode == DynamicPeriods.MODE_ON_BREAK) held else mode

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
     * PRD §6 / `docs/scheduler/scheduler_requirements.md`: **the set of rules the scheduler RETURNED**, spelled for a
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
     * was made ([SchedulerState.planBasis]); the rules are read at [nowMillis] in [tpMode], as any run's are. Null when
     * the state holds no plan.
     */
    fun planInForceRun(state: SchedulerState, nowMillis: Long, tpMode: Int): org.example.project.scheduler.state.SchedulerRunEntry? {
        val basis = state.planBasis ?: return null
        val planned = state.panels.filter { it.auto && !it.chore }
        if (planned.isEmpty()) return null
        return org.example.project.scheduler.state.SchedulerRunEntry(
            timeMillis = basis.madeAtMillis,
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
     *  - **The mode stated is the line's.** The rules are found for a mode CLASS (at a screen: modes 1 and 3), and
     *    [tpMode] names the class. A line standing in a 20-second break is in mode 3 — the requirements send it there
     *    — so the head says so rather than "mode 1" over a break only mode 3 may cross.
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
        val runs = instructions.filter { !it.screenBreak }
        val breaks = instructions.filter { it.screenBreak }
        // The line standing in a 20-second break is in mode 3, whichever of the two at-screen modes the class is named by.
        val inLookAway = breaks.any { it.restrictiveKind == PeriodKinds.BREAK_20S && it.startEpochMillis <= nowMillis }
        val lineMode = if (tpMode == DynamicPeriods.MODE_AT_SCREEN && inLookAway) DynamicPeriods.MODE_ON_BREAK else tpMode
        val modeNote =
            if (lineMode == tpMode) ""
            else " (it entered a 20s screen break in mode $tpMode and goes back to it when it leaves the break; the rules below are the ones found for both)"
        // § *Rule Structure*: the rules are sequential local branches and the triggers they change at. The head says
        // what every rule below is read against, and the triggers that are not an instant of the timeline.
        val head =
            "now-line mode $lineMode — ${DynamicPeriods.modeLabel(lineMode)}$modeNote; offsets are from the now-line\n" +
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
                if (run.lineBound) lines += "    if the now-line is in mode 1, then this run is held at the now-line where a period gives way to it"
            }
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

    /**
     * [fillSchedule]'s body. Split out only so the fill can be timed as one section without a `return@measure`
     * on every one of its exits — CLAUDE.md's rule is that a re-plan happens on a rule change and never on a
     * tick, and this section is how that is checked rather than assumed.
     */
    /** How many times a fill may read the user's rules on the plan it made ([fillSchedule]); it stops as soon as the plan stops moving. */
    const val USER_RULES_PASSES: Int = 16

    /** R43: whether a run of [plan] ahead of [nowMillis] stands in one of [refusals] of its own task ("no B"). */
    private fun runsInRefusals(plan: List<TaskPanel>, refusals: List<RestrictivePeriod>, nowMillis: Long): Boolean {
        if (refusals.isEmpty()) return false
        val byTask = refusals.groupBy { PeriodKinds.refusedTaskOf(it.kind) }
        return plan.any { p ->
            val task = p.taskId ?: return@any false
            if (p.isRestrictivePeriod || p.endEpochMillis <= nowMillis) return@any false
            val start = maxOf(p.startEpochMillis, nowMillis)
            byTask[task.value].orEmpty().any { it.startMillis < p.endEpochMillis && it.endMillis > start }
        }
    }

    /** How far back the user's rules read the line: a day, so `l` of what crosses the chip is found. */
    private const val USER_RULES_LOOKBACK_MILLIS: Long = 24L * 60 * 60 * 1000

    /**
     * The line as the user's rules read it ([UserRules.Item]): the task blocks (by their task's title) and the periods
     * (by their element's name) over a day back to [untilMillis]. A "no B" a removal left is the user's `no "B"`.
     */
    private fun userRulesItems(
        state: SchedulerState,
        panels: List<TaskPanel>,
        periods: List<RestrictivePeriod>,
        nowMillis: Long,
        untilMillis: Long,
    ): List<UserRules.Item> {
        val from = nowMillis - USER_RULES_LOOKBACK_MILLIS
        val out = ArrayList<UserRules.Item>()
        // User 2026-12-09: a category the rules name is on the line wherever a task of it is (`UserRules.categoryElements`).
        val named = UserRules.categoryElements(state)
        for (panel in panels) {
            val id = panel.taskId ?: continue
            if (panel.isRestrictivePeriod || panel.chore || panel.endEpochMillis <= from || panel.startEpochMillis >= untilMillis) continue
            val task = state.tasks[id] ?: continue
            out += UserRules.Item(task.title, panel.startEpochMillis, panel.endEpochMillis, usersEdit = isUsersEdit(panel))
            for ((categoryId, element) in named) {
                if (categoryId in task.categoryIds && element != task.title) {
                    out += UserRules.Item(element, panel.startEpochMillis, panel.endEpochMillis, usersEdit = isUsersEdit(panel))
                }
            }
        }
        for (p in periods) {
            if (p.endMillis <= from || p.startMillis >= untilMillis) continue
            val refusedTask = PeriodKinds.refusedTaskOf(p.kind)
            val refusedPeriod = PeriodKinds.refusedPeriodOf(p.kind)
            out +=
                when {
                    refusedTask != null -> {
                        val title = state.tasks[org.example.project.scheduler.model.TaskId(refusedTask)]?.title ?: continue
                        UserRules.Item(title, p.startMillis, p.endMillis, usersEdit = true, present = false)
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
     * something is wrong with the rules."* **What reasonable time is for an edit**: half a second — the edit is the user's
     * gesture, reduced where the frame waits (`StartupOnRealDbTest`'s edit budget is a second).
     */
    val EDIT_RULES_BUDGET: kotlin.time.Duration = kotlin.time.Duration.parse("500ms")

    /** How far ahead of the chip an edit's result is computed for R96: the day the rules' refusal looks at too. */
    const val EDIT_RULES_HORIZON_MILLIS: Long = 24L * 60 * 60 * 1000

    /**
     * R96: **whether the user's rules compute their result on [state]'s line within [within]** — the line as the break
     * machine reads it (the user's blocks and periods, the nights), over [EDIT_RULES_HORIZON_MILLIS] ahead of
     * [nowMillis]. True for an account with no rules of its own (the default rules are hand-written and bounded).
     */
    fun userRulesComputeInTime(
        state: SchedulerState,
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
        within: kotlin.time.Duration = EDIT_RULES_BUDGET,
    ): Boolean {
        if (state.userRules.isBlank()) return true
        val untilMillis = nowMillis + EDIT_RULES_HORIZON_MILLIS
        val panels = PanelRepeats.expand(statedPanels(state), nowMillis - USER_RULES_LOOKBACK_MILLIS, untilMillis, timeZone)
        val standing = panels.filterNot { (it.sleep && it.id.startsWith("sleep/")) || it.id.startsWith(BEFORE_BED_PANEL_ID_PREFIX) }
        val periods = restrictivePeriodsOf(standing, state.periodKindConfig) + projectedSleepPeriods(state, nowMillis, untilMillis, timeZone)
        val items = userRulesItems(state, panels, periods, nowMillis, untilMillis)
        return UserRules.computesWithin(state, items, nowMillis, untilMillis, DynamicPeriods.MODE_AT_SCREEN, within)
    }

    /**
     * `docs/scheduler/scheduler_requirements.md`: *"A set of rules that is impossible to satisfy is refused."* How far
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
            state, nowMillis, timeZone, liveRest = null, noScreenEvidence = emptyList(), horizonMillis = horizon,
            keepExistingUntilMillis = null, tpMode = DynamicPeriods.MODE_AT_SCREEN, repeatBeyondMillis = horizon,
            lineBranches = false, quantityMostSink = { out = it },
        )
        return out ?: quantities.map { it to it.servedMillis + (it.toMillis - maxOf(nowMillis, it.fromMillis)).coerceAtLeast(0L) }
    }

    /** How far ahead [quantityMost] builds the environment: two weeks; past it every instant counts. */
    const val QUANTITY_MOST_HORIZON_MILLIS: Long = 14L * 24 * 60 * 60 * 1000

    private fun fillScheduleUninstrumented(
        stateIn: SchedulerState,
        nowMillis: Long,
        timeZone: TimeZone,
        liveRest: LiveRest?,
        noScreenEvidence: List<TaskTimeRange>,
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
        searchBudget: SearchBudget = SearchBudget.NONE,
        extraSeeds: List<List<org.example.project.scheduler.model.RulePlacement>> = emptyList(),
        searchSink: ((SearchReport, Double?) -> Unit)? = null,
        repeatBeyondMillis: Long = nowMillis + SCHEDULE_HORIZON_MILLIS,
        frozenBreaks: FrozenScreenBreaks? = null,
        idleSink: ((List<TaskTimeRange>) -> Unit)? = null,
        noPast: Boolean = false,
        lineBranches: Boolean = true,
        /** The runs the last pass planned, for the user's rules to read ([UserRules]); empty on the first. */
        userRulesPlanned: List<TaskPanel> = emptyList(),
        /**
         * R43: the refusals ("no B") the user's rules required of the plans earlier passes made ([fillSchedule]), kept so
         * the passes settle; and where this fill's reading of the rules is handed.
         */
        userRulesHeld: List<RestrictivePeriod> = emptyList(),
        userRulesSink: ((UserRules.Outputs) -> Unit)? = null,
        /** Only how far each total of time can go ([quantityMost]): handed here, and the fill searches nothing. */
        quantityMostSink: ((List<Pair<PlanQuantity, Long>>) -> Unit)? = null,
    ): List<TaskPanel> {
        val horizon = maxOf(horizonMillis, nowMillis)
        // `docs/scheduler/scheduler_requirements.md`: the pre-placed tasks and restrictive periods can be in infinite patterns.
        // The fill sees every occurrence over what it reads — the frozen past as far back as the lags are replayed,
        // and past its horizon as far as it searches — and keeps in its answer only those around the line
        // ([keepsOccurrence]): the rest are derived again wherever they are asked for.
        val state =
            stateIn.copy(
                panels = PanelRepeats.expand(
                    stateIn.panels, nowMillis - SCHEDULE_PAST_LOOKBACK_CAP_MILLIS, horizon + REPEAT_SEARCH_MARGIN_MILLIS, timeZone,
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
                    // The line went through it at a screen: what it walked of a branch run is ordinary served past.
                    val headId = if (isLineBranch(panel)) "walked-" + panel.id else panel.id
                    elapsedHeadIds += headId
                    panel.copy(id = headId, endEpochMillis = nowMillis, auto = true)
                }

                // A period the user unpinned that the line stands in: its elapsed head is the frozen past.
                isUnpinnedUsersPeriod(panel) && panel.startEpochMillis < nowMillis && panel.endEpochMillis > nowMillis ->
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
        val envBeforeBedPanels = beforeBedPanels(state, nowMillis, searchEnd, timeZone)
        val beforeBedPanels = envBeforeBedPanels.filter { it.startEpochMillis < horizon }
        // User rule 2026-11-16: the rule state at `now` — each weight and minimum given as a formula read at the line.
        // User 2026-12-09 (replacing 2026-12-05's "ignored"): an incoherent goal is read at its version before, the others as they are
        // ([FormulaCoherence.read], where the goals are read) — every task is scheduled.
        val leaves = schedulableLeaves(state)
        val priorities = absoluteTaskPriorities(state, nowMillis)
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
        // sleep windows) reaching back one lookback behind the now-line, the live pause and what the devices
        // OBSERVED behind the line, and the pre-placed task blocks — a pre-placed task IS a task, so an hour of
        // it is not a rest and bars nothing. It is [dynamicPeriodBase]'s three parts, built out of the panels
        // this fill is keeping rather than out of `state.panels`.
        //
        // Bounded by THIS fill's [horizon], not by the fixed 168h default: a fill for a short horizon must
        // not project a week of breaks it will then carry in `panels`, and a DISPLAY fill for a far week
        // must project across it.
        // The ONE funnel ([breakEnvironment]) the calendar, the cue sweep and the banking ask too — so the breaks
        // this plan is built around are the breaks the calendar draws, however far out it looks.
        val breakEnv =
            breakEnvironment(
                state, nowMillis, searchEnd, timeZone, liveRest, noScreenEvidence, tpMode, frozenBreaks, planTasks,
            )
        val dynamicBase = breakEnv.periods
        val dynamicBlocks = breakEnv.blocks
        val envSidePanels =
            screenBreakPanels(
                screenBreaks = state.screenBreaks,
                nowMillis = nowMillis,
                horizonMillis = searchEnd,
                basePeriods = dynamicBase,
                mode = tpMode,
                frozen = frozenBreaks,
            )
        val sidePanels = envSidePanels.filter { it.startEpochMillis < horizon }
        // **mode 1**: **a period
        // the line is DRAGGING obstructs nothing** ([isDraggedScreenBreak]).
        //
        // Mode 1 says `t_p` may not be covered by one of the three, so a pose the line reached is pushed to
        // `(t_p, t_p + d]` and goes on being pushed at every position of the line — no instant of the
        // timeline is ever inside it. The requirements say what happens instead in as many words: the line
        // *"would continuously delay that period (while creating task panels in its passing)"*. Planning
        // around it as though it were a fixed block is planning around something that cannot happen, and it
        // broke both of those rules at once. The half-open form leaves exactly the single millisecond
        // `[t_p, t_p + 1)` free, so that was the whole of what the fill could place; every later re-plan
        // regenerated the pose at the NEW line and left the entire stretch the line had swept since the pose
        // fell due with no panel at all. The calendar then drew it as a derived "Inactivity" band while a
        // device was unlocked and tasks were free to run — a hole no score chose, reported on account 3 — and `d` of
        // the horizon went on a block that recedes.
        //
        // So the dragged instances are dropped from the environment the plan is built over. They are still
        // DRAWN, still cued and still re-anchor the recurrence bars (which is where they belong: the drag is
        // a statement about a break being OWED, not about the timeline being blocked); only [restrictions]
        // loses them, so the plan runs straight through and the passing line leaves task panels behind it. A
        // pose the user actually takes is a different object — a break the app CONDUCTED
        // (`RecordConductedBreak`), a pre-placed period nothing drags — so nothing is lost by refusing to
        // obstruct on one that never happened.
        //
        // **Neither away mode drags at all**, so neither has anything to drop here: the requirements state
        // modes 2 and 3 in one clause and the line is covered in both, which means the pose elapses under the
        // line and really happens. The filter is written as a mode-1 test rather than as "drop the dragged
        // ones" so it stays true if a later mode ever drags again.
        //
        // **The plan is built around the breaks of the PROBABLE path** ([breaksTheLineWillMeet], user rule 2026-12-01):
        // the breaks the calendar draws — a line at a screen expected away in every known no-screen period — so the big
        // scheduler's work goes to the path that is likely, not to a line held at a screen through every night.
        // [breaksTheLineWillMeet] over the same span, environment, mode and record: the breaks just drawn less the one the
        // line drags — read off them rather than predicted a second time (R86: the prediction was a quarter of a fill).
        val obstructingSidePanels = envSidePanels.filterNot(::isDraggedScreenBreak)
        // **modes 2 & 3**: *"$now line$ must be covered by
        // the period 'no on-screen task'"*, and its own consequence example — *"the gap between the end of the 15min
        // period and $now line$ is covered by a period 'no on-screen task', filled with tasks that have a non-zero
        // resilience to the kind 'no on-screen task', or no task if none have such resilience"*.
        //
        // The rules this fill returns are the answer for the line going on in the mode it is in NOW; the answer for
        // any other path of modes is the instant schedule's policy, laid at a flip
        // ([org.example.project.scheduler.state.SchedulerIntent.SwitchTpMode]). So in an away mode the whole continuation is covered, from the line on: the line is covered at
        // EVERY instant the mode holds, not only at the one this fill ran at. The cover was the zero-wide `[now, now]`
        // until 2026-09-27 — it chose the first run and nothing more, so once that run ended the line walked into the
        // on-screen task the plan had put after it, which the display clips and the bank refuses: an away stretch
        // left empty where a resilient task could have run, which no score chose.
        //
        // It is an **environment period, never a panel**: the calendar draws no synthetic "Away" band (one shipped
        // and was reverted, 2026-08-31).
        val awayCover =
            if (DynamicPeriods.lineIsCoveredAt(tpMode)) {
                RestrictivePeriod(nowMillis, maxOf(searchEnd, nowMillis), PeriodKinds.NO_SCREEN, "no screen", closedEnd = true)
            } else {
                null
            }
        if (leaves.isEmpty()) {
            return (kept + sidePanels + sleepPanels + beforeBedPanels).filter(::keepsOccurrence).sortedBy { it.startEpochMillis }
        }

        // --- the RESTRICTIVE PERIODS, past AND future:
        // the score measures the frozen past against them and reads a deprivation's influence on both sides of it.
        //
        // Every restriction on the timeline is one object — a start, an end and a KIND — and every task's behaviour
        // inside one is its own resilience to that kind ([Task.resilience]). A stretch nobody may run in is simply
        // not on the score's schedulable clock, which is what makes a break or a night suspend a run rather than
        // cut it (PRD §15/§17) without a rule of its own.
        // The user's periods as they stand once a mode-1 line has crossed them ([afterCrossings]).
        val periodPanels =
            afterCrossings(kept.filter { it.isRestrictivePeriod }, state.periodCrossings, state.periodKindConfig) +
                envSleepPanels + envBeforeBedPanels + obstructingSidePanels
        val periodOwn =
            periodPanels.flatMap { panel ->
                if (panel.screenBreak) screenBreakPeriods(panel)
                else
                    listOf(
                        RestrictivePeriod(
                            panel.startEpochMillis,
                            panel.endEpochMillis,
                            panel.restrictiveKind,
                            panel.title,
                            manual = isUserStated(panel),
                        ),
                    )
            }
        // The user's rules (`UserRules`): read on the line as this fill sees it, what they require joins the periods and
        // the pre-placed blocks — the generated script's, laid again at every plan, never stored.
        val userRuleOutputs =
            if (state.userRules.isBlank()) UserRules.Outputs()
            else UserRules.outputs(state, userRulesItems(state, kept + userRulesPlanned, periodOwn, nowMillis, searchEnd), nowMillis, searchEnd, tpMode)
        userRulesSink?.invoke(userRuleOutputs)
        val periodOwnAndRules = periodOwn + userRuleOutputs.periods + userRulesHeld
        val standingRestrictions =
            (
                periodOwnAndRules +
                    // The companions each period's kind carries, and — the layers' own definition — a
                    // computer-layer period overlapping a phone-layer one IS a no-screen period. Taken in the one
                    // place ([companionPeriods]).
                    companionPeriods(periodOwnAndRules, state.periodKindConfig)
                ).filter { it.kind.isNotEmpty() && it.endMillis > it.startMillis }
        // **mode 1**: the line is at a screen, so a
        // period saying nobody is does not cover it — it gives up everything from the line to its own end
        // ([retractedAtLineSpans] / [retractAtLine], where the whole rule and its reasons live). The plan is
        // searched over the retracted timeline so it can name which task holds and until when; only the
        // stretch the line has SWEPT is materialized ([retractedSpans] again, at the placements below), which
        // is what leaves the band ahead of the line exactly as it was.
        // A screen break is not retracted here: a 20s break covers a line at a screen inside it
        // ([BreakMachine.effectiveMode]), and a pose ahead is held at the line with a task under it by the mode-1 branch
        // ([lineBranchPanels]'s `poses`), never laid as a stretch of nobody.
        val breakSpans = mergeOccupied(obstructingSidePanels.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) })
        val retractedSpans =
            subtractRegions(retractedAtLineSpans(standingRestrictions, nowMillis, tpMode, state.periodKindConfig), breakSpans)
        val restrictions =
            retractAtLine(standingRestrictions, retractedSpans, nowMillis, state.periodKindConfig) +
                // The away modes' cover, from the line to the end of what is searched (above).
                listOfNotNull(awayCover)

        // --- where placement starts. An EXTENSION keeps the head already materialized: it is part of the
        // continuation the rules gave, so it is replayed as served time, never re-planned and never treated as a
        // pre-placed task (a pre-placed task deprives the others; the scheduler's own plan does not).
        val keptHead =
            if (keepExistingUntilMillis == null) emptyList()
            else kept.filter {
                it.auto && !it.pinned && !it.chore && it.taskId != null && it.id !in elapsedHeadIds && !isLineBranch(it) &&
                    it.endEpochMillis > nowMillis && it.startEpochMillis < keepExistingUntilMillis &&
                    it.startEpochMillis <= horizon && !it.isRestrictivePeriod
            }
        val startMillis = maxOf(nowMillis, keptHead.maxOfOrNull { it.endEpochMillis } ?: nowMillis).coerceAtMost(horizon)
        // *"the timeline is infinite
        // forward and backward"*. How far back is not a wall-time constant — it is four of the longest task window
        // `Theta`, measured on the schedulable clock, so a task rare enough to need a month of it gets one
        // ([ScheduleFill.pastLookbackMillis] holds the whole rule and its reasons).
        val scoreFrom = if (noPast) nowMillis else nowMillis - ScheduleFill.pastLookbackMillis(
            tasks = planTasks,
            periods = restrictions,
            nowMillis = nowMillis,
            windows = SCHEDULE_PAST_LOOKBACK_WINDOWS,
            floorMillis = SCHEDULE_PAST_LOOKBACK_FLOOR_MILLIS,
            capMillis = SCHEDULE_PAST_LOOKBACK_CAP_MILLIS,
        )

        // --- the pre-placed tasks: the user's pinned panels, past and future.
        val pinnedBlocks =
            kept.asSequence()
                .filter { isSchedulerFixed(it) && !it.chore && !it.isRestrictivePeriod }
                .filter { it.endEpochMillis > scoreFrom && it.startEpochMillis < searchEnd }
                .map { PlanBlock(it.taskId, it.startEpochMillis, it.endEpochMillis) }
                .plus(userRuleOutputs.blocks.asSequence())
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

        // PRD §7 "Switch task" and PRD §13 "start this task now" are the README's alternative schedule put to use:
        // the refused task may not be the first run, the requested one must be. Both are about the line itself, so
        // an extension (which starts past the kept head) carries neither.
        val refusedHere = if (noPast) null else liveForcedSwitchTask(state.forcedSwitch, pastBlocks, nowMillis)
        val forcedStartTask = if (noPast) null else liveForcedStartTask(state.forcedStart, pastBlocks, nowMillis)

        // --- the rule state: `R(now)` and, where a formula moves it over this fill, the timeline the fill walks
        // (every stretch is placed under the rule state
        // in force THERE; user rule 2026-11-16, the formulas of the instant).
        val timeline = if (ruleStateChangesWithin(state, nowMillis, searchEnd)) FormulaTimeline(state, ordered) else null
        val ruleState = timeline?.at(startMillis) ?: planTasks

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
                    blocks = pinnedBlocks,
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
                    minimumWeight = state.minimumTimeWeight,
                    // `goals: MinimumTimes ≫ PresenceRatios` and its like: criterion 2's tier.
                    minimumTierOffset = UserGoals.minimumTierOffset(state),
                    // User 2026-12-09: the totals of time of the user's rules, kept by the search itself.
                    quantities = TimeTotals.quantitiesOf(working, nowMillis),
                    instant = instant,
                )
        // Asked only how far the totals of time can go ([quantityMost]): the model the search builds, and no search.
        if (quantityMostSink != null) {
            quantityMostSink(fillInput.quantities.zip(ScheduleFill.quantityMost(fillInput)))
            return emptyList()
        }
        val filled = ScheduleFill.run(fillInput)
        cycleSink?.invoke(filled.cycle)
        // An extension keeps its head, and with it what the head left to nobody.
        idleSink?.invoke(
            state.plannedIdle.mapNotNull { r ->
                TaskTimeRange(maxOf(r.startEpochMillis, nowMillis), minOf(r.endEpochMillis, startMillis))
                    .takeIf { it.endEpochMillis > it.startEpochMillis }
            } + filled.idle,
        )
        searchSink?.invoke(filled.report, filled.cost)
        val placements = filled.placements

        var idCounter = 0
        fun nextAutoId(): String {
            while ("auto/$idCounter" in keptIds) idCounter++
            return "auto/${idCounter++}"
        }
        // The rules DO run across a retracted period ([retractedAtLineSpans]): the fill runs at a rule change and not
        // on time passing (CLAUDE.md), so between two fills the line must find its task in the rules already
        // returned — or the calendar would draw the §17 carve's hole as a growing Inactivity band. They are laid
        // line-bound (just below), never as a panel inside the period that a display cut then hides.
        // where a "no screen" period gives way to a line still at a screen
        // ([retractedSpans], the line onward), the rules hold the task AT THE LINE — *"if $now line$ mode = 1, then …
        // task B at $now line$"*. Those stretches of a run are laid as held at the line ([TaskPanel.heldAtLine]): their
        // extent is the line's, so nothing is laid inside a period still ahead, and the line reads its task off the
        // rules when it gets there.
        val atTheLine = retractedSpans.mapNotNull { span ->
            TaskTimeRange(maxOf(span.startEpochMillis, nowMillis), span.endEpochMillis)
                .takeIf { it.endEpochMillis > it.startEpochMillis }
        }
        // The same for a break ahead of the line (§ *screen breaks*): at a screen the line drags it and is on a task
        // meanwhile, so the run the rules name under it — for a task the break refuses — holds at the line too, and no
        // task is laid under a break. (Where the line carries the break on past this, [atLine] reads it.)
        val breaksAhead = sidePanels.filter { it.screenBreak && it.endEpochMillis > nowMillis }
        val underBreaks = HashMap<TaskId, List<TaskTimeRange>>()
        // What the breaks ahead refuse a task is a function of which of their kinds it refuses ([breakRefusedRanges]):
        // read once per such set, not once per task (R86: a tenth of an instant fill on a 336-task account).
        val breakKindsAhead by lazy { breaksAhead.flatMap(::screenBreakPeriods).map { it.kind }.distinct() }
        val underBreaksByRefusal = HashMap<List<Boolean>, List<TaskTimeRange>>()
        fun heldAtTheLine(taskId: TaskId): List<TaskTimeRange> =
            if (breaksAhead.isEmpty()) atTheLine
            else underBreaks.getOrPut(taskId) {
                val task = working.tasks[taskId]
                underBreaksByRefusal.getOrPut(breakKindsAhead.map { task == null || task.resilienceFor(it) <= 0.0 }) {
                    mergeOccupied(
                        atTheLine + breaksAhead.flatMap { band ->
                            breakRefusedRanges(band, task).mapNotNull { r ->
                                TaskTimeRange(maxOf(r.startEpochMillis, nowMillis), r.endEpochMillis)
                                    .takeIf { it.endEpochMillis > it.startEpochMillis }
                            }
                        },
                    )
                }
            }
        val generated =
            placements.map { p ->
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
                    val id = b.taskId ?: return@mapNotNull null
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
                        heldAtLine = clipSorted(heldAtTheLine(id), a, b.endMillis, sorted = breaksAhead.isNotEmpty()),
                    )
                }
        // User rule 2026-11-06 (*"when the now line reaches a Sleep period while in mode 1, it gets eaten by the now line
        // … the now line must be on a task, which gets printed in the past of the timeline as the now line moves
        // forward"*): **the mode-1 branch over every no-screen carrier ahead** — a night, the hour before bed, any kind
        // that carries "no screen". The plan keeps planning around it (the user is expected to go to bed: the shares
        // and the morning are built that way), but the rules are parameterized by the line AND its mode, so they must
        // also say which task the line is on if it gets there still at a screen. Found here, now, by the same search
        // run from the carrier's start with the carrier given up to the line ([retractedAtLineSpans]' rule, as it reads
        // once the line is in it), the plan before it as its past; laid held at the line ([isLineBranch]) where the
        // plan left nobody. Without it the line walked into the night at a screen with no run, nothing re-plans on time
        // passing, and the stretch stood empty behind it as Inactivity (account 3, 2026-11-06, 00:07 → 02:29).
        val branchPanels =
            if (tpMode != DynamicPeriods.MODE_AT_SCREEN || !lineBranches) {
                emptyList()
            } else {
                lineBranchPanels(
                    standingRestrictions = standingRestrictions,
                    breakSpans = breakSpans,
                    // (the one the line is in too: a line back at a screen in it holds the rest at the line, 2026-12-05)
                    poses = obstructingSidePanels.filter { isPose(it) && it.endEpochMillis > nowMillis },
                    config = state.periodKindConfig,
                    nowMillis = nowMillis,
                    fromMillis = startMillis,
                    horizon = horizon,
                    taken = generated.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) } +
                        pinnedBlocks.map { TaskTimeRange(it.startMillis, it.endMillis) } +
                        kept.filter(::isLineBranch).map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) },
                    planBefore = history + placements.map { PlanBlock(it.taskId, it.startMillis, it.endMillis) },
                    scoreFrom = scoreFrom,
                    ruleStateAt = { at -> timeline?.at(at) ?: planTasks },
                    timeline = timeline,
                    pinnedBlocks = pinnedBlocks,
                    minimumWeight = state.minimumTimeWeight,
                    // `goals: MinimumTimes ≫ PresenceRatios` and its like: criterion 2's tier.
                    minimumTierOffset = UserGoals.minimumTierOffset(state),
                    // User 2026-12-09: the totals of time of the user's rules, kept by the search itself.
                    quantities = TimeTotals.quantitiesOf(working, nowMillis),
                    usedIds = keptIds,
                    titleOf = { id -> working.tasks[id]?.title.orEmpty() },
                    // R86 (the instantaneous scheduler repairs the script in force): an instant fill asked to repair repairs
                    // the branch's runs too, as the plan's own — replayed from the past it cost 110–130 ms on account 3,
                    // most of an edit's instant script (2026-12-11). Not a follower laying the leader's runs: it plans
                    // them as the leader does.
                    previousBranch =
                        if (adoptedPlacements == null || !instant) null
                        else stateIn.panels.filter { isLineBranch(it) && it.taskId != null && it.endEpochMillis > nowMillis }
                            .map { org.example.project.scheduler.model.RulePlacement(it.taskId!!, it.startEpochMillis, it.endEpochMillis, it.alternativeTaskId, it.alternativeSpans) },
                )
            }
        // PRD §9: two consecutive auto panels of the same task merge into one block. Screen-break and sleep
        // panels are added as-is (they split the run, so adjacent same-task pieces don't touch and stay apart).
        return (
            kept.filterNot { it.id in elapsedHeadIds } + sidePanels + sleepPanels + beforeBedPanels +
                mergeSameTaskPanels(kept.filter { it.id in elapsedHeadIds } + generated) + branchPanels
            ).filter(::keepsOccurrence).sortedBy { it.startEpochMillis }
    }

    /**
     * The mode-1 branch's runs ([isLineBranch]) over every no-screen carrier not over at [nowMillis] (the one the line is
     * in too, from the line: it stands ahead of the line, 2026-12-11), from
     * [fromMillis] to [horizon] — see the call in [fillScheduleUninstrumented]. Each carrier span (adjacent carriers
     * as one: the hour before bed runs into the night) is searched from its start, the carrier given up there as it
     * is to a mode-1 line inside it and the rest of the timeline as the plan has it, with [planBefore] (the frozen
     * past and the plan's own runs) as its past. Only the step-bounded passes: it is an answer held in reserve, and
     * a fill must not cost a search per night. Its runs are laid only where [taken] leaves the span to nobody — a
     * task resilient to the night keeps its own run — each held at the line over all of it.
     */
    private fun lineBranchPanels(
        standingRestrictions: List<RestrictivePeriod>,
        /** The screen breaks' spans: nothing of a 20s break is given up ([fillScheduleUninstrumented]). */
        breakSpans: List<TaskTimeRange>,
        /**
         * The poses (5min and 15min breaks) ahead of the line on the plan's path: each is a no-screen carrier like a night —
         * a line still at a screen when it falls due holds it at the line ([BreakMachine.Event.Owed]) and must be on a task
         * there (`minimize "inactivity"`), so the branch names it now.
         */
        poses: List<TaskPanel> = emptyList(),
        config: PeriodKindConfig,
        nowMillis: Long,
        fromMillis: Long,
        horizon: Long,
        taken: List<TaskTimeRange>,
        planBefore: List<PlanBlock>,
        scoreFrom: Long,
        ruleStateAt: (Long) -> List<PlanTask>,
        timeline: ScheduleFill.RuleStates?,
        pinnedBlocks: List<PlanBlock>,
        minimumWeight: Double,
        quantities: List<PlanQuantity>,
        minimumTierOffset: Int,
        usedIds: Set<String>,
        titleOf: (TaskId) -> String,
        /**
         * The branch's runs the line was shown, when the fill repairs the script in force (R86): each carrier span then
         * repairs those over it ([InstantSchedule.repair]) instead of planning from its past. Null: planned.
         */
        previousBranch: List<org.example.project.scheduler.model.RulePlacement>? = null,
    ): List<TaskPanel> {
        val poseSpans = mergeOccupied(poses.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) })
        // What a line at a screen never gives up: the 20s breaks (*"not on computer" … if a 20s break is at the chip*).
        val lookAwaySpans = subtractRegions(breakSpans, poseSpans)
        val posePeriods = poses.flatMap(::screenBreakPeriods).toHashSet()
        val carriers =
            subtractRegions(
                mergeOccupied(
                    standingRestrictions
                        .filter {
                            it.kind != PeriodKinds.NO_SCREEN && config.isOrImpliesNoScreen(it.kind) && it.endMillis > nowMillis &&
                                (it !in posePeriods)
                        }
                        .map { TaskTimeRange(it.startMillis, it.endMillis) } + poseSpans,
                ).mapNotNull { r ->
                    TaskTimeRange(maxOf(r.startEpochMillis, fromMillis), minOf(r.endEpochMillis, horizon))
                        .takeIf { it.endEpochMillis > it.startEpochMillis }
                },
                lookAwaySpans,
            )
        if (carriers.isEmpty()) return emptyList()
        val takenMerged = mergeOccupied(taken)
        val out = ArrayList<TaskPanel>()
        var counter = 0
        for (span in carriers) {
            val free = subtractRegions(listOf(span), takenMerged)
            if (free.isEmpty()) continue
            val from = span.startEpochMillis
            // The timeline as a mode-1 line inside this span reads it: the span given up, the "no screen" periods ahead
            // of it too, every other carrier as it stands.
            val givenUp = subtractRegions(mergeOccupied(retractedAtLineSpans(standingRestrictions, from, DynamicPeriods.MODE_AT_SCREEN, config) + span), lookAwaySpans)
            // A pose in the span is held at the line, all of it (a 5min break's closed first minute included).
            val periods =
                retractAtLine(
                    standingRestrictions.filterNot { it in posePeriods && it.startMillis < span.endEpochMillis && it.endMillis > span.startEpochMillis },
                    givenUp,
                    span.endEpochMillis - 1,
                    config,
                    carriersGiveUpAll = true,
                )
            val branchTasks = ruleStateAt(from)
            // How far back the branch reads its past is the fill's own rule ([ScheduleFill.pastLookbackMillis]) taken
            // at the branch's start, never the line's `scoreFrom`: read from the line, every night re-replayed the whole
            // plan before it, so a fill cost O(nights × distance) — a two-year calendar view took 140 s (2026-11-12).
            val branchFrom =
                maxOf(
                    scoreFrom,
                    from - ScheduleFill.pastLookbackMillis(
                        tasks = branchTasks,
                        periods = periods,
                        nowMillis = from,
                        windows = SCHEDULE_PAST_LOOKBACK_WINDOWS,
                        floorMillis = SCHEDULE_PAST_LOOKBACK_FLOOR_MILLIS,
                        capMillis = SCHEDULE_PAST_LOOKBACK_CAP_MILLIS,
                    ),
                )
            val history =
                planBefore.mapNotNull { b ->
                    if (b.endMillis <= branchFrom || b.startMillis >= from) return@mapNotNull null
                    PlanBlock(b.taskId, b.startMillis, minOf(b.endMillis, from)).takeIf { it.endMillis > it.startMillis }
                }
            val branch =
                ScheduleFill.run(
                    ScheduleFill.Input(
                        startMillis = from,
                        horizonMillis = span.endEpochMillis,
                        lookbackMillis = from - branchFrom,
                        ruleState = branchTasks,
                        periods = periods,
                        blocks = pinnedBlocks,
                        history = history,
                        searchUntilMillis = span.endEpochMillis,
                        budget = SearchBudget.NONE,
                        ruleStates = timeline,
                        minimumWeight = minimumWeight,
                        quantities = quantities,
                        minimumTierOffset = minimumTierOffset,
                        // User rule 2026-11-18: the answer for a path the plan was not made for is the instant
                        // schedule's policy — the same one a mode flip lays (`SchedulerReducer.reduceSwitchTpMode`).
                        instant = true,
                        adopted = previousBranch?.filter { it.endMillis > from && it.startMillis < span.endEpochMillis },
                    ),
                )
            for (p in branch.placements) {
                for (piece in free) {
                    val start = maxOf(p.startMillis, piece.startEpochMillis)
                    val end = minOf(p.endMillis, piece.endEpochMillis)
                    if (end <= start) continue
                    var id: String
                    do { id = LINE_BRANCH_ID_PREFIX + counter++ } while (id in usedIds)
                    out +=
                        TaskPanel(
                            id = id,
                            taskId = p.taskId,
                            title = titleOf(p.taskId),
                            startEpochMillis = start,
                            endEpochMillis = end,
                            pinned = false,
                            auto = true,
                            alternativeTaskId = p.alternative,
                            alternativeSpans = p.alternativeSpans,
                            heldAtLine = listOf(TaskTimeRange(start, end)),
                        )
                }
            }
        }
        return out
    }

    /**
     * `side-dev/README.md` § *Alternative Schedules* **at the now-line**: *"the task that must be scheduled if
     * the task scheduled by the scheduler can't be scheduled now"*, read out of the rules the fill returned.
     *
     * `side-dev/scheduler.py`'s `Scheduler.alternative_at`, over the panel list this app's scheduler answers
     * with. The line in mode 1 sits at the very edge of the period it is dragging, so the instant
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
     * PRD §9 / CLAUDE.md trigger rule: **everything the plan is a function of, except `now`.**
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
     * - the **records**, which the schedule-advance banks continuously as auto panels elapse (CLAUDE.md's
     *   reconstructibility rule puts them on the derived side). A record edit that IS user-authored
     *   (`RemoveRecordPeriod`, work hidden under a period) counts itself in [SchedulerState.recordRewrites], which
     *   the engine watches beside this signature — it is never planned for inside its reducer.
     *
     * The weights' and minimums' **formulas** are in it with the tree (user rule 2026-11-16): the plan is NOT a function
     * of `now` through them, every stretch being placed under the rule state in force there (`ScheduleFill.run`), so
     * time passing never re-plans.
     *
     * **It is PERSISTED** ([SchedulerState.planBasis]) and compared across launches ([planHoldsAtLaunch]), so it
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
            // A period the user unpinned is the plan's to remove (`calendar_requirements.md`): the plan is made again.
            if (panel.periodUnpinned) result = 31 * result + 7
            // Its pattern: a period or a block that starts or stops recurring restricts the plan differently.
            result = 31 * result + (panel.repeat?.hashCode() ?: 0)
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
        return result
    }

    /**
     * `docs/invariants/scheduler.md` § *When the plan is recomputed*: **a restart is not a rule change.** True when
     * the plan [state] was loaded with was made for the rules [state] holds now ([SchedulerState.planBasis]), so the
     * launch keeps it and only extends it; false when no plan was made, when the rules moved after the last re-plan
     * (an edit the app closed inside the debounce of, a rule an older build or a pull changed). A task-tree
     * transition the line crossed while the app was closed is no reason: the plan was made under the rule state in
     * force at every instant of it (`ScheduleFill.run`), so it holds. A plan a flip LAID ([org.example.project.scheduler.state.PlanBasis.bigRunOwed]) is
     * not kept either: the big scheduler still owes it a run, and the wait the flip armed did not outlive the process.
     */
    @Suppress("UNUSED_PARAMETER")
    fun planHoldsAtLaunch(state: SchedulerState, nowMillis: Long): Boolean {
        val basis = state.planBasis ?: return false
        if (basis.bigRunOwed) return false
        return basis.signature == schedulingSignature(state)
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
            // belongs in the signature (CLAUDE.md: anything new that wants to re-plan belongs here).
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
        val populated = list.cellIds.filter { isPopulatedCell(state, it) }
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
     * The tasks of the cells [cellId] hangs under — PRD §1 *Constraint 2*'s "ancestor cells", and the set
     * the assign / move collision rules are read against.
     *
     * **The root cell is not one of them.** It stands for the whole tree rather than being a parent inside
     * it, so its sub-tree IS the tree: counting it would make every task an ancestor of every cell, and
     * `assignCollisionScope` would read that as "everything collides" — no task could be assigned to any
     * cell any more. The walk therefore stops at the first non-selectable parent, which is exactly where it
     * used to stop when the top list had no parent cell at all.
     */
    fun ancestorTaskIds(state: SchedulerState, cellId: CellId): Set<TaskId> {
        val ancestors = mutableSetOf<TaskId>()
        var listId = state.cells[cellId]?.parentListId ?: return ancestors
        while (true) {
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
        // Constraint 2: a candidate whose own sub-tree holds one of the cell's ancestors would become its
        // own descendant — the infinite mirrored cycle. Read against the ancestor PATH ([assignCollisionScope]),
        // which is the same question [canMoveTaskIntoList] asks of a drop.
        val collisionScope = assignCollisionScope(state, cellId)
        if (structuralSubtreeTaskIds(state, taskId, excludeCellId = cellId).any { it in collisionScope }) {
            return false
        }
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
     * PRD §4 *Filtering* — "impossible IDs (already in the same list, or in the cell's ancestor path) are
     * hidden": tasks already in the cell's list ("sub-list") and tasks whose own sub-tree holds one of the
     * cell's ancestors (see [assignCollisionScope]) are dropped; sorts by path length, path label, child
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
        val collisionScope = assignCollisionScope(state, cellId)
        return matchingUserTaskIds(state, text, paths, excludeTaskId).filter { candidate ->
            candidate !in siblings &&
                structuralSubtreeTaskIds(state, candidate, excludeCellId = cellId).none { it in collisionScope }
        }
    }

    /**
     * Every task [cellId] may take, whatever its title: [canAssignTaskId] over the account, the sub-list and the ancestor
     * path read once — what the cell's Edit Mode pop-up lists ([org.example.project.ui.CellEditPopupLayer]). The sub-tree
     * walks are per task, so it is asked once a session, never per keystroke.
     */
    fun assignableTaskIds(state: SchedulerState, cellId: CellId): Set<TaskId> {
        if (!isSelectableCell(state, cellId)) return emptySet()
        val siblings = siblingTaskIds(state, cellId)
        val collisionScope = assignCollisionScope(state, cellId)
        return state.tasks.keys.filterTo(HashSet()) { candidate ->
            !isRootTask(candidate) && candidate !in siblings &&
                structuralSubtreeTaskIds(state, candidate, excludeCellId = cellId).none { it in collisionScope }
        }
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
                    state.panels.mapNotNull { it.taskId } +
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
            if (remainingDepth <= 1) emptyList()
            else childList?.cellIds.orEmpty()
                .filter { isPopulated(state, it) }
                .mapNotNull { copiedSubtree(state, it, remainingDepth - 1, options) }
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
