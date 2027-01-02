package org.example.project.scheduler.state

import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.CellListId
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskTreeId
import org.example.project.scheduler.model.TaskTimeRange

/** PRD §8 extend/shorten: which edge of a calendar block the user grabbed. */
enum class CalendarEdge { Start, End }

enum class SelectionNavigate {
    /** Up / Left — previous visible selectable cell. */
    Previous,
    /** Down / Right — next visible selectable cell. */
    Next,
    /**
     * Left (user rule 2026-11-24) — the row whose expansion shows this one, its direct parent
     * ([org.example.project.scheduler.domain.SchedulerDomain.parentRowOccurrence]); [Previous] for a row no expansion shows.
     */
    Parent,
}

enum class EditExitNavigation {
    /** Enter — commit and move selection down one visible cell. */
    Down,
    /** Shift+Enter / Shift+Tab — commit and move selection up one visible cell. */
    Up,
    /** Tab — expand sublist and move selection to the first child. */
    TabToChild,
    /** Commit and exit edit mode, leaving the selection on the edited cell. */
    Stay,
}

sealed interface SchedulerIntent {
    data class ClickCell(
        val cellId: CellId,
        val ctrl: Boolean,
        val shift: Boolean,
        val visibleOrder: List<CellId>,
        /** Expanded parent occurrence for this row (mirrored subtree path). */
        val renderVia: CellId? = null,
        /** Double-click on a non-movable cell clears multi-selection (PRD §3). */
        val forceClearMulti: Boolean = false,
    ) : SchedulerIntent

    data class DragSelectCells(
        val anchorCellId: CellId,
        val hoverCellId: CellId,
        val visibleOrder: List<CellId>,
        val renderVia: CellId? = null,
    ) : SchedulerIntent

    data class MoveSelectedCells(
        val targetCellId: CellId,
        val insertBefore: Boolean,
    ) : SchedulerIntent

    data object EmptySelectedCells : SchedulerIntent

    /**
     * [EmptySelectedCells] on [cells] alone, whatever is selected: "remove from this list" in the menu of a row that is not
     * among the selected ones (docs/general/window_row.md § *Row selection*: a right-click selects nothing).
     */
    data class EmptyCells(val cells: Set<CellId>, /** The row they are drawn under. */ val renderVia: CellId? = null) : SchedulerIntent

    /**
     * User rule 2026-12-01 (*"deleted would mean the user removed the id of the task from anywhere in the db … completely
     * wiping it out should need some navigations in a tree of rows"*): **[taskIds] wiped out of the account** — every
     * cell holding them, their blocks and recorded time, their links, presses and md associations, and the references
     * other tasks hold to them. What stood under them stays, taken out of the tree with them. One History Unit: Ctrl+Z
     * brings everything back. Reached from a task's actions alone (Copy, create & delete › Delete).
     */
    data class WipeTasks(val taskIds: List<org.example.project.scheduler.model.TaskId>) : SchedulerIntent

    data class ExitEdit(val navigation: EditExitNavigation) : SchedulerIntent

    data class ToggleExpand(val cellId: CellId) : SchedulerIntent

    /**
     * The row menu's **"add a sub-task"** (user 2026-11-28, a new user's first look for it is the right-click): [cellId]
     * opened ([ToggleExpand]'s own reduction, the default sub-tree it owes paid) and its sub-list's trailing empty row in
     * Edit Mode ([BeginEdit]) — the arrow then a click on that row, as one gesture. A no-op where the task has no sub-list.
     */
    data class AddSubTask(val cellId: CellId) : SchedulerIntent

    /**
     * The row menu's "collapse" (user 2026-11-26): the [keepLevels] first levels from [cellId] left as they are ([cellId]
     * itself is 0, its children 1), every open cell from there down closed — 0: [cellId] and all under it, 1: [cellId]
     * stays open on its children, which close. Recorded as one expansion-set delta.
     */
    data class CollapseSubtrees(val cellId: CellId, val keepLevels: Int = 1) : SchedulerIntent

    data class SetCellTitle(
        val cellId: CellId,
        val title: String,
    ) : SchedulerIntent

    data class AssignTaskId(
        val cellId: CellId,
        val taskId: TaskId,
    ) : SchedulerIntent

    /**
     * PRD §7 *Search*, a "creation" row (user spec 2026-09-26): a new task titled [title] at the bottom of the live
     * tree's top level — the root list's placeholder named, exactly as typing into it does. One tree History Unit.
     * A no-op while a cell is in Edit Mode, or for a blank title.
     */
    data class CreateTask(val title: String) : SchedulerIntent

    /**
     * PRD §9 / §7 *Search* (user rule 2026-10-03): a new task titled [title] with **no path** — in no task tree, made
     * from the Search window's "New" to be given a set of tasks ([SetTaskFulfilment]). One tree History Unit. Nothing
     * keeps it until its set holds a task that is kept (`SchedulerDomain.purgeOrphanTasks`), so the next purge drops a
     * task left without one. A no-op for a blank title.
     */
    data class CreatePathlessTask(val title: String) : SchedulerIntent

    /**
     * PRD §9 (user rule 2026-10-03): set [target]'s fraction in [taskId]'s set of tasks ([Task.fulfilment]) to
     * [fraction], in `(0, 1]` — or take [target] out of it with `null` (or 0). One tree History Unit; a task never
     * fulfils itself, and nothing changed is nothing recorded. A pathless task whose set no longer reaches a kept task
     * is purged with it.
     */
    data class SetTaskFulfilment(val taskId: TaskId, val target: TaskId, val fraction: Double?) : SchedulerIntent

    /**
     * PRD §13 the task edit window's **Paths**: put [taskId] at the bottom of [parentTaskId]'s list as well (null =
     * the top level) — a mirror, under the tree's own assignment rule
     * ([org.example.project.scheduler.domain.TaskPathsDomain.canAddUnder]). One tree History Unit; a no-op when the
     * rule refuses it or a cell is in Edit Mode.
     */
    data class AddTaskPath(val taskId: TaskId, val parentTaskId: TaskId?) : SchedulerIntent

    /**
     * PRD §13 the task edit window's **Paths**: take the task out of the list [cellId] is in — that cell only; the
     * task, its title and its sub-tree stay. Refused for the task's LAST place in the live tree (deleting a task is
     * the tree's blank title, not this). One History Unit.
     */
    data class RemoveTaskPath(val cellId: CellId) : SchedulerIntent

    /** PRD §5: set a cell's value in a weight column (clamped to ≥ 0); recorded as a content delta. */
    data class SetPriorityWeight(
        val cellId: CellId,
        val column: Int,
        val value: Double,
    ) : SchedulerIntent

    /**
     * PRD §5: **what task an optional row of this sub-list's priority-weight table names** — the row's whole
     * identity, in one intent, exactly as a cell of the tree has one ([SetCellTitle] / [AssignTaskId]).
     *
     * The three gestures the table's rows offer are the three shapes of this one question, so each is one
     * history unit and none of them can be half-done:
     *
     * - [replacing] `null`, [taskId] set — the **add row** names a task: a new optional row, seeded at zero
     *   in every column.
     * - [replacing] set, [taskId] set — an existing row is **re-pointed** at another task, its own value
     *   going with the row it replaces (a row is a reading of a sub-tree, not a number the user typed).
     * - [replacing] set, [taskId] `null` — the row is **removed**. PRD §4's rule read here: emptying a row's
     *   title is what deletes it, the same gesture as emptying a cell of the tree.
     *
     * [taskId] must have a live occurrence chain under the list's own parent task
     * ([RelativePriorityDomain.optionalTaskPath]) — the row states its share of *that* sub-tree, so a task
     * sitting nowhere under it states nothing. [SchedulerDomain.eligibleWeightTableTaskIds] is the same
     * predicate asked of the menu, so a refused pick is never offered.
     */
    data class SetPriorityWeightTableRow(
        val listId: CellListId,
        /** The task the row names today, or null when this is the table's trailing **add** row. */
        val replacing: TaskId? = null,
        /** The task the row is to name, or null to remove the row. */
        val taskId: TaskId? = null,
    ) : SchedulerIntent

    /** PRD §5: scale one column of an optional task row's path weights by [factor]. */
    data class SetOptionalTaskPathWeight(
        val listId: CellListId,
        val taskId: TaskId,
        val column: Int,
        val factor: Double,
        val pinnedCells: Set<CellId> = emptySet(),
    ) : SchedulerIntent

    /**
     * PRD §5 the relative-priority window: set [taskId]'s priority **relative to** [relativeTo] to [value]
     * (a fraction in `[0,1]`). Every cell of every occurrence chain has its percentage scaled by one common
     * factor to get there, except the cells pinned for this (task, ancestor) pair. Recorded as one content
     * delta, like any other weight edit — however many cells it had to move.
     */
    data class SetRelativePriority(
        val taskId: TaskId,
        val relativeTo: TaskId,
        val value: Double,
    ) : SchedulerIntent

    /** `docs/general/directed graph.md`: the priority of [taskId] relative to [relativeTo], a task it is under by its categories ([SetRelativePriority]), stated no more. */
    data class ClearCategoryPriority(val taskId: TaskId, val relativeTo: TaskId) : SchedulerIntent

    /**
     * PRD §5 the relative-priority window: pin/unpin [cellId] for the (task, ancestor) pair, so its
     * percentage holds while the relative priority is retargeted. One History Unit since 2026-11-01, though it changes no priority).
     */
    data class ToggleRelativePriorityPin(
        val taskId: TaskId,
        val relativeTo: TaskId,
        val cellId: CellId,
    ) : SchedulerIntent

    /**
     * PRD §5 the **priority-weight window**: pin/unpin one input of [listId]'s weight table — the weight of
     * [cellId] in column [column], or that column's own header when [cellId] is null. A pin holds what the
     * input says while an optional-row edit scales the path around it, and is kept for the account (it
     * outlives the window it was set in and reaches the other devices).
     *
     * One History Unit, like the relative-priority pin above. on its own.
     */
    data class TogglePriorityWeightPin(
        val listId: CellListId,
        val cellId: CellId?,
        val column: Int,
    ) : SchedulerIntent

    /** PRD §5 the relative-priority window: drop every pin of this (task, ancestor) pair. */
    data class ClearRelativePriorityPins(
        val taskId: TaskId,
        val relativeTo: TaskId,
    ) : SchedulerIntent

    /**
     * PRD §5 the **task relations** window: record that the relative-priority window has been open on this
     * (task, target) pair, and whether it left the percentage [changed].
     *
     * Raised by that window itself — once when it settles on a pair, and again on every keystroke of the
     * percentage field, because the field commits every keystroke and the user's rule is about where the
     * number *ends up*: typing a value and putting it back leaves the pair exactly as untouched as never
     * having typed at all. So [changed] is the verdict of this window session against the value the pair
     * read when the window settled on it, not "an edit happened".
     *
     * Not undoable — it records no priority change, only that the user looked (the same reason a pin is not).
     */
    data class RecordTaskRelation(
        val taskId: TaskId,
        val relativeTo: TaskId,
        val changed: Boolean,
    ) : SchedulerIntent

    /**
     * PRD §5 the task-relations window: file this pair in **section 1** — the list the user curates by hand.
     * Offered on every row that is not there already; it also lifts a [DropTaskRelation]. Not undoable.
     */
    data class KeepTaskRelation(
        val taskId: TaskId,
        val relativeTo: TaskId,
    ) : SchedulerIntent

    /**
     * PRD §5 the task-relations window: section 1's own button — strike this pair off the list entirely,
     * whichever section would otherwise hold it. Touching the pair again from the relative-priority window
     * brings it back.
     *
     * **It also removes the priority-weight-table row the pair was made of**, where that is how it got onto
     * the list: an **optional row** of the target sub-list's table *is* the relation, so striking the pair
     * off has to take the row with it — otherwise the user's own table goes on asserting a pair they have
     * just said is not theirs, and there would be no gesture anywhere that takes a row back out of a table.
     *
     * So this is the one relations intent that is **partly undoable**: the mark is not a history unit (it
     * changes no priority, like a pin), and the row's removal is one — a tree change, the exact inverse of
     * [SetPriorityWeightTableRow], which is a unit for the same reason. A pair with no such row commits
     * nothing at all.
     */
    data class DropTaskRelation(
        val taskId: TaskId,
        val relativeTo: TaskId,
    ) : SchedulerIntent

    /** PRD §5: set the nominal header weight of a sub-list's priority column (clamped to ≥ 0). */
    data class SetPriorityColumnWeight(
        val listId: CellListId,
        val column: Int,
        val weight: Double,
    ) : SchedulerIntent

    /**
     * PRD §5 the weight table's **default row**: set what a task arriving in [listId]'s table is given in
     * [column] (clamped to ≥ 0, like any other weight field).
     *
     * A statement about *future* rows, so it moves no share and re-plans nothing
     * ([org.example.project.scheduler.domain.SchedulerDomain.schedulingSignature] never reads it) — but it
     * is a fact about the account the user authored, so it is one content delta like every other edit this
     * table makes, and Ctrl+Z walks it back.
     */
    data class SetPriorityDefaultWeight(
        val listId: CellListId,
        val column: Int,
        val weight: Double,
    ) : SchedulerIntent

    /** PRD §5: insert a new priority weight column at [index] (default appends to the end). */
    data class AddPriorityColumn(
        val listId: CellListId,
        val index: Int = Int.MAX_VALUE,
    ) : SchedulerIntent

    /** PRD §5: reset a column (header + every cell) to its default value ("Reset to default"). */
    data class ResetPriorityColumn(
        val listId: CellListId,
        val column: Int,
    ) : SchedulerIntent

    /** PRD §5: delete a priority weight column from a sub-list ("Delete column"). */
    data class DeletePriorityColumn(
        val listId: CellListId,
        val column: Int,
    ) : SchedulerIntent

    /**
     * PRD §5 the priority-weight window's **Cancel**: put the sub-list's weight table back to what it was
     * when the window opened — [weightColumns] for the headers, [cellWeights] for each listed cell's row,
     * and [defaultWeights] for the default row under them. A cell that has since left the sub-list keeps
     * whatever its own table gave it.
     *
     * Recorded as one ordinary content delta, like any other weight edit, which is exactly what makes
     * Ctrl+Z undo the cancel itself.
     */
    data class RestorePriorityWeights(
        val listId: CellListId,
        val weightColumns: List<Double>,
        val cellWeights: Map<CellId, List<Double>>,
        val defaultWeights: List<Double> = listOf(1.0),
    ) : SchedulerIntent

    /** PRD §5: reorder a priority column by dragging it to a new position. */
    data class MovePriorityColumn(
        val listId: CellListId,
        val from: Int,
        val to: Int,
    ) : SchedulerIntent

    /** PRD §10: set a task's minimum time in minutes (clamped to ≥ 0); recorded as a content delta. */
    data class SetTaskMinimumTime(
        val taskId: TaskId,
        val minutes: Int,
    ) : SchedulerIntent

    /**
     * PRD §7 *Search*, the added elements' actions: [SetTaskMinimumTime] over every task of [taskIds] — one
     * gesture, so **one** Undo/Redo unit ([SetPeriodResilience]'s rule). Tasks already at the value contribute
     * nothing, and a call that moves nobody records no unit.
     */
    data class SetTasksMinimumTime(
        val taskIds: List<TaskId>,
        val minutes: Int,
    ) : SchedulerIntent

    /**
     * PRD §7 *Search*, the added elements' **Duplicate** (user rule 2026-10-01): each task of [taskIds] copied as a NEW
     * task titled `"<title> copy"`, put in the list its first occurrence is in (the top level for a task no cell holds),
     * carrying the original's minimum time, schedule unit, text, resilience and categories — not its sub-tree, its
     * records or its place in a priority table (the copy's cell starts at the list's default row). ONE tree History
     * Unit; a no-op while a cell is in Edit Mode.
     */
    data class DuplicateTasks(val taskIds: List<TaskId>) : SchedulerIntent

    /**
     * PRD §6 (user rule 2026-10-01): [inner] as **made in** [window] ([instance] its copy) — the History Units it
     * commits are stamped with that window whichever window has the focus when it lands. What a window commits on
     * leaving (a Search row's rename, committed when the press that left it has already moved the focus elsewhere)
     * is still that window's. The focus itself is not moved.
     */
    data class MadeIn(val window: HistoryWindow, val instance: String, val inner: SchedulerIntent) : SchedulerIntent

    /**
     * PRD §6 (user rule 2026-10-01): **record a change made to something `App` keeps** — a Search window's
     * configuration, a window's layout, the lateral menu's buttons — as a History Unit ([ExternalDelta]): undone and
     * redone like any other, by queueing the value back for `App` ([SchedulerState.externalRestores]). [key] names the
     * thing, [before]/[after] are its value as `App` encodes it. [coalesceKey]: consecutive changes with the same one
     * are one unit (a text typed into a field). Nothing changed is nothing recorded.
     */
    data class RecordExternal(
        val key: String,
        val before: String?,
        val after: String?,
        val label: String,
        val coalesceKey: String? = null,
        /** A keystroke of a Search window's bar that the user did something else before ([ExternalDelta.runStart]). */
        val runStart: Boolean = false,
    ) : SchedulerIntent

    /**
     * User rule 2026-11-20: **↑ / ↓ in a Search window's bar walk the bar's own pin** — the keystroke units of [key]
     * ([ExternalKeys.SEARCH_TEXT] + the window's frame id), back when [back], to the previous (next) text the user left
     * the bar at: a keystroke after which they did something else ([ExternalDelta.runStart] on the next one). Nothing
     * else of the window moves. Not a unit itself, as no walk is. `SchedulerReducer.searchTextStep` says whether it moves.
     * [shown]: what the bar holds; another text than the pin's is given the pin's back by ↑ (user rule 2026-11-21).
     */
    data class WalkSearchText(val key: String, val back: Boolean, val shown: String? = null) : SchedulerIntent

    /**
     * The added elements' Duplicate on a category: a new category titled `"<title> copy"` (`"… copy 2"`, … where taken —
     * two categories may not share a name) with the original's rules; no task carries it. An account setting like
     * [CreateCategory]: one History Unit (`SettingsDelta`, 2026-10-01).
     */
    data class DuplicateCategory(val categoryId: CategoryId) : SchedulerIntent

    /**
     * The added elements' Duplicate on a period: a kind of the account's own named `"<kind> copy"` (`"… copy 2"`, …
     * where taken) wearing the original's drawing, with a copy of every combination rule naming the original (the
     * original's name replaced by the copy's) and every task's resilience to the original — written as an override
     * wherever it differs from the copy's own default, so each task stands to the copy exactly as it stands to the
     * original. An account setting like [AddPeriodKind]: one History Unit (`SettingsDelta`).
     */
    data class DuplicatePeriodKind(val kind: String) : SchedulerIntent

    /**
     * User rule 2026-11-13: the name of the tree each task of [taskIds] is the root of — that task's title, a tree being
     * the task at its root (user rule 2026-11-16) — ONE Undo/Redo unit; a call that changes nothing records nothing.
     */
    data class SetTreeName(val taskIds: List<TaskId>, val name: String) : SchedulerIntent

    /**
     * User rule 2026-11-16: the weight of the occurrence [cellId] under its parent as a formula of the instant
     * ([org.example.project.scheduler.domain.TimeFormula]); blank: the constant weight again. A formula that does not read
     * is refused. ONE Undo/Redo unit; a call that changes nothing records nothing.
     */
    data class SetCellWeightFormula(val cellId: CellId, val formula: String) : SchedulerIntent

    /**
     * User rule 2026-11-16: the minimum length of every task of [taskIds], in minutes, as a formula of the instant; blank:
     * the constant minimum again. A formula that does not read is refused. ONE Undo/Redo unit.
     */
    data class SetTasksMinimumFormula(val taskIds: List<TaskId>, val formula: String) : SchedulerIntent

    /** Set or remove one named numeric formula input on [taskIds]. Values are integers from 0 to 5. */
    data class SetTaskInput(val taskIds: List<TaskId>, val name: String, val value: Int?) : SchedulerIntent

    /**
     * [SetScheduleUnit] for every task of [taskIds]. A task whose minimum time the [entries] exceed keeps its own
     * unit (the reducer's guard, as for one task); so does one that is not a schedulable leaf.
     */
    data class SetTasksScheduleUnit(
        val taskIds: List<TaskId>,
        val entries: List<org.example.project.scheduler.model.ScheduleUnitEntry>,
    ) : SchedulerIntent

    /**
     * [AddTaskPath] for every task of [taskIds] — each put at the bottom of [parentTaskId]'s list (null = the top
     * level) where the tree's rule lets it go; the others are skipped. One tree History Unit.
     */
    data class AddTasksPath(val taskIds: List<TaskId>, val parentTaskId: TaskId?) : SchedulerIntent

    /**
     * `side-dev/README.md` § *Restrictive Period*: set [taskId]'s **resilience** to one [kind] of restrictive
     * period — the multiplier in `[0, 1]` on its priority percentage inside such a period. `0` forbids it
     * there, `1` leaves it untouched. Replaces the old pair of screen switches: "on screen" is exactly a `0`
     * against [org.example.project.scheduler.domain.PeriodKinds.NO_SCREEN].
     *
     * Recorded as a content delta (part of the tree Undo/Redo history).
     */
    data class SetTaskResilience(
        val taskId: TaskId,
        val kind: String,
        val value: Double,
    ) : SchedulerIntent

    /**
     * PRD §15 "Look away now" (the lateral-menu button and `Ctrl+Shift+Alt+E`): **a dynamic period the app
     * actually conducted**, recorded where it happened.
     *
     * `side-dev/README.md` calls this a pre-placed restrictive period, and that is exactly what it is: a span
     * of [org.example.project.scheduler.domain.PeriodKinds.INACTIVITY] the user really took, standing on the
     * timeline for the recurrence bars to read as the rest stretch it is. So it needs no anchor and no rule
     * of its own — the next 20 s period is barred for twenty minutes after it by the ordinary bar.
     *
     * Recorded AT THE PRESS, ahead of the line: the press is a user edit, and only the user, the mode rules, the
     * generated script and the memory limit managers modify the line (`docs/scheduler/`). A newer press replaces
     * the one it interrupts; one the app stopped in stays (2026-12-04 — until then it was written once it ended).
     *
     * A recorded fact about the past, like a task record: authoritative, persisted and synced, and — like
     * every other write to the record — outside the Undo/Redo history.
     */
    data class RecordConductedBreak(
        val title: String,
        val startEpochMillis: Long,
        val endEpochMillis: Long,
    ) : SchedulerIntent

    /**
     * User rule 2026-10-07 (*"Any block can be dragged, it then gets a blue outline"*): **a period a rule lays — a
     * Sleep window of the sleep schedule, its hour before bed — was dragged on the calendar from
     * `[fromStartEpochMillis, fromEndEpochMillis)` to `[startEpochMillis, endEpochMillis)`.** The occurrence leaves
     * its rule (`SleepSchedule.skippedWakeEpochDays` / `skippedBeforeBedEpochDays`, the way a dragged ring leaves its
     * alarm) and stands as a period of [kind] the user placed: blue, edited, dragged again and removed like any other.
     * What appears where it was is whatever the rules give without it — never the period again.
     */
    data class PlaceDerivedPeriod(
        val kind: String,
        val fromStartEpochMillis: Long,
        val fromEndEpochMillis: Long,
        val startEpochMillis: Long,
        val endEpochMillis: Long,
    ) : SchedulerIntent

    /**
     * `side-dev/README.md`: **define a new kind of restrictive period.** Raised by the task edit window's
     * `+`, which is where the user meets the kinds in the first place.
     *
     * The new kind is **added to every task at the default value `0`** — nothing is written to a single task
     * to say so, because that is what an absent override means
     * ([org.example.project.scheduler.domain.PeriodKinds.defaultResilience]). So a new period turns everybody
     * away until its own edit window hands somebody a value above zero, and a task created *later* carries
     * the same answer as the ones that were already there. A blank or built-in name is a no-op.
     */
    data class AddPeriodKind(val kind: String) : SchedulerIntent

    /**
     * Remove a user-defined kind, with every task's override for it and every panel laid with it. The
     * built-in kinds cannot be removed. Raised by the **period edit window's** delete button — the one place
     * a period is deleted, since that window is the one place a period is an object in its own right.
     */
    data class RemovePeriodKind(val kind: String) : SchedulerIntent

    /**
     * The **period edit window's** write: give every task in [taskIds] the same resilience [value] to [kind].
     *
     * It is [SetTaskResilience] over a set rather than a task, and it exists for the grain of the history
     * rather than for the arithmetic: checking twenty tasks and typing one percentage is **one** gesture, so
     * it must be **one** Undo/Redo unit. The window's per-row field raises it too, with a single-element
     * list, so there is one write path and not two. Tasks already at [value] contribute nothing, and a call
     * that moves nobody records no unit at all.
     */
    data class SetPeriodResilience(
        val taskIds: List<TaskId>,
        val kind: String,
        val value: Double,
    ) : SchedulerIntent

    /**
     * The **period edit window**'s combination rules, the whole list as the window leaves it: wherever a rule's "when"
     * formula holds, the kinds it implies are present too. Kinds the account does not hold are dropped from a rule's
     * fields; a rule with nothing on either side is kept (the window is still filling it in) but implies nothing. An
     * account setting like [AddPeriodKind]: one History Unit (`SettingsDelta`, 2026-10-01).
     */
    data class SetPeriodCombinations(
        val combinations: List<org.example.project.scheduler.domain.PeriodCombination>,
    ) : SchedulerIntent

    /** The periods' drawing: what periods of [kind] wear on the calendar. One History Unit (`SettingsDelta`). */
    data class SetPeriodDrawing(
        val kind: String,
        val drawing: org.example.project.scheduler.domain.PeriodDrawing,
    ) : SchedulerIntent

    /**
     * User rule 2026-10-15: how long before each period of [kind] the user is told it is coming — [notices], the leads
     * in milliseconds (`PeriodKindStyle.notices`; normalized by the reducer). One History Unit (`SettingsDelta`).
     */
    data class SetPeriodNotices(
        val kind: String,
        val notices: List<Long>,
    ) : SchedulerIntent

    /**
     * User rule 2026-10-16: whether a notification about a period of [kind] tells everything the timeline holds during
     * the period and right after (`PeriodKindStyle.tellsTimeline`). One History Unit (`SettingsDelta`).
     */
    data class SetPeriodTellsTimeline(
        val kind: String,
        val tellsTimeline: Boolean,
    ) : SchedulerIntent

    /** User 2026-12-30: whether an eye break of [kind] starts with the guided blinks (`PeriodKindStyle.guidesBlinks`). One History Unit. */
    data class SetPeriodGuidesBlinks(
        val kind: String,
        val guidesBlinks: Boolean,
    ) : SchedulerIntent

    /**
     * *"Any change of those set of rules and goals"* (`docs/scheduler/default constraints and optimization goals.md`): what the eye breaks are placed
     * for ([SchedulerState.eyeGoals]). Null: as the text has it. One History Unit.
     */
    data class SetEyeGoals(val goals: List<org.example.project.scheduler.model.EyeGoal>?) : SchedulerIntent

    /** The same, for the squeeze-blinks of a day ([SchedulerState.blinkGoal]). */
    data class SetBlinkGoal(val goal: org.example.project.scheduler.model.BlinkGoal) : SchedulerIntent

    /** The engine's: a set of guided blinks that began at [atMillis] was heard to its end ([SchedulerState.blinkSets]). No History Unit. */
    data class RecordBlinkSet(
        val atMillis: Long,
    ) : SchedulerIntent

    /**
     * PRD §7 *Search*, the added elements' **Reset** on the default periods (user rule 2026-10-01): every kind of
     * [kinds] the app ships (`PeriodKinds.isUserDefined` false — named by its id, the fixed name) goes back to how it
     * ships: its drawing ([SetPeriodDrawing]) and the combination rules that name it
     * (`PeriodKinds.combinationsReset`). A kind of the account's own is ignored — it has no default to go back to.
     * The tasks' resiliences are the TASKS' configuration (an on-screen task is a 0 against "no screen") and are left
     * alone. An account setting like the drawings: one History Unit (`SettingsDelta`).
     */
    data class ResetPeriodKinds(val kinds: List<String>) : SchedulerIntent

    // ----- PRD §5 categories ---------------------------------------------------------------------

    /**
     * Give [taskId] a category, named the way a task cell is named: the text the user typed.
     *
     * The field is a naming field, so this is the **create-or-attach** intent and not two: a title an
     * existing category already carries attaches THAT category (the identity rows offer it explicitly, and
     * typing the name reaches the same answer), and any other non-blank title mints a new one. A blank title
     * does nothing, exactly as it does in a cell being created.
     *
     * A content unit, like every other edit to the task tree.
     */
    data class AddTaskCategory(val taskId: TaskId, val title: String) : SchedulerIntent

    /**
     * PRD §5/§7 the **categories window**'s naming field: define a category the account has not got, carried
     * by no task at all.
     *
     * The same create-or-attach rule as [AddTaskCategory] with the attach half missing — there is no task
     * here — so a title an existing category already carries is a **no-op**: that category is already a row
     * of the list above the field, and minting a second one under the same spelling is the very thing the id
     * exists to prevent. A blank title does nothing, as everywhere else a thing is named.
     *
     * An account setting, like renaming and deleting one: it records **no** history unit (as `AddPeriodKind`
     * does not), because no task's priority moves.
     */
    data class CreateCategory(val title: String) : SchedulerIntent

    /**
     * Give [taskId] the category [categoryId] — what the field’s **identity rows** raise. Attaching a
     * category the task already carries is a no-op, as is naming one the account no longer holds.
     */
    data class AttachTaskCategory(val taskId: TaskId, val categoryId: CategoryId) : SchedulerIntent

    /**
     * The bin on a row of the categories drop-down: take [categoryId] off [taskId]. The category itself
     * survives — it is the account’s, and other tasks may carry it. Deleting the category is
     * [DeleteCategory], and it lives in the category edit window, which is the one place a category is an
     * object in its own right.
     */
    data class RemoveTaskCategory(val taskId: TaskId, val categoryId: CategoryId) : SchedulerIntent

    /**
     * PRD §7 *Search*, the added elements' actions: [AttachTaskCategory] ([carried] true) or [RemoveTaskCategory]
     * (false) over every task of [taskIds], as **one** Undo/Redo unit ([SetPeriodResilience]'s rule). A category
     * the account no longer holds, or a call that changes no task, records nothing.
     */
    data class SetTasksCategory(
        val taskIds: List<TaskId>,
        val categoryId: CategoryId,
        val carried: Boolean,
    ) : SchedulerIntent

    /**
     * User rule 2026-10-03: **the task cell category switch** — [categoryId] carried by a task id
     * ([org.example.project.scheduler.model.CategoryKind.TaskId], every occurrence) or by single task cells
     * ([org.example.project.scheduler.model.CategoryKind.TaskCell]). Switching keeps what carried it: a task id
     * category's tasks hand it to every one of their populated cells, a task cell category's cells hand it to their
     * task. An account setting with the tree it moved: one unit (`SettingsDelta`).
     */
    data class SetCategoryKind(
        val categoryId: CategoryId,
        val kind: org.example.project.scheduler.model.CategoryKind,
    ) : SchedulerIntent

    /**
     * User rule 2026-10-03, the Search window's "Task cell categories" action: give ([carried] true) or take
     * ([carried] false) the task cell category [categoryId] to the one occurrence [cellId]. A task id category, a
     * category the account no longer holds, or a call that changes nothing, does nothing. A tree edit: one unit.
     */
    data class SetCellCategory(val cellId: CellId, val categoryId: CategoryId, val carried: Boolean) : SchedulerIntent

    /**
     * The same action's naming field, create-or-attach like [AddTaskCategory]: a title a task cell category already
     * carries gives THAT one to [cellId]; a title nobody holds mints a task cell category and gives it. A title a task
     * id category holds does nothing — one name is one category, and that one is not carried by cells.
     */
    data class AddCellCategory(val cellId: CellId, val title: String) : SchedulerIntent

    /** Rename a category. It is named by id everywhere, so this reaches every task and every rule at once. */
    data class RenameCategory(val categoryId: CategoryId, val title: String) : SchedulerIntent

    /**
     * The category edit window’s **Delete**: drop the category, its rules, and the id from every task
     * carrying it. The one place a category is deleted, for the same reason the period edit window is the one
     * place a period is.
     */
    data class DeleteCategory(val categoryId: CategoryId) : SchedulerIntent

    /**
     * The category rule editor: [categoryId]'s carriers are worth [share] of the task cell the rule is relative to —
     * [relativeToCellId] (`null` = the whole tree), every carrier under it, when [distance] is null; the task cell
     * [distance] levels above each carrier otherwise ([org.example.project.scheduler.model.CategoryRule]). At most one
     * rule per relative-to sub-list and one per distance, so this REPLACES the rule already there.
     *
     * The reducer applies it and then re-establishes every rule
     * ([org.example.project.scheduler.domain.CategoryRules.settle]); a rule that cannot be held is refused with a
     * message and nothing is written. A distance below 1 does nothing.
     */
    data class SetCategoryRule(
        val categoryId: CategoryId,
        val relativeToCellId: CellId?,
        val distance: Int?,
        val share: Double,
    ) : SchedulerIntent

    /** The bin on a rule row: [categoryId] stops making that claim. */
    data class RemoveCategoryRule(
        val categoryId: CategoryId,
        val relativeToCellId: CellId?,
        val distance: Int?,
    ) : SchedulerIntent

    /**
     * Clear [SchedulerState.categoryRuleError] — the OK of the notice the app raised when it refused an edit
     * that would have broken a rule. Local-only view state, so this is no history unit and no push.
     */
    data object DismissCategoryRuleError : SchedulerIntent

    /**
     * PRD §13 Schedule Unit "Save": replace a task's schedule unit with [entries] (empty clears it).
     * Recorded as a content delta so it is part of the Undo/Redo history (PRD §6). The caller (the edit
     * window) only enables Save when [SchedulerDomain.canSaveScheduleUnit] holds, but the reducer also
     * defends against an over-budget sum so it can never persist an invalid unit.
     */
    data class SetScheduleUnit(
        val taskId: TaskId,
        val entries: List<org.example.project.scheduler.model.ScheduleUnitEntry>,
    ) : SchedulerIntent

    /**
     * PRD §14 Reminders: replace the whole reminders list with [entries] (rows are edited live in the
     * floating window) and regenerate the reminder calendar tags anchored at [todayStartMillis] (local
     * midnight of today, supplied by the caller which knows the time zone). Persisted but not part of the
     * tree Undo/Redo history (see [SchedulerState.chores]); a reminder's checked state survives the
     * regeneration.
     */
    data class SetChores(
        val entries: List<org.example.project.scheduler.model.ChoreEntry>,
        val todayStartMillis: Long = 0L,
        // PRD §14: a reminder with no time-of-day is placed at the current time; this carries it (the time
        // zone is the caller's). Defaults to [todayStartMillis] (midnight) so callers that omit it are
        // unaffected and a not-defined time falls back to midnight.
        val nowMillis: Long = todayStartMillis,
    ) : SchedulerIntent

    /**
     * PRD §14 Reminders "checking off": mark the reminder tag [panelId] as [checked] (done) or un-check it.
     * Recorded as a Calendar History Unit (undoable while the calendar is focused), like any other panel
     * change. A no-op when [panelId] is not a reminder tag or already in the requested state.
     */
    data class SetReminderChecked(
        val panelId: String,
        val checked: Boolean,
        // PRD §14: the clock time of the check, so a checked reminder freezes at this point on the
        // calendar timeline (caller's time zone). Defaults to 0 for callers that omit it.
        val nowMillis: Long = 0L,
        // The tag as the calendar drew it. The calendar lays reminder tags afresh for the days it shows, so a
        // tag clicked there need not be among the stored panels yet (they are laid again only when the
        // reminders change); it is then stored from this.
        val tag: org.example.project.scheduler.model.TaskPanel? = null,
    ) : SchedulerIntent

    /**
     * PRD §14 "add reminder": place a manually-added reminder tag for [reminderId] (titled [title]) at
     * [atMillis], with the user-chosen [checked] (already done) and [pinned] (stays put) switches. Recorded
     * as a Calendar History Unit. The tag survives reminder regeneration while it is checked **or** pinned
     * (it is not produced by the recurrence scheduler); checking anchors the reminder's recurrence.
     */
    data class AddReminder(
        val reminderId: String,
        val title: String,
        val atMillis: Long,
        val checked: Boolean,
        val pinned: Boolean,
    ) : SchedulerIntent

    /**
     * PRD §18 Alarms: replace the whole alarm list with [entries] (rows are edited live in the Alarms
     * window). Blank ids are filled in with a fresh `alarm-{n}`. Authoritative — persisted and synced, so
     * every phone of the account arms the new times — and recorded as a **Main History Unit**, so adding a
     * row, striking one off with the bin, or changing any of its settings is Ctrl+Z-undoable and shows in
     * the History window. This is the route the row's on/off switch takes too (it is one of the row's
     * settings); [SetAlarmEnabled] is the engine's own disarm and is deliberately not a unit.
     *
     * [editKey] names the **field-focus session** a live text edit belongs to (`"{rowId}/{field}@{n}"`), so
     * the keystrokes of one field collapse into one History Unit ([Delta.coalesceKey]). It is null for a
     * structural change — an added or removed row, a switch, a weekday — which must never be absorbed into
     * the text edit before it.
     */
    data class SetAlarms(
        val entries: List<org.example.project.scheduler.model.AlarmEntry>,
        val editKey: String? = null,
    ) : SchedulerIntent

    /**
     * PRD §18 Alarms: arm/disarm one alarm by id — the engine's own write, dispatched when a **one-off**
     * alarm has rung (it disarms itself, leaving the row for re-arming). A no-op when the alarm is unknown
     * or already in that state.
     *
     * **Not a History Unit**, and that is the rule and not an omission: it is authored by the ring sweep, not
     * by the user, so a unit here would sit on top of the Main stack and turn the next Ctrl+Z into
     * "un-ring the alarm" instead of "undo what I just typed". The user's row switch is a row *setting* and
     * travels with the rest of them through [SetAlarms], which IS undoable.
     */
    data class SetAlarmEnabled(
        val id: String,
        val enabled: Boolean,
    ) : SchedulerIntent

    /**
     * PRD §18 Timers: replace the whole timer list with [entries] (rows are edited live in the Alarms
     * window's Timers section). Blank ids are filled in with a fresh `timer-{n}`. Authoritative — persisted
     * and synced, like the alarms; not part of the tree Undo/Redo history.
     *
     * This carries the rows' **settings** (label, duration, ring length, vibration). Whether a timer is
     * running is moved only by [StartTimer] / [PauseTimer] / [ResetTimer] / [SetTimerCountdownField] /
     * [NudgeTimerRemaining], so editing a row's settings while it counts down cannot disturb its end
     * instant.
     *
     * Recorded as a **Main History Unit** — the bin button is the whole reason: striking a timer off by
     * mistake is Ctrl+Z-undoable and shows in the History window. The run-state writes above are
     * deliberately *not* units (see [StartTimer]).
     *
     * [editKey] is [SetAlarms.editKey]'s rule for this list: the field-focus session a live text edit
     * belongs to, null for a structural change.
     */
    data class SetTimers(
        val entries: List<org.example.project.scheduler.model.TimerEntry>,
        val editKey: String? = null,
    ) : SchedulerIntent

    /**
     * PRD §18 Timers: start one timer, or resume it from where a [PauseTimer] left it (or from a countdown
     * dialled in before it was ever started) — it becomes due at
     * [nowMillis] plus whatever is left. [nowMillis] is passed in rather than read, so the reducer stays a
     * pure function of its inputs. A no-op when the timer is unknown or already running.
     *
     * **The five run-state writes are not History Units, and that is a rule** — this one, [PauseTimer],
     * [ResetTimer], [SetTimerCountdownField] and [NudgeTimerRemaining]. Their currency is
     * [org.example.project.scheduler.model.TimerEntry.endsAtMillis], an ABSOLUTE instant measured against a
     * now-line that keeps moving, so a delta replayed later does not mean what it meant when it was recorded:
     * undoing a pause would restore a due instant now in the past and the timer would ring on the spot. A
     * History Unit must be replayable; these are not. They also already carry their own inverses on the row
     * (Pause ↔ Resume, Reset ↔ Start), which the bin button — [SetTimers], and undoable — does not. And
     * [ResetTimer] is dispatched by the engine after a ring, so a unit here would put a machine-authored
     * step on top of the user's stack.
     */
    data class StartTimer(
        val id: String,
        val nowMillis: Long,
    ) : SchedulerIntent

    /**
     * PRD §18 Timers: hold one timer where it is, banking the time left at [nowMillis] so [StartTimer]
     * resumes from there. A no-op when the timer is unknown or not running.
     */
    data class PauseTimer(
        val id: String,
        val nowMillis: Long,
    ) : SchedulerIntent

    /**
     * PRD §18 Timers: return one timer to idle at its full duration. Dispatched by the row's reset button and
     * by the engine when the timer has **rung** — a timer is a one-off by nature, so going off puts the row
     * back where it was started from. A no-op when the timer is unknown or already idle.
     */
    data class ResetTimer(
        val id: String,
    ) : SchedulerIntent

    /**
     * PRD §18 Timers: set one component of a timer's countdown — what each of the Alarms window's three
     * countdown fields dispatches, so the time left can be changed at any moment, **before the start as much
     * as during the run**, without stopping and restarting the countdown.
     *
     * The edit is a **shift by that component's own delta**, which is what leaves the finer components
     * running: typing into the hours leaves the minutes and seconds reading down, typing into the minutes
     * leaves the seconds reading down. [TimerDomain.TimerField.SECONDS] is the exception and **pauses** the
     * row — the seconds are the digit that is itself moving, so a typed value could not otherwise stick.
     * [TimerDomain.withCountdownField] is the whole rule. An **idle** row is edited too: it banks the amount
     * and so becomes **paused**, which is what makes the window's button read *Resume* — a countdown dialled
     * in before the start is a held one. Its [org.example.project.scheduler.model.TimerEntry.durationSeconds]
     * is untouched (that setting is [SetTimers]', and [ResetTimer] still goes back to it), and an edit that
     * lands back on the duration the idle row already showed changes nothing at all.
     *
     * Together with [NudgeTimerRemaining] this is the exact counterpart of [SetTimers]' rule the other way
     * round: that one carries the settings and never disturbs the due instant, these move the due instant and
     * never touch the settings.
     *
     * [nowMillis] is passed in rather than read, like [StartTimer]'s, so the reducer stays pure. A no-op when
     * the timer is unknown or nothing moved.
     */
    data class SetTimerCountdownField(
        val id: String,
        val field: org.example.project.scheduler.domain.TimerDomain.TimerField,
        val value: Int,
        val nowMillis: Long,
        /** The countdown the window held still while the field was being edited — see [TimerDomain.withCountdownField]. */
        val held: org.example.project.scheduler.domain.TimerDomain.TimerCountdown? = null,
    ) : SchedulerIntent

    /**
     * PRD §18 Timers: shift one timer's time left by [deltaMillis], leaving it in the state it is in — the
     * Alarms window's `−10s / −5s / −1s / +1s / +5s / +10s` buttons.
     *
     * They exist because [SetTimerCountdownField] deliberately **stops** a running timer when the seconds are
     * typed into: this is how the seconds are moved without stopping it. A running row stays running and just
     * becomes due sooner or later; a paused one stays paused with the new amount banked; an idle one banks the
     * new amount as well and so becomes paused, exactly as a typed component does. See [TimerDomain.nudged].
     * A no-op when the timer is unknown or nothing moved.
     */
    data class NudgeTimerRemaining(
        val id: String,
        val deltaMillis: Long,
        val nowMillis: Long,
    ) : SchedulerIntent

    /**
     * PRD §18 Timers: the timer [id] has **rung** — dispatched by the engine, for every device's ring. What it does
     * to the row is [TimerDomain.rang]: one that goes negative counts on below zero, any other goes back to idle
     * keeping the instant it reached zero. A run-state write, so not a History Unit ([StartTimer]'s rule — and it
     * is machine-authored besides). [nowMillis] is the engine clock's, which tells a stale ring from this run's.
     */
    data class TimerRang(
        val id: String,
        val nowMillis: Long,
    ) : SchedulerIntent

    /**
     * PRD §18 Chronos: replace the whole chrono list with [entries] — a row added, a row struck off with the bin,
     * a label edited. A **Main History Unit**, [SetTimers]' rule and [SetTimers]' [editKey]; the run state rides
     * along untouched and is moved only by [StartChrono] / [PauseChrono] / [ResetChrono].
     */
    /** User rule 2026-11-19: the account's md elements, one History Unit. [editKey] as [SetChronos]' for a field typed into. */
    data class SetMdElements(
        val entries: List<org.example.project.scheduler.domain.MdElement>,
        val editKey: String? = null,
    ) : SchedulerIntent

    /**
     * User 2026-12-09: what was changed in the account's md folder outside the app (a file edited, made, deleted), applied
     * to the md elements the state holds when it is reduced ([org.example.project.scheduler.domain.MdDomain.fromFolder]),
     * never to a list read before, with the direct parents a new file names. One History Unit.
     */
    data class ApplyMdFolderChanges(val changes: List<org.example.project.scheduler.domain.MdDomain.FolderChange>) : SchedulerIntent

    /**
     * User rule 2026-11-19: the account's presence ratio target evolutions, one History Unit. [editKey] as [SetChronos]'
     * for a field typed into.
     */
    data class SetPresenceEvolutions(
        val entries: List<org.example.project.scheduler.domain.PresenceEvolution>,
        val editKey: String? = null,
    ) : SchedulerIntent

    /** User 2027-01-01: the account's audios, one History Unit. [editKey] as [SetChronos]' for a field typed into. */
    data class SetAudios(val entries: List<org.example.project.scheduler.domain.AudioElement>, val editKey: String? = null) : SchedulerIntent

    /** Every audio of the video [videoId] named after it, once saved, where the user has not named it: saving is long, so they are looked for then. */
    data class NameSavedAudio(val videoId: String, val title: String) : SchedulerIntent

    /** User 2027-01-01: the account's playlists, one History Unit. */
    data class SetPlaylists(val entries: List<org.example.project.scheduler.domain.PlaylistElement>, val editKey: String? = null) : SchedulerIntent

    data class SetBedtimeDevices(val devices: org.example.project.scheduler.domain.BedtimeDevices) : SchedulerIntent

    /** User rule 2026-11-01: the account's workplace setups, one History Unit. [editKey] as [SetChronos]' for a field typed into. */
    data class SetWorkplaceSetups(
        val entries: List<org.example.project.scheduler.domain.WorkplaceSetup>,
        val editKey: String? = null,
    ) : SchedulerIntent

    /**
     * User rule 2026-11-25: the contexts' defaults as they now stand ([org.example.project.scheduler.domain.ContextDomain]),
     * one History Unit.
     */
    data class SetContextDefaults(val entries: List<org.example.project.scheduler.domain.ContextDefault>) : SchedulerIntent

    /** User rule 2026-11-02: the links between elements as they now stand, one History Unit ([org.example.project.scheduler.domain.ElementTree]). */
    data class SetElementLinks(val entries: List<org.example.project.scheduler.domain.ElementLink>) : SchedulerIntent

    /** User rule 2026-11-29: what the presses on the elements' rows do as they now stand, one History Unit ([org.example.project.scheduler.domain.PressBinding]). */
    data class SetPressBindings(val entries: List<org.example.project.scheduler.domain.PressBinding>) : SchedulerIntent

    /**
     * User rule 2026-12-16: this device's windows as they now stand ([org.example.project.scheduler.domain.DeviceWindows.publish]),
     * mirrored from its `window_placement` rows by `App` at the one write every placement goes through. [whole]: [rows] are
     * all of this device's, so a row of it they do not name is taken out. No History Unit (the layout's is `App`'s own).
     */
    data class PublishDeviceWindows(val rows: List<org.example.project.scheduler.domain.DeviceWindow>, val whole: Boolean = false) : SchedulerIntent

    /** User 2026-12-16: [elements] (keys) drawn in [mode] in every list ([org.example.project.scheduler.domain.ElementDisplayModes]). */
    data class SetDisplayModes(val elements: List<String>, val mode: org.example.project.scheduler.domain.DisplayMode?) : SchedulerIntent

    /** `docs/general/directed graph.md`: the categories of [element] are exactly [keys], any elements ([org.example.project.scheduler.domain.ElementCategories]). */
    data class SetElementCategories(val element: String, val keys: List<String>) : SchedulerIntent

    /** `docs/general/window_row.md` § *Elements*: the elements that have [category] as a direct category are exactly [keys] ([org.example.project.scheduler.domain.ElementCategories.membersOf]). */
    data class SetCategoryMembers(val category: String, val keys: List<String>) : SchedulerIntent

    /** § *Elements* too: the priority of [elements], no tasks, stated as [share]; null, back to the default ([org.example.project.scheduler.domain.ElementPriorities]). */
    data class SetElementPriority(val elements: List<String>, val share: Double?) : SchedulerIntent

    /** § *Elements* too: a new timer, in the "associations" list of each of [elements]. */
    data class AddTimerTo(val elements: List<String>) : SchedulerIntent

    /** `docs/general/directed graph.md`: *"The user can also launch a new calculation round"* of the minimum-node DAG ([org.example.project.scheduler.domain.TaskDag.oneMoreRound]). */
    data object AnotherDagRound : SchedulerIntent

    /** `docs/general/directed graph.md`: the category sub-list [anchors] are in (a new one, in none) is [members]; refused where one is in another. */
    data class SetCategorySubList(val anchors: List<String>, val members: List<String>) : SchedulerIntent

    /** `docs/general/directed graph.md`: [formula], as [org.example.project.scheduler.domain.GraphFormulaText.encode] writes it, is the whole formula of [element] ([org.example.project.scheduler.domain.GraphFormulas]). */
    data class SetElementFormula(val element: String, val formula: String) : SchedulerIntent

    /**
     * User 2027-01-02: [child] quickly added to [parent]: its formula says its direct parent is [parent], or one of those it had
     * ([org.example.project.scheduler.domain.GraphFormulas.withParent]). [withSiblings]: in the sub-list the children of [parent] are in, where they are in one.
     */
    data class QuickAddChild(val child: String, val parent: String, val withSiblings: Boolean = true) : SchedulerIntent

    /** `docs/general/directed graph.md`: the list [kind] of [element] (of a sub-list, by its id) is exactly [others] ([org.example.project.scheduler.domain.GraphRules]). */
    data class SetGraphRules(val element: String, val kind: org.example.project.scheduler.domain.GraphRule.Kind, val others: List<String>) : SchedulerIntent

    /** `docs/general/directed graph.md`: the sub-list [list] is associated to exactly [nodes] ([org.example.project.scheduler.domain.ElementCategories.associatedTo]). */
    data class SetSubListNodes(val list: String, val nodes: List<String>) : SchedulerIntent

    /** `docs/general/window_row.md` § *Elements*: the "associations" list of [element] is exactly [keys], any elements ([org.example.project.scheduler.domain.Associations.withList]). */
    data class SetAssociated(val element: String, val keys: List<String>) : SchedulerIntent

    /** § *Elements* too: the elements that have [element] in their "associations" list are exactly [keys] ([org.example.project.scheduler.domain.Associations.withHaving]). */
    data class SetAssociatedIn(val element: String, val keys: List<String>) : SchedulerIntent

    /** Neither [element] in the "associations" list of any of [others], nor one of them in its own ([org.example.project.scheduler.domain.Associations.apart]). */
    data class Dissociate(val element: String, val others: List<String>) : SchedulerIntent

    /** § *Elements* too: the titled lists of elements of [element] are exactly [lists] ([org.example.project.scheduler.domain.ElementLists]). */
    data class SetElementLists(val element: String, val lists: List<org.example.project.scheduler.domain.ElementList>) : SchedulerIntent

    /** User 2026-12-16: level [level] (≥ 2) of [kind]'s default configuration set to [row], or following its default where null. */
    data class SetDefaultLevel(val kind: String, val level: Int, val row: org.example.project.scheduler.domain.DefaultLevel?) : SchedulerIntent

    /** User 2026-12-16: the mark [id] ("key|Action") that a "New …" row holds its own value, put or taken out. */
    data class SetHeld(val id: String, val on: Boolean) : SchedulerIntent

    data class SetChronos(
        val entries: List<org.example.project.scheduler.model.ChronoEntry>,
        val editKey: String? = null,
    ) : SchedulerIntent

    /**
     * User rule 2026-10-03: replace the whole quota list with [entries] — a quota added, deleted or configured. One
     * History Unit ([QuotasDelta]); [editKey] names a typing session, so a field's keystrokes are one unit.
     */
    data class SetQuotas(
        val entries: List<org.example.project.scheduler.model.QuotaEntry>,
        val editKey: String? = null,
    ) : SchedulerIntent

    /**
     * PRD §18 Chronos: start one chrono from zero, or resume it. Like the timers' run-state writes, the three
     * chrono transitions are **not** History Units: their currency is an absolute instant, and a delta replayed
     * later would not mean what it meant when it was recorded.
     */
    data class StartChrono(
        val id: String,
        val nowMillis: Long,
    ) : SchedulerIntent

    /** PRD §18 Chronos: hold one chrono at what it counted up to [nowMillis]. */
    data class PauseChrono(
        val id: String,
        val nowMillis: Long,
    ) : SchedulerIntent

    /** PRD §18 Chronos: one chrono back to 0:00, stopped. */
    data class ResetChrono(
        val id: String,
    ) : SchedulerIntent

    /**
     * PRD §15 Screen breaks: replace the screen-break list — used at launch to seed each screen break's
     * the screen-break list (durations/intervals, debug overrides included). Session state,
     * not undoable.
     */
    data class SetScreenBreaks(
        val screenBreaks: List<org.example.project.scheduler.model.ScreenBreak>,
    ) : SchedulerIntent

    /**
     * PRD §9 calculation event: regenerate the schedule against [nowMillis] — advance past any
     * completed panel, then refill the non-pinned panels out to the horizon in force — $t_{goal}$, not a
     * fixed +168h (`SchedulerReducer.scheduleHorizonEndMillis`, [SchedulerDomain.scheduleGoalEndMillis],
     * [SchedulerDomain.fillSchedule]).
     * Dispatched by the debounced tree-change event and the deferred calendar timer. Gated by PRD §7:
     * a no-op while [SchedulerState.automaticSchedule] is off (the event waits for it to turn on). The
     * refill is committed as a Calendar History Unit (PRD §9); the record side effects are not undoable.
     */
    data class RefreshSchedule(
        val nowMillis: Long,
        /**
         * materialize no further than this instant
         * (still never past $t_{goal}$). The engine fills in doubling stages so the definitive schedule grows at the
         * required pace whatever a whole fill costs on this device; `null` fills to $t_{goal}$ in one go.
         */
        val horizonCapMillis: Long? = null,
        /**
         * `docs/scheduler_score.md` § *Degradation*: the wall time this fill may spend past its step-bounded passes
         * reaching the best score (the exhaustive search, the desktop's solver). 0: none.
         */
        val searchMillis: Long = 0,
        /**
         * `docs/invariants/scheduler.md` § *One device plans*: other devices' continuations for these rules, which
         * compete with this fill's own search on the score.
         */
        val seeds: List<List<org.example.project.scheduler.model.RulePlacement>> = emptyList(),
        /**
         * Which re-plan this is, so a fill the engine has since superseded can stop where it stands
         * ([org.example.project.scheduler.state.SchedulerReducer.planAbandoned]). `0` means nothing can
         * supersede it — the in-reducer re-plans that answer a press.
         */
        val generation: Long = 0L,
        /**
         * plan with the instant schedule ([SchedulerDomain.fillSchedule]'s
         * `instant`) — the first 10 seconds of a run from scratch.
         */
        val instant: Boolean = false,
        /**
         * `docs/scheduler/scheduler requirements.md`, the instantaneous scheduler: *"As soon as $i_c$ has a schedule that
         * is obviously wrong or doesn't satisfy docs\scheduler\, the instantaneous scheduler starts"* — so where the plan
         * in force is still a legal continuation up to [horizonCapMillis] under the rules now in force, it is laid as it
         * is ([SchedulerDomain.fillSchedule]'s `adoptedPlacements`), and only where it is not is it planned again.
         */
        val keepPrevious: Boolean = false,
        /**
         * Whether the work the line has done is banked first (the advance). The instantaneous scheduler answering a
         * change of the rules on every device banks nothing: what it would bank, the next advance banks, and a bank on
         * every device at every change is a server write each (`docs/invariants/server-quota.md`, `ServerQuotaTest`).
         */
        val bank: Boolean = true,
    ) : SchedulerIntent

    /**
     * `docs/scheduler/scheduler requirements.md`: *"As soon as $i_c$ has a schedule that is obviously wrong or doesn't
     * satisfy docs\scheduler\, the instantaneous scheduler starts"* — for the same rules on a line whose breaks moved: a
     * "user action" in one placed it again right of the action, and every one after it
     * (`docs/scheduler/consequences.md` until 2026-12-27), so what was planned around them leaves holes where they stood. The whole of
     * what the script in force places is laid again: what may still stand as it is, the rest given to the tasks that may
     * run there, nothing searched. The script goes on: it asks for its next run when it did.
     *
     * Derived state only: nothing is banked, nothing is synced, no History Unit.
     */
    data class RepairSchedule(
        val nowMillis: Long,
        /** As [RefreshSchedule.generation]. */
        val generation: Long = 0L,
        /** The rules moved, and the script in force does not ask for the big scheduler there: what it places is held to them. */
        val newRules: Boolean = false,
    ) : SchedulerIntent

    /**
     * The instantaneous scheduler's script for the calendar windows open past what the script in force places
     * ([org.example.project.scheduler.domain.ScriptWindows]): [windows] is what it places there; null: none is open past it.
     */
    data class PlaceInWindows(val windows: org.example.project.scheduler.domain.ScriptWindows?) : SchedulerIntent

    /**
     * `docs/scheduler/scheduler requirements.md`: *"The generated script is changed only when the generator finds a new one
     * or the user edits it"* — the user edits it: [after] is what they made of [before], the text of the script in force
     * at [shownAtMillis] ([org.example.project.scheduler.domain.ScriptInWords]). What differs between the two is laid on
     * the script in force ([org.example.project.scheduler.domain.ScriptEdit]), the rules and the user's own blocks having
     * the last word; refused, with its reason, where the app does not take it.
     *
     * The script is this device's own, so is its edit: nothing is synced, and no History Unit.
     */
    data class EditScript(val before: String, val after: String, val shownAtMillis: Long) : SchedulerIntent

    /**
     * The instructions the user wrote in the script in force ([org.example.project.scheduler.domain.GeneratedScript.users])
     * whose trigger is met: those the chip has come to by [nowMillis]; or, [actionIn] given, those that answer a "user
     * action" at [actedAtMillis] in that break; or, [modeChanged], a mode transition's. Each is done once — an answer to
     * an action, at every one — and what it changes is held to the rules as an edit of the script is ([EditScript]).
     */
    data class RunScript(
        val nowMillis: Long,
        val actionIn: String? = null,
        val actedAtMillis: Long = nowMillis,
        val modeChanged: Boolean = false,
        /** As [RefreshSchedule.generation]. */
        val generation: Long = 0L,
    ) : SchedulerIntent

    /**
     * `docs/scheduler/scheduler requirements.md`: *"A run of the big scheduler is progressive: it publishes a series of
     * generated scripts, each replacing the previous one, and ends after publishing the last one"* — the last one, once
     * the engine knows the run has ended: what it placed up to [reachedMillis] is on the line, and it says when to run
     * the generator again ([SchedulerDomain.nextRunAfterMillis]).
     */
    data class EndPlanRun(
        val nowMillis: Long,
        val reachedMillis: Long,
        /** As [RefreshSchedule.generation]. */
        val generation: Long = 0L,
        /** The script the run last published: one the user edited since is not its to end. */
        val published: org.example.project.scheduler.domain.GeneratedScript? = null,
    ) : SchedulerIntent

    /**
     * PRD §9 rolling horizon: materialize MORE of the existing plan, without re-planning it.
     *
     * Dispatched when the script in force asks for a run because `now` came to where what it placed gets short
     * ([org.example.project.scheduler.domain.GeneratedScript.nextRunAtMillis]).
     * That is not a change to the scheduling *rules*, so the plan the user is already looking at must not be
     * rewritten: the auto panels ahead of the now-line are kept and only the tail past them is generated
     * ([SchedulerDomain.fillSchedule]'s `keepExistingUntilMillis`). Re-planning from `now` happens only on a
     * [RefreshSchedule], which the engine fires when [SchedulerDomain.schedulingSignature] moves (or when the
     * `t_p` mode changes, or at a decision boundary inside a task-tree transition) — never because time passed.
     *
     * Derived state only (like [AdvanceSchedule]): never a syncable change, never a History Unit.
     */
    data class ExtendSchedule(
        val nowMillis: Long,
        /**
         * materialize no further than this instant
         * (still never past $t_{goal}$). The engine fills in doubling stages so the definitive schedule grows at the
         * required pace whatever a whole fill costs on this device; `null` fills to $t_{goal}$ in one go.
         */
        val horizonCapMillis: Long? = null,
        /** As [RefreshSchedule.searchMillis], for the tail this extension searches. */
        val searchMillis: Long = 0,
        /** As [RefreshSchedule.generation]: which re-plan this is, so a superseded one stops where it stands. */
        val generation: Long = 0L,
        /**
         * Other continuations to compete with this extension's own search on the score — another device's plan for
         * these rules (`docs/invariants/scheduler.md` § *One device plans*). Compared past the materialized head only,
         * which the extension keeps: what was made definitive stays so.
         */
        val seeds: List<List<org.example.project.scheduler.model.RulePlacement>> = emptyList(),
        /**
         * Lay only the repetition of the rules already returned — never search (a line walked across a stretch nothing
         * ran in). Where the rules do not repeat, the
         * extension lays nothing.
         */
        val unrollOnly: Boolean = false,
        /**
         * `docs/scheduler/scheduler requirements.md`: *"When the rules generator starts, it takes a snapshot of the current
         * state of the line and the chip's position, and uses it to compute the generated script."* What the line was
         * when the run took its snapshot, besides the state: read in place of the reducer's live seams. Null outside a
         * run's snapshot (the journey's unroll, a test).
         */
        val line: PlanLine? = null,
    ) : SchedulerIntent

    /**
     * What a run's snapshot holds of the line beside the state (`docs/invariants/scheduler.md` § *The run's snapshot*):
     * the reducer's seams as they read when the run took it.
     */
    data class PlanLine(
        val frozenBreaks: org.example.project.scheduler.domain.FrozenScreenBreaks?,
        val tpMode: Int,
    )

    /**
     * `docs/scheduler/scheduler requirements.md`: *"when a new generated script is published, it is applied and doesn't
     * revert the display"*. A step of a run found on its snapshot ([before] → [after]) laid on the live state: what the
     * step changed of the generated panels, from [nowMillis] on — never behind the chip, and never over the live line's
     * own. Derived state only: never synced, never a History Unit.
     */
    data class PublishPlanStep(
        val before: SchedulerState,
        val after: SchedulerState,
        val nowMillis: Long,
        val generation: Long = 0L,
    ) : SchedulerIntent

    /**
     * `docs/invariants/scheduler.md` § *One device plans*: re-plan at [nowMillis] by taking the set of rules the
     * account's elected device returned instead of searching — its [placements] out to [horizonMillis], and the
     * repeating part past them ([cycle]). Everything else a re-plan does still happens here (the advance, this
     * device's own sleep windows, breaks and periods, the elapsed head), and the placements are laid through this
     * device's own environment, so a stretch nobody may run in here is never given to a task.
     *
     * Derived state only, like [RefreshSchedule]: never a syncable change, never a History Unit.
     */
    data class AdoptScheduleRules(
        val nowMillis: Long,
        val placements: List<org.example.project.scheduler.model.RulePlacement>,
        val cycle: org.example.project.scheduler.model.ScheduleCycle?,
        val horizonMillis: Long,
        /**
         * this device already holds a plan for these very
         * rules, so what it has materialized is definitive — keep it, and lay the rules only past it. False when the
         * plan held answers other rules (a rule change): nothing of it is definitive for these.
         */
        val keepHead: Boolean = false,
        /**
         * As [RefreshSchedule.generation]. A NEGATIVE one is a re-lay on a HELD state
         * (`docs/scheduler/scheduler requirements.md` § *anticipating changes*, `SchedulerEngine.planHeld`): nobody's set
         * of rules yet, so the run is neither recorded nor published, and the engine may abandon it.
         */
        val generation: Long = 0L,
    ) : SchedulerIntent

    /**
     * PRD §9: the frequent tick — advance the schedule to [nowMillis] without refilling. Records the
     * elapsed period of any completed auto panel (and cuts the current one if its task was deleted or
     * gained a child), so the calendar stays truthful even while §7 auto-scheduling is off. Touches
     * only the history-excluded record / panel-progress state, so it is not undoable.
     */
    data class AdvanceSchedule(
        val nowMillis: Long,
    ) : SchedulerIntent

    /** The app's global volume ([SchedulerState.soundVolume]), clamped to `0..1`. Persisted; one History Unit. */
    data class SetSoundVolume(
        val volume: Double,
    ) : SchedulerIntent

    /** PRD §7 Automatic Schedule Switch: enable/disable auto-scheduling. Persisted; one History Unit. */
    data class SetAutomaticSchedule(
        val enabled: Boolean,
    ) : SchedulerIntent

    /**
     * `docs/scheduler/default constraints and optimization goals.md`: one of the user's modes switched on or off, from now on. An edit of the
     * user's like any other: *"Edits from the user (including mode switches) win over what is on the line."* Persisted; one History Unit.
     */
    data class SetLineMode(
        val mode: org.example.project.scheduler.domain.LineMode,
        val on: Boolean,
    ) : SchedulerIntent

    /**
     * What switching [mode] on (or off: not [on]) does to the other modes: on, off, or — absent from [does] — nothing. Null: the default
     * again. Persisted and synced; one History Unit.
     */
    data class SetModeAction(
        val mode: org.example.project.scheduler.domain.LineMode,
        val on: Boolean,
        val does: Map<org.example.project.scheduler.domain.LineMode, Boolean>?,
    ) : SchedulerIntent

    /**
     * PRD §7 **"Switch task"** — the lateral-menu button and its system-wide `Ctrl+Shift+Alt+Z` chord: the
     * task the now-line sits on at [nowMillis] is refused there, so the plan starts a *different* one from
     * [nowMillis] on.
     *
     * Lays the **alternative** the rules name at the line on `[now line, now line + d]`
     * ([org.example.project.scheduler.domain.SchedulerDomain.ALTERNATIVE_SCHEDULE_MILLIS]) — a block placed by the user,
     * drawn with the blue outline and the check box — and re-plans on the spot,
     * rather than leaving it to [org.example.project.scheduler.domain.SchedulerDomain.schedulingSignature]:
     * the press IS the calculation event (the same reason `RemoveRecordPeriod` refills inside its own
     * reducer), and a marker in the signature would fire a second, *un*-refused re-plan the moment the marker
     * was spent. A no-op when the now-line is on no task at all, and no entry is laid when the refusal
     * changes nothing (the sole candidate in the period still runs — there is no task switched TO). The
     * markers are persisted + synced; the entry is an ordinary Calendar history unit.
     */
    data class ForceTaskSwitch(
        val nowMillis: Long,
        /**
         * § *Alternative Schedules*: who the rules name to run instead at [nowMillis], as the runtime's cursor holds it
         * (`RuleProgram.Cursor.alternative`) — has the press read
         * the rules rather than search the plan. Null: the reducer reads the panels itself (a shell with no engine).
         */
        val rules: RulesAlternative? = null,
    ) : SchedulerIntent

    /** The alternative the rules name at the line — [taskId] null where they name nobody. */
    data class RulesAlternative(val taskId: org.example.project.scheduler.model.TaskId?)

    /**
     * PRD §13 **"start this task now"** — the task cell's right-click menu: [taskId] must be the task the plan
     * places at the now-line.
     *
     * The mirror image of [ForceTaskSwitch], and recorded the same way: a standing
     * [org.example.project.scheduler.model.ForcedTaskStart] plus an immediate re-plan from inside its own
     * reducer, because the press IS the calculation event and a marker in
     * [org.example.project.scheduler.domain.SchedulerDomain.schedulingSignature] would fire a second,
     * *un*-asked re-plan the moment it was spent. Unlike the menu's "copy" this names ONE task however many
     * cells are selected — "start *this* task" has no meaning for a block. A task that is not a schedulable
     * leaf is a no-op (a parent task is a grouping and is never placed). The instant is the reducer's clock,
     * like the other user-authored edits that re-plan on the spot.
     *
     * It also lays the **switch entry** — an epsilon-long block on [taskId], placed by the user, pinned so
     * the re-plan that follows works around it rather than over it. How LONG the task then runs is the
     * scheduler's answer, not this intent's: the marker takes the first slot after the seed and the walk
     * floors that slot at the task's minimum. The markers are persisted + synced; the
     * entry is an ordinary Calendar history unit.
     */
    data class ForceTaskStart(
        val taskId: TaskId,
    ) : SchedulerIntent

    /**
     * User rule 2026-10-06: the balance of the score's two criteria ([SchedulerState.minimumTimeWeight]), kept in its
     * bounds — an account setting: persisted and synced, one History Unit; the plan is made again under it.
     */
    data class SetMinimumTimeWeight(val weight: Double) : SchedulerIntent

    /**
     * The user's rules in the formal syntax ([SchedulerState.userRules], `UserRules`). A set the app refuses (R71: it
     * does not parse, names an element the app cannot place, or no line satisfies it) is not stored: the rules stay as
     * they were and the notice says why ([SchedulerState.categoryRuleError], the one notice of a refused edit).
     */
    data class SetUserRules(val text: String) : SchedulerIntent

    /**
     * User rule 2026-11-03: the memory limits of the Settings page — the project database's (an account setting, synced,
     * clamped to a tenth of the free tier) and this device's (this device's setting). A null leaves that one as it is.
     */
    data class SetDatabaseLimits(val serverBytes: Long? = null, val deviceBytes: Long? = null) : SchedulerIntent

    /**
     * User rule 2026-11-18: `q`, the allocated resources quantity ([SchedulerState.planResources]), kept in [0, 1] — this
     * device's own setting: persisted, never synced, one History Unit. Null (or NaN) gives it back to the device's
     * automatic one (`DevicePlanResources`, user rule 2026-11-30).
     */
    data class SetPlanResources(val q: Double?) : SchedulerIntent

    /** User rule 2026-10-18: every sound of the app off on this device ([SchedulerState.soundMuted]) — never synced, one History Unit. */
    data class SetSoundMuted(val muted: Boolean) : SchedulerIntent

    /** [SchedulerState.popupsFarFromBottomRight] — never synced, one History Unit. */
    data class SetPopupsFarFromBottomRight(val on: Boolean) : SchedulerIntent

    /**
     * PRD §15 Screen breaks: show/hide the screen breaks on the calendar (a cosmetic display preference). Hiding
     * does not touch the schedule or notifications. Persisted; one History Unit.
     */
    data class SetShowScreenBreaks(
        val show: Boolean,
    ) : SchedulerIntent

    /**
     * PRD §14 Reminders: show/hide the reminder tags on the calendar (a cosmetic display preference). Hiding
     * does not touch the chores or their scheduling/checked state. Persisted; one History Unit.
     */
    data class SetShowReminders(
        val show: Boolean,
    ) : SchedulerIntent

    /**
     * PRD §8: put the calendar in its Day display mode ([dayMode]) or back in the Week one — a display
     * preference of this device. Persisted; never synced; one History Unit.
     */
    data class SetCalendarDayMode(
        val dayMode: Boolean,
    ) : SchedulerIntent

    /**
     * PRD §11/§15: enable/disable the app's VOICE — the spoken half of every notification it posts (see
     * [org.example.project.scheduler.state.SchedulerState.notificationVoiceEnabled]). Persisted; not
     * undoable; does not touch the schedule, and leaves the notifications themselves posting.
     */
    data class SetNotificationVoice(
        val enabled: Boolean,
    ) : SchedulerIntent

    /**
     * PRD §11 Notifications: turn the app's system notifications on/off — the lateral menu's **Notifications**
     * switch and the `Ctrl+Shift+Alt+N` chord, which are the same lever from two places.
     *
     * Silences what the app *posts* and nothing else: the notification log keeps every entry (so the History
     * window's Notifications column is unchanged), the voice has its own switch too, and the schedule is
     * untouched. See [org.example.project.scheduler.state.SchedulerState.notificationsEnabled]. Persisted +
     * synced; one History Unit.
     */
    data class SetNotificationsEnabled(
        val enabled: Boolean,
    ) : SchedulerIntent

    /**
     * PRD §4 **Default sub-tree**: run [inner] against the *template* instead of the live tree.
     *
     * The "Default sub-tree" window (§7) draws the template with the task tree's own component, so it emits
     * the task tree's own intents — `ClickCell`, `SetCellTitle`, `ToggleExpand`, `Copy`, `Paste`, the lot.
     * This wrapper is what points them at the template: the reducer projects the template into a state
     * ([org.example.project.scheduler.state.projectDefaultSubtree]), reduces [inner] there, and folds the
     * result back. Every live-tree field is left exactly as it was, so nothing done in the window can reach
     * the real tree.
     *
     * The whole thing lands as **one** Main history unit, like a task-tree switch — so one Ctrl+Z undoes one
     * gesture in the window, not the handful of inner units the reducer would otherwise have recorded.
     *
     * Authoritative — persisted and synced; it never re-plans (the template is not part of
     * [org.example.project.scheduler.domain.SchedulerDomain.schedulingSignature]: nothing is scheduled until
     * it is applied to a real cell).
     */
    data class InDefaultSubtree(
        val inner: SchedulerIntent,
        /** The section of a Search window the template's tree is drawn in: whose selected cells it reads and writes. */
        val section: String = "",
    ) : SchedulerIntent

    /**
     * PRD §4: flip one template row's switch — on (the row mints a brand new task each graft) or off (every
     * cell built from the row mirrors the task the row points at). Carried separately from [InDefaultSubtree]
     * because it edits the template's own metadata rather than its tree.
     */
    data class SetDefaultSubtreeCellBound(
        val cellId: org.example.project.scheduler.model.CellId,
        val bound: Boolean,
    ) : SchedulerIntent

    /**
     * PRD §7 *Search*: rename the task [taskId] to [title] — a task row of the Search window leaving its
     * rename-only Edit Mode. Task-level, not cell-level: the row may name a task no cell holds (cut from the
     * tree and kept by the timeline, or only in a stored task tree), and renaming never touches its sub-tree.
     * One undoable Main unit; a blank [title] is refused (a blank title is how a CELL deletes, and this is not a
     * cell). See [org.example.project.scheduler.domain.SchedulerDomain.withTaskRenamed].
     */
    data class RenameTask(val taskId: TaskId, val title: String) : SchedulerIntent

    /**
     * PRD §7 *Search*: [inner], raised by the sub-tree an expanded task row of the Search window shows, run
     * against that sub-tree — the live tree re-rooted at [listId] (the task's own sub-list) with the Search
     * window's own expansion, selection and edit session ([projectSearchSubtree]). The cells are the live
     * tree's, so an edit there is an edit to the tree: one Main unit.
     *
     * [readOnly] is the sub-tree of a task **cut from the tree and kept by the timeline**, which the user may
     * look through but not modify: the reducer refuses every gesture there that would change the tree, and
     * Edit Mode — the only view-state change that exists to make one.
     */
    data class InSearchSubtree(
        val inner: SchedulerIntent,
        val listId: CellListId,
        val readOnly: Boolean,
        /** The Search window the sub-tree is drawn in, by id: whose open cells it reads and writes ([SchedulerState.searchExpanded]). */
        val window: String = "",
        /** The section it is drawn in: whose selected cells it reads and writes ([SchedulerState.searchSelections]). */
        val section: String = window,
    ) : SchedulerIntent

    /**
     * docs/general/window_row.md § *Row selection*: no cell of a tree drawn in the section [section] is selected any more — a click in it
     * but in no row, or on a row that is no such cell ([SchedulerState.searchSelections]). View state: no History Unit.
     */
    data class EndSearchSelection(val section: String) : SchedulerIntent

    /**
     * Anomaly 2026-11-19: the cells open in the sub-trees of the Search window [window], as that window opens with them —
     * its kept open rows (after a restart, or from the menu button that opened it), or none. View state: no History Unit.
     */
    data class SetSearchExpanded(val window: String, val cells: Set<CellId>) : SchedulerIntent

    /**
     * PRD §4/§7: turn the default-sub-tree policy on/off (the switch left of the lateral-menu button). Off
     * means new cells are created bare, exactly as before the feature existed; the template itself is kept
     * either way. Persisted + synced; one History Unit.
     */
    data class SetDefaultSubtreeEnabled(
        val enabled: Boolean,
    ) : SchedulerIntent

    /**
     * PRD §7/§13 cell contextual menu **"add default sub-tree"**: apply the template on demand under the
     * **leaves** of the sub-trees [cellIds] root — a cell that parents nothing being its own leaf. A template
     * says how a piece of work breaks down, so asking for it on a cell that is already broken down asks for
     * it on the pieces, not for a second copy of it beside them.
     *
     * Deliberately independent of the [SetDefaultSubtreeEnabled] switch (that switch governs the *automatic*
     * graft; asking for it explicitly is always an answer) and, unlike the graft, it does not care whether
     * the task is new. One undoable Main history unit for the whole set, and every cell walked is expanded so
     * the rows — which land at the bottom of the sub-tree — are actually visible.
     */
    data class AddDefaultSubtree(
        val cellIds: List<CellId>,
    ) : SchedulerIntent

    /**
     * Sets the user's sleep schedule (wake/goal/duration). The scheduler then leaves the nightly sleep
     * window empty. [todayEpochDay] anchors the 15-min-per-2-days wake drift at the current local day when
     * a goal different from the current wake is set. Persisted; recorded as an undoable Main History Unit
     * (shows in the History window, [SleepDelta]); triggers a schedule refill.
     */
    data class SetSleepSchedule(
        val sleep: org.example.project.scheduler.model.SleepSchedule,
        val todayEpochDay: Long,
    ) : SchedulerIntent

    /**
     * Sleep/Work toggle (left-menu control): set the next scheduled wake instant (epoch millis) when the user
     * presses **Sleep**, or `null` when they press **Work** (or the wake instant lapses on launch). Persisted +
     * synced (authoritative); one History Unit when the user presses it ([byUser]); does not touch the schedule. The ViewModel also mirrors the mode to
     * the `account_state` table so the server cron (`tick_pause_cues()`) can suppress the pause-end cue while
     * sleeping.
     */
    data class SetSleepMode(
        val sleepingUntilMillis: Long?,
        /** The Sleep / Work button, a History Unit. The wake instant lapsing is the app's, and is none. */
        val byUser: Boolean = false,
    ) : SchedulerIntent

    /**
     * PRD §9/§17 past sleep: materialize the given elapsed spans — scheduled sleep windows the engine found
     * were no-screen/inactive periods — as persisted "Sleep" panels (so past sleep is a recorded fact, not a
     * retroactive projection of the schedule). Dispatched by the engine, which owns the derived inactivity;
     * the reducer skips spans an existing materialized Sleep panel already covers and drops sub-minute
     * slivers. Not undoable and, like the record bank, not a syncable change on its own.
     */
    data class MaterializePastSleep(
        val ranges: List<org.example.project.scheduler.model.TaskTimeRange>,
    ) : SchedulerIntent

    /**
     * `docs/scheduler/`: what the modes and the locks left behind the chip, learnt after the line went there (another device's
     * locks, its switches). A task that needs a screen is only where there is "exhausting the eyes": the work recorded for one over
     * [withoutEyes] goes, and any over [withoutTask]. Not undoable, like the record bank; it asks for a new plan where it removed
     * something.
     */
    data class RemoveWorkTheModesRefused(
        val withoutEyes: List<org.example.project.scheduler.model.TaskTimeRange>,
        val withoutTask: List<org.example.project.scheduler.model.TaskTimeRange> = emptyList(),
    ) : SchedulerIntent

    /**
     * *"Mode rules win over user edits"* (`docs/scheduler/scheduler requirements.md`): the chip, at [atMillis] in [mode], against the user's blocks
     * there ([org.example.project.scheduler.domain.ModesOverBlocks]). Those the mode refuses are under a "no B" from there on; one a mode
     * laid before that nothing asks for any more ends there. Not undoable: no edit of the user's.
     */
    data class ModesOverBlocksAt(val atMillis: Long, val mode: Int) : SchedulerIntent

    /**
     * [initialText] non-null when entering via typing (replaces cell content with first keystroke).
     *
     * [mode] forces the session's Edit Mode instead of letting it open on PRD §4's default (Change Task).
     * Null, the default, everywhere in the app.
     */
    data class BeginEdit(
        val cellId: CellId,
        val initialText: String? = null,
        val mode: CellEditMode? = null,
    ) : SchedulerIntent

    data class UpdateEditText(val text: String) : SchedulerIntent

    data class SetEditMode(val mode: CellEditMode) : SchedulerIntent

    data class PickTaskFromMenu(val taskId: TaskId) : SchedulerIntent

    data object SelectCreateAssignTask : SchedulerIntent

    data class PickTitleSuggestion(val title: String) : SchedulerIntent

    data object CancelEdit : SchedulerIntent

    data class NavigateSelection(
        val direction: SelectionNavigate,
        /** Shift+Direction expands a visible range from [SchedulerSelection.rangeAnchor] or main. */
        val shift: Boolean = false,
    ) : SchedulerIntent

    data class CycleMainSelection(val forward: Boolean) : SchedulerIntent

    /** Tab on a single selected cell: expand and focus the first child when populated. */
    data object SelectFirstChild : SchedulerIntent

    /** PRD §3: Ctrl+A selects every visible (selectable) cell. */
    data object SelectAllVisibleCells : SchedulerIntent

    /**
     * PRD §8 "go to task tree": bring a cell **on screen** and select it — every ancestor along [ancestors]
     * (outermost first, as [org.example.project.scheduler.domain.SchedulerDomain.firstTaskOccurrence] records
     * them) is expanded in one history unit, so a jump never buries Ctrl+Z under a pile of expand/collapse units.
     *
     * The last ancestor is the occurrence the row is rendered under, which is what the selection's
     * `renderVia` is set to — a mirrored cell must highlight in the copy the jump navigated to, not in
     * some other one.
     */
    data class RevealCell(
        val cellId: CellId,
        val ancestors: List<CellId> = emptyList(),
    ) : SchedulerIntent

    /**
     * PRD §4/§13 Copy (Ctrl+C): write the selected cells' **task ids** to the (system) clipboard, in the bare
     * reference shape ([org.example.project.scheduler.domain.SchedulerDomain.TASK_ID_REFERENCE_PREFIX]) that
     * a paste turns back into "point that cell at this task". It is the same gesture as the §13 cell menu's
     * **"copy task id (ctrl c)"**, and it carries no title, no field and no child — a copy of a *task* is
     * what "deep copy" is for.
     */
    data object CopySelection : SchedulerIntent

    /**
     * PRD §4/§13 Cut (Ctrl+X): the **whole sub-tree** under the selected cells — the copy [CopySelection] used
     * to take — and then those cells emptied, one history unit, so a single Ctrl+Z puts the cut sub-tree back.
     * Unlike Ctrl+C it still carries the tasks themselves: a cut has to be able to put back what it deleted.
     */
    data object CutSelection : SchedulerIntent

    /**
     * PRD §13 deep copy: the account's one maximum depth (see [SchedulerState.deepCopyMaxDepth]), set from
     * the deep-copy window. Clamped into [org.example.project.scheduler.domain.SchedulerDomain.DEEP_COPY_DEPTH_RANGE]; one History Unit.
     */
    data class SetDeepCopyMaxDepth(val depth: Int) : SchedulerIntent

    data class SetDeepCopyUnlimited(val unlimited: Boolean) : SchedulerIntent

    /**
     * PRD §14/§18: the account's default configuration of a new alarm / timer / reminder, set from its "Default …"
     * window ([SchedulerState.newAlarmDefaults] …). Only the element's settings are kept; one History Unit.
     */
    data class SetNewAlarmDefaults(val defaults: org.example.project.scheduler.model.AlarmEntry) : SchedulerIntent

    data class SetNewTimerDefaults(val defaults: org.example.project.scheduler.model.TimerEntry) : SchedulerIntent

    /** User rule 2026-10-03: what a new quota starts with ([SchedulerState.newQuotaDefaults]) — the timers' rule. */
    data class SetNewQuotaDefaults(val defaults: org.example.project.scheduler.model.QuotaEntry) : SchedulerIntent

    /** User rule 2026-11-02: what a new workplace setup starts with ([SchedulerState.newWorkplaceDefaults]). */
    data class SetNewWorkplaceDefaults(val defaults: org.example.project.scheduler.domain.WorkplaceSetup) : SchedulerIntent

    data class SetNewReminderDefaults(val defaults: org.example.project.scheduler.model.ChoreEntry) : SchedulerIntent

    /** User rule 2026-10-18: when a new alarm / reminder is set ([SchedulerState.newAlarmTimes]) — its defaults' rule. */
    data class SetNewAlarmTimes(val times: org.example.project.scheduler.domain.NewElementTimes) : SchedulerIntent

    data class SetNewReminderTimes(val times: org.example.project.scheduler.domain.NewElementTimes) : SchedulerIntent

    /** User 2026-12-01: what a new task starts with ([SchedulerState.newTaskDefaults]) — its naming chain, its categories. */
    data class SetNewTaskDefaults(val defaults: org.example.project.scheduler.domain.NewTaskDefaults) : SchedulerIntent

    /**
     * User 2026-12-01: the categories of tasks the quotas carrying [categoryIds] progress on
     * ([org.example.project.scheduler.model.Category.quotasProgressOn]); empty: they gate none. A settings unit.
     */
    data class SetCategoryQuotasProgressOn(
        val categoryIds: List<org.example.project.scheduler.model.CategoryId>,
        val progressOn: List<org.example.project.scheduler.model.CategoryId>,
    ) : SchedulerIntent

    /**
     * User 2027-01-01: the quotas the tasks carrying [categoryIds] stop
     * ([org.example.project.scheduler.model.Category.stopsQuotas]); empty: none. A settings unit.
     */
    data class SetCategoryStopsQuotas(
        val categoryIds: List<org.example.project.scheduler.model.CategoryId>,
        val quotaIds: List<String>,
    ) : SchedulerIntent

    /**
     * PRD §13 deep copy: the account's three **what does a copy carry** switches (see
     * [org.example.project.scheduler.domain.SchedulerDomain.CopyOptions]), set from the deep-copy window
     * when it copies. Like the depth, one answer for the whole account and one History Unit.
     */
    data class SetCopyOptions(val options: org.example.project.scheduler.domain.SchedulerDomain.CopyOptions) :
        SchedulerIntent

    /**
     * PRD §7 Keyboard shortcuts: bind the system-wide [shortcut] to [binding], or — with [binding] null —
     * put it back to the chord it ships with
     * ([org.example.project.scheduler.platform.GlobalShortcut.defaultBinding]).
     *
     * Refused (a no-op) when
     * [org.example.project.scheduler.platform.GlobalShortcutBindings.rejection] has an answer: the window
     * shows that same sentence rather than dispatching, so the reducer's guard is the backstop and not the
     * user-facing check. An accepted rebinding is **one Undo/Redo unit** in the Main history.
     */
    data class SetGlobalShortcutBinding(
        val shortcut: org.example.project.scheduler.platform.GlobalShortcut,
        val binding: org.example.project.scheduler.platform.ShortcutBinding?,
    ) : SchedulerIntent

    /**
     * PRD §4 Paste: rebuild the tree structure serialized in [text] at the single selected cell — a
     * no-op unless [text] is in the app's tab-indented format.
     */
    data class PasteTree(val text: String) : SchedulerIntent

    /**
     * PRD §8 **"add…" / "edit…" window Save**: lay or re-lay every element the window holds, as **ONE
     * calendar delta**.
     *
     * The window puts several things on the calendar at once, and one Save must cost one Ctrl+Z. Dispatching
     * [AddTaskPanel], [AddRestrictivePeriod] and [AddReminder] in a loop would cost one per element — and
     * worse, each would resolve its overrides against a calendar the next one is about to change, so
     * undoing "add a period and the panel inside it" halfway leaves a state the user never saw. The reducer
     * folds the whole list through the override resolution and commits the panel list once.
     *
     * **Alarms are not in it**, and that is the rule rather than an omission: an alarm is not a panel, it is
     * a row of [SetAlarms] — a **Main** history unit, not a calendar one. So a Save spanning both costs one
     * Ctrl+Z *per undo stack it touched*, which is at most two, and each stack still undoes exactly what it
     * owns. Folding alarms in here would put a ring on the calendar's stack, where the one thing that could
     * undo it is a Ctrl+Z aimed at the calendar.
     *
     * A draft with a non-null [org.example.project.scheduler.domain.CalendarElements.Draft.existingId] is an
     * EDIT of that panel (the bounds/pins commit); one without is an ADD. A draft naming a panel that is
     * gone is skipped — the window may have been open while a sync removed it.
     */
    data class AddCalendarElements(
        val drafts: List<org.example.project.scheduler.domain.CalendarElements.Draft>,
    ) : SchedulerIntent

    /**
     * PRD §8 Manual add / edit window "save": add a user-authored panel (`auto = false`) with the
     * given task/title/bounds. [taskId] is null for a calendar-only "New task" (does NOT create a tree
     * task). [pinned] reflects the edit-window pin toggle. Recorded as a calendar delta.
     */
    data class AddTaskPanel(
        val taskId: TaskId?,
        val title: String,
        val startEpochMillis: Long,
        val endEpochMillis: Long,
        val pins: org.example.project.scheduler.model.PanelPins,
    ) : SchedulerIntent

    /**
     * PRD §8 contextual menu **"add"** → *restrictive period*: lay a user-authored period of [kind] over the
     * given span.
     *
     * `side-dev/README.md` § *Restrictive Period*: **a period is a start, an end and a KIND**, so ONE intent
     * lays every one of them — the two the menu used to name separately
     * ([org.example.project.scheduler.domain.PeriodKinds.NO_SCREEN],
     * [org.example.project.scheduler.domain.PeriodKinds.INACTIVITY]), PRD §17's `before bed`, and every kind the
     * account has defined. Two intents for two of the kinds was a funnel with an exception list: a third kind
     * had no way onto the calendar at all, and the two copies of the lay/trim/strip sequence were free to
     * drift.
     *
     * What the period then DOES is read from the kind alone, through each task's resilience to it: the task
     * panels it overlaps are trimmed/deleted where that resilience is `0` (screen-override resolution), the
     * §9 fill places only the tasks it leaves above zero inside it, and the work banked under its elapsed
     * part is stripped for exactly the tasks it refuses. Undoable calendar delta.
     */
    data class AddRestrictivePeriod(
        val kind: String,
        val startEpochMillis: Long,
        val endEpochMillis: Long,
        /** `docs/scheduler/scheduler requirements.md`: the period recurs every this many days ([PanelRepeat]); 0 lays it once. */
        val repeatEveryDays: Int = 0,
    ) : SchedulerIntent

    /**
     * PRD §8 edit window / drag / resize commit: replace a panel's task/title/bounds and [pinned] state
     * (the edit-window pin toggle). Editing turns an auto panel into a user-authored one (re-id'd into
     * the persistent `panel/{n}` namespace). [taskId] is null for a calendar-only "New task". Recorded
     * as a calendar delta.
     */
    data class UpdateTaskPanel(
        val id: String,
        val taskId: TaskId?,
        val title: String,
        val startEpochMillis: Long,
        val endEpochMillis: Long,
        val pins: org.example.project.scheduler.model.PanelPins,
        /** PRD §8 Overlap Mode: keep the raw (possibly overlapping) bounds and seed the panel to 1/n. */
        val allowOverlap: Boolean = false,
        /**
         * `docs/scheduler/scheduler requirements.md`: how often the panel recurs, in days ([PanelRepeat]) — 0 to stop it
         * recurring, null to keep whatever it does (a drag never changes a pattern). An [id] of a derived
         * occurrence takes that occurrence OUT of its pattern (`docs/scheduler_input_requirements.md`: the pattern
         * gets an exception and the occurrence is a panel of the user's); with another cadence it edits the pattern.
         */
        val repeatEveryDays: Int? = null,
    ) : SchedulerIntent

    /** [RemoveTaskPanels] of one block. */
    data class RemoveTaskPanel(
        val id: String,
    ) : SchedulerIntent

    /**
     * `docs/scheduler/calendar requirements.md`: *"If the user wants to remove B at [20, 70], under the hood it actually doesn't
     * remove B but places a period x outlined in blue with 'x -> no B'"* — for each block [ids] name (a panel, or an occurrence
     * of a repeating one) and each interval of [others], in one undoable unit of the calendar.
     */
    data class RemoveTaskPanels(
        val ids: List<String>,
        val others: List<LineInterval> = emptyList(),
    ) : SchedulerIntent

    /**
     * An interval of an element of the line that no panel of the state holds: the work done of [taskId], or a period of [kind]
     * — a night of the Sleep schedule however far, a screen break taken or to come, an empty stretch. [origin]: the id of the
     * occurrence it is of a pattern (`sleep/<day>`, `before-bed/<day>`).
     */
    data class LineInterval(
        val taskId: TaskId?,
        val kind: String,
        val startEpochMillis: Long,
        val endEpochMillis: Long,
        val origin: String = "",
    )

    /**
     * PRD §8 edit / drag / resize commit on a *merged* calendar block (consecutive same-task panels
     * shown as one): drop all of [removeIds] and lay down a single user-authored panel with the given
     * task/title/bounds/[pinned] — so interacting with the merged block treats the whole visible span as
     * one decision. The result is normalized with the same-task merge on commit. Recorded as one delta.
     */
    /**
     * `docs/scheduler/calendar requirements.md` § *Drag in the calendar*: *"at each now position of the mouse is placed a
     * period that forbids this element where it was before the drag and it now isn't, and everywhere else the held block has
     * been it is simply removing the element"*.
     *
     * [move] puts the block where the hand released it; [from] is where it stood before the drag. The result: [move], and
     * a period "x -> no A" over what [from] covers outside the released span. Where the hand went in between leaves nothing.
     */
    data class DragBlock(
        val move: SchedulerIntent,
        val from: org.example.project.scheduler.model.TaskTimeRange,
    ) : SchedulerIntent

    /**
     * `docs/scheduler/calendar requirements.md` § *Drag in the calendar*: **one drag, one history unit** — [moves] is what
     * its release does (a move per block held, the widths of a side). [rewrites] names the unit the drag already has:
     * *"When the user checks or unchecks in P, the drag the user did is rewritten in history (even the history units)"* —
     * that unit is taken back and the moves are recorded IN IT, at its own place and time. No [moves]: it is taken back
     * alone, left undone. A unit the history no longer holds is not rewritten: nothing happens.
     */
    data class RecordDrag(val moves: List<SchedulerIntent>, val rewrites: HistoryUnitId? = null) : SchedulerIntent

    data class ReplaceTaskPanels(
        val removeIds: List<String>,
        val taskId: TaskId?,
        val title: String,
        val startEpochMillis: Long,
        val endEpochMillis: Long,
        val pins: org.example.project.scheduler.model.PanelPins,
        /** PRD §8 Overlap Mode: keep the raw (possibly overlapping) bounds and seed the panel to 1/n. */
        val allowOverlap: Boolean = false,
    ) : SchedulerIntent

    /**
     * PRD §8 Overlap Mode: set the horizontal [TaskPanel.layoutWeight] of one or more panels (by id) —
     * dispatched when the user drags a vertical edge between two overlapping panels to re-divide their
     * shared width. Recorded as a calendar delta so it is undoable.
     */
    data class SetPanelWeights(val weights: Map<String, Double>) : SchedulerIntent

    /**
     * `docs/scheduler/scheduler requirements.md`: an interval of an element has a percentage. The percentage
     * ([org.example.project.scheduler.model.TaskPanel.presence], a fraction in `(0, 1]`) of one or more task panels by
     * id; null takes the statement off.
     */
    data class SetPanelPresence(val presences: Map<String, Double?>) : SchedulerIntent

    /**
     * `docs/scheduler/calendar requirements.md`: *"Any interval of element can be associated with a category."* Gives
     * [categoryId] to the intervals [panelIds] ([on]) or takes it off them ([TaskPanel.categoryIds]). An edit of each
     * interval: *"When a user edits an interval of an element, it becomes outlined in blue"* — one the generated script
     * placed, or one the user unpinned, is the user's and pinned from then on. One calendar unit.
     *
     * A later occurrence of a repeating block named in [panelIds] is taken out of its pattern where it stands, in the
     * same unit. [adopt]: the intervals the state holds no panel of — a night of the Sleep schedule, its
     * hour before bed ([PlaceDerivedPeriod] over its own span, as a drag of it does), a past run ([PinRecordAsPanel], same
     * span); the panel that takes its place is
     * given the category too. A unit for each, then the category's.
     */
    data class SetPanelsCategory(
        val panelIds: List<String>,
        val categoryId: org.example.project.scheduler.model.CategoryId,
        val on: Boolean,
        val adopt: List<SchedulerIntent> = emptyList(),
    ) : SchedulerIntent

    /** [RemoveTaskPanels] of the work done of [taskId] over `[startEpochMillis, endEpochMillis]`. */
    data class RemoveRecordPeriod(
        val taskId: TaskId,
        val startEpochMillis: Long,
        val endEpochMillis: Long,
    ) : SchedulerIntent

    /**
     * User 2026-12-22 (*"Remove every task in the past"*): all the work recorded before [nowMillis] and every task's block
     * that ended by then leave, in one unit. The nights, periods, breaks and reminders stay.
     */
    data class RemovePastTasks(val nowMillis: Long) : SchedulerIntent

    /**
     * PRD §8 (uniform blocks): convert an auto task-record period into a user-authored panel. Removes
     * the `[recordStartEpochMillis, recordEndEpochMillis]` range from [recordTaskId]'s record and adds
     * a panel with the given task/title/bounds and [pinned] state.
     */
    data class PinRecordAsPanel(
        val recordTaskId: TaskId,
        val recordStartEpochMillis: Long,
        val recordEndEpochMillis: Long,
        val taskId: TaskId?,
        val title: String,
        val startEpochMillis: Long,
        val endEpochMillis: Long,
        val pins: org.example.project.scheduler.model.PanelPins,
        /** PRD §8 Overlap Mode: keep the raw (possibly overlapping) bounds and seed the panel to 1/n. */
        val allowOverlap: Boolean = false,
    ) : SchedulerIntent

    /**
     * PRD §7 window navigation: move focus to [window] — any window of the app — and to its copy [instance]
     * (`""` for the window itself, `"#2"` for a copy). Recorded as a WindowNav History Unit, which
     * `Shift+Alt+arrows` walks (PRD §5).
     */
    data class FocusWindow(val window: HistoryWindow, val instance: String = "") : SchedulerIntent

    /**
     * PRD §5/§7: shorthand for focusing the calendar (true) or returning focus to the task tree (false);
     * delegates to [FocusWindow].
     */
    data class SetCalendarFocus(val focused: Boolean) : SchedulerIntent

    /**
     * PRD §8 Overlap Mode: toggle "allow overlap" for the next calendar move/resize (pressing `O` while
     * the calendar is focused). Transient — not undoable.
     */
    data object ToggleCalendarOverlap : SchedulerIntent

    /**
     * Append a posted notification's text to the local-only diagnostic log shown in the History Manager's
     * Notifications column. Dispatched by [org.example.project.scheduler.engine.SchedulerEngine.notifyUser]
     * every time a system notification is shown. Non-syncing (derived, per-device) and capped at
     * [org.example.project.scheduler.state.SchedulerState.MAX_NOTIFICATION_LOG] — a **rolling tail**, so a
     * full log evicts its oldest entry rather than refusing the new one. [cue] is the bundled recording it was
     * spoken with, if any ([org.example.project.scheduler.state.NotificationLogEntry.cue]).
     */
    data class RecordNotification(
        val title: String,
        val message: String,
        val timeMillis: Long,
        val cue: org.example.project.scheduler.platform.VoiceCue? = null,
        /** Its own spoken sentence, if any ([org.example.project.scheduler.state.NotificationLogEntry.spoken]). */
        val spoken: String? = null,
    ) : SchedulerIntent

    /**
     * Append one completed Supabase HTTP call to the local-only diagnostic log shown in the History Manager's
     * **Supabase usage** column. Dispatched by [org.example.project.scheduler.ui.TaskSchedulerViewModel] as it
     * collects [org.example.project.scheduler.sync.RemoteSnapshotClient.usageEvents]. Non-syncing (derived,
     * per-device); a rolling tail capped at
     * [org.example.project.scheduler.state.SchedulerState.MAX_SUPABASE_USAGE_LOG].
     */
    /**
     * `docs/invariants/persistence.md` § *One history, per-device undo*: take in the History Units another device of
     * the account made or changed ([units], per category name) and forget the redo branches it discarded
     * ([dropped], identities per category name). Their changes arrive with the state's own rows; what those rows cannot say —
     * which edits of a block still stand where both devices took some back — is read from the history
     * ([EditsStillMade.readAgain]). Not a History Unit.
     */
    data class MergePeerHistory(
        val units: Map<String, List<HistoryUnit>>,
        val dropped: Map<String, Set<Pair<String, Long>>> = emptyMap(),
    ) : SchedulerIntent

    /**
     * `sync-and-accounts.md` § *Signing in from a guest account asks*: add what the guest account [guestId] held
     * ([guestPayload]) to the account signed in to ([org.example.project.scheduler.sync.DeviceData.into]). Synced like an
     * edit; not a History Unit.
     */
    data class AddDeviceData(val guestPayload: String, val guestId: String, val fresh: SchedulerState) : SchedulerIntent

    data class RecordSupabaseUsage(
        val resource: String,
        val operation: String,
        val requestBytes: Long,
        val responseBytes: Long,
        val status: Int,
        val timeMillis: Long,
    ) : SchedulerIntent

    /**
     * Ctrl+Z / Ctrl+Y — undo/redo the **changes made in the focused window** (the Edit Mode session's own stack
     * while one is open). PRD §5.
     */
    data object Undo : SchedulerIntent
    data object Redo : SchedulerIntent

    /**
     * Ctrl+Shift+Z / Ctrl+Shift+Y — undo/redo **every change**, whatever window it was made in, the left-side menu's
     * and the window bar's included (user rule 2026-11-12). A unit a window's own Ctrl+Z already undid is skipped.
     */
    data object UndoAll : SchedulerIntent
    data object RedoAll : SchedulerIntent

    /** Alt+Left / Alt+Right — undo/redo the **selections of the focused window** (PRD §5). */
    data object UndoSelection : SchedulerIntent
    data object RedoSelection : SchedulerIntent

    /**
     * Shift+Alt+Left / Shift+Alt+Right — undo/redo **every position**: each selection of every window and each
     * move of the focus between windows, in the order they happened (PRD §5). Walking a focus move back
     * refocuses the window it left.
     */
    data object UndoPosition : SchedulerIntent
    data object RedoPosition : SchedulerIntent

    /**
     * Ctrl+Page Up / Ctrl+Page Down — undo/redo **the moves of the focus between windows** alone, as Ctrl+Z / Ctrl+Y
     * do the changes (user rule 2026-10-15). Walking a move back refocuses the window it left.
     */
    data object UndoFocus : SchedulerIntent
    data object RedoFocus : SchedulerIntent

    /**
     * PRD §5: the selection of a window not drawn as a tree ([SchedulerState.windowSelections]) — the Search
     * window's row, the Task trees window's open entry. [key] null = nothing selected. [record] false is a
     * reset the window makes on its own (a new search starts on its first row), which is not a position the
     * user took and records no unit.
     */
    data class SelectInWindow(
        val window: HistoryWindow,
        val instance: String,
        val key: String?,
        val record: Boolean = true,
    ) : SchedulerIntent
}

