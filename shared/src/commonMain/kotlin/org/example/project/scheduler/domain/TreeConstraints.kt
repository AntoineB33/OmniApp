package org.example.project.scheduler.domain

import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerState

/**
 * **The constraints a task tree puts on the line** (`docs/general/default behaviors.md`: *"P needs at least one of its
 * children, and T needs one of its parents"* — `B -> A, C -> A, A -> B or C`; the root of all task trees *"is the
 * exception that doesn't appear in the constraints"*).
 *
 * Only a leaf is ever planned, so on a plan alone they hold by themselves: a task with sub-tasks is on the line exactly
 * where one of them is. They have something to say where the user, or a rule of theirs, names the task itself:
 *
 * - it must be there (its block, laid before it had sub-tasks): one of the leaves under it must be ([leavesUnder],
 *   [OnlyTasks]);
 * - it must not (its removal, `no "A"`): neither may what is under it and under no other task that may ([goneWith]).
 */
object TreeConstraints {
    /** The tasks that stand for [taskId] on the line: itself when it is a leaf, else every leaf under it the plan may lay. */
    fun leavesUnder(state: SchedulerState, taskId: TaskId): Set<TaskId> =
        if (SchedulerDomain.isLeafTask(state, taskId)) setOf(taskId)
        else subtree(state, taskId).filterTo(LinkedHashSet()) {
            it != taskId && SchedulerDomain.isPlaceableTask(state, it) && state.tasks[it]?.title?.isNotBlank() == true
        }

    /**
     * Whether [a] and [b] cannot be on the line together: two of one category sub-list, or under two of one, neither under the other
     * (user 2026-12-28: tasks in no sub-list *"can overlap"*). A task that is nowhere is kept from all others, as is a block of no task.
     */
    fun apart(state: SchedulerState, a: TaskId?, b: TaskId?): Boolean =
        if (a != null && b != null && TaskLanes.any(state)) TaskLanes.of(state)!!.apart(a, b)
        else a == null || b == null ||
            (a != b && !(SchedulerDomain.taskHasCells(state, a) && SchedulerDomain.taskHasCells(state, b)))

    private fun subtree(state: SchedulerState, taskId: TaskId): Set<TaskId> =
        TaskLanes.of(state)?.subtree(taskId) ?: SchedulerDomain.structuralSubtreeTaskIds(state, taskId)

    /** The tasks each task has in its sub-list, by the live lists (as [SchedulerDomain.structuralSubtreeTaskIds] reads them). */
    private fun childrenOf(state: SchedulerState, taskId: TaskId): List<TaskId> =
        state.tasks[taskId]?.childListId?.let { state.lists[it] }?.cellIds.orEmpty().mapNotNull { state.cells[it]?.taskId }

    private class Above(val lists: Any, val cells: Any, val tasks: Any, val parents: Map<TaskId, Set<TaskId>>, val first: Set<TaskId>)

    private var above: Above? = null

    /** The tasks each task is directly under, in the tree's reading order, and those of the first level. */
    private fun aboveOf(state: SchedulerState): Above {
        above?.let { if (it.lists === state.lists && it.cells === state.cells && it.tasks === state.tasks) return it }
        val parents = HashMap<TaskId, LinkedHashSet<TaskId>>()
        val first = state.lists[state.rootListId]?.cellIds.orEmpty().mapNotNullTo(LinkedHashSet()) { state.cells[it]?.taskId }
        val seen = HashSet<TaskId>()
        val open = ArrayDeque<Pair<TaskId, Iterator<TaskId>>>()
        for (top in first) {
            if (!seen.add(top)) continue
            open.addLast(top to childrenOf(state, top).iterator())
            while (open.isNotEmpty()) {
                val (parent, rest) = open.last()
                if (!rest.hasNext()) {
                    open.removeLast()
                    continue
                }
                val task = rest.next()
                parents.getOrPut(task) { LinkedHashSet() } += parent
                if (seen.add(task)) open.addLast(task to childrenOf(state, task).iterator())
            }
        }
        return Above(state.lists, state.cells, state.tasks, parents, first).also { above = it }
    }

    /**
     * The tasks that are on the line with [taskId] because it is (*"T needs one of its parents"*, and that one one of its
     * own): one set for each way up the tree, the first in its reading order first (the leftmost operand of `T -> P1 or
     * P2`), [WAYS_UP] at most. A task of the first level needs nobody, nor does a task in no tree.
     */
    fun waysUp(state: SchedulerState, taskId: TaskId): List<Set<TaskId>> {
        val above = aboveOf(state)
        fun ways(id: TaskId, below: Set<TaskId>): Sequence<Set<TaskId>> {
            val parents = above.parents[id]
            if (id in above.first || parents == null) return sequenceOf(emptySet())
            return parents.asSequence().filter { it !in below }.flatMap { p -> ways(p, below + p).map { it + p } }
        }
        val byCategory = TaskLanes.of(state)?.let { lanes -> lanes.groupings.filterTo(HashSet()) { it != taskId && taskId in lanes.subtree(it) } }.orEmpty()
        return ways(taskId, setOf(taskId)).take(WAYS_UP).toList().ifEmpty { listOf(emptySet()) }.let { ways -> if (byCategory.isEmpty()) ways else ways.map { it + byCategory } }
    }

    /** How many ways up the tree a task is read on ([waysUp]). */
    private const val WAYS_UP: Int = 8

    /**
     * [refused] and every task that cannot be on the line without them: *"T needs one of its parents"*, and each of T's
     * is refused or cannot be there itself. A task of the first level needs nobody (its parent is the root of all task
     * trees), nor does a task in no tree.
     */
    fun goneWith(state: SchedulerState, refused: Set<TaskId>): Set<TaskId> {
        if (refused.all { SchedulerDomain.isLeafTask(state, it) }) return refused
        val stands = HashSet<TaskId>()
        val stack = ArrayDeque<TaskId>()
        fun reach(id: TaskId) {
            if (id !in refused && stands.add(id)) stack.addLast(id)
        }
        state.lists[state.rootListId]?.cellIds.orEmpty().forEach { cell -> state.cells[cell]?.taskId?.let(::reach) }
        val placed = state.cells.values.mapNotNullTo(HashSet()) { it.taskId }
        for (id in state.tasks.keys) if (id !in placed) reach(id)
        while (stack.isNotEmpty()) childrenOf(state, stack.removeLast()).forEach(::reach)
        // (what stands for a category is there by it alone)
        val byCategory = if (TaskLanes.any(state)) refused.filter { TaskLanes.isGrouping(state, it) }.flatMap { leavesUnder(state, it) } else emptyList()
        // Only what is under a refused task can have gone with it: a task the walk never reaches for another reason stays.
        return refused.flatMapTo(LinkedHashSet()) { SchedulerDomain.structuralSubtreeTaskIds(state, it) }
            .filterTo(LinkedHashSet()) { it !in stands }.also { it += byCategory }
    }

    /**
     * What the removals among [periods] ("x -> no A", [PeriodKinds.noTaskKind]) refuse besides the tasks they name
     * ([goneWith]), as periods of their own ([PeriodKinds.NO_TASKS]). Read stretch by stretch: a task under two parents is
     * gone only where both are.
     */
    fun refusalsUnder(state: SchedulerState, periods: List<RestrictivePeriod>): List<RestrictivePeriod> {
        val removals =
            periods.mapNotNull { p ->
                PeriodKinds.refusedTaskOf(p.kind)?.let(::TaskId)?.takeIf { it in state.tasks && p.endMillis > p.startMillis }?.let { it to p }
            }
        if (removals.none { (task, _) -> !SchedulerDomain.isLeafTask(state, task) }) return emptyList()
        val gone = HashMap<Set<TaskId>, Set<TaskId>>()
        val out = ArrayList<RestrictivePeriod>()
        val edges = removals.flatMap { (_, p) -> listOf(p.startMillis, p.endMillis) }.distinct().sorted()
        for ((a, b) in edges.zipWithNext()) {
            val here = removals.filter { (_, p) -> p.startMillis <= a && a < p.endMillis }
            if (here.isEmpty()) continue
            val refused = here.mapTo(LinkedHashSet()) { it.first }
            val more = gone.getOrPut(refused) { goneWith(state, refused) - refused }
            if (more.isEmpty()) continue
            val last = out.lastOrNull()
            if (last != null && last.endMillis == a && last.without == more) out[out.size - 1] = last.copy(endMillis = b)
            else out += RestrictivePeriod(a, b, PeriodKinds.NO_TASKS, here.joinToString(", ") { it.second.label }, without = more)
        }
        return out
    }

    private class InPeriods(val tasks: Any, val lists: Any, val cells: Any, val named: Set<TaskId>, val rules: Any, val value: Map<TaskId, Task>)

    private var inPeriods: InPeriods? = null

    /**
     * [state]'s tasks with, for each one that has sub-tasks and a block on the timeline, the behaviour in periods of what
     * stands for it there: it may be inside a period of a kind where one of its leaves may, at the most of their
     * resiliences to it. What such a task's own resilience says is nothing the user stated: only a task that is planned
     * has the setting. And with, for each task the user's rules put in a kind of period, or put one with, that kind turning
     * it away no more ([UserRules.periodsOfTasks]). The one reading for whatever asks which periods a user's block refuses
     * ([SchedulerDomain.periodRefuses], [SchedulerDomain.breakRefusals]).
     */
    fun tasksInPeriods(state: SchedulerState): Map<TaskId, Task> {
        val named =
            (state.panels.asSequence() + state.hiddenPanels.asSequence().map { it.panel })
                .filter { !it.chore && !it.isRestrictivePeriod && (!it.auto || it.pinned) }
                .mapNotNullTo(HashSet()) { it.taskId }
        val rules = UserRules.periodsOfTasks(state)
        inPeriods?.let { if (it.tasks === state.tasks && it.lists === state.lists && it.cells === state.cells && it.named == named && it.rules === rules) return it.value }
        val parents = named.filter { it in state.tasks && !SchedulerDomain.isLeafTask(state, it) }
        val value =
            if (parents.isEmpty()) state.tasks
            else state.tasks + parents.map { id ->
                val leaves = leavesUnder(state, id).mapNotNull { state.tasks[it] }
                val kinds = leaves.flatMapTo(LinkedHashSet()) { it.resilience.keys }
                id to state.tasks.getValue(id).let { task ->
                    if (leaves.isEmpty()) task else task.copy(resilience = kinds.associateWith { k -> leaves.maxOf { it.resilienceFor(k) } })
                }
            }
        val asked = rules.whole.mapNotNull { (id, kinds) -> value[id]?.let { id to it.copy(resilience = it.resilience + kinds.associateWith { 1.0 }) } }
        val out = if (asked.isEmpty()) value else value + asked
        inPeriods = InPeriods(state.tasks, state.lists, state.cells, named, rules, out)
        return out
    }
}
