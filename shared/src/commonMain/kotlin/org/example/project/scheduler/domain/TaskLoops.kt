package org.example.project.scheduler.domain

import org.example.project.scheduler.model.Cell
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.WellKnownIds
import org.example.project.scheduler.state.SchedulerState

/**
 * **What is under what has no loop** (`docs/general/directed graph.md`: a DAG). The app lets a task be put under its own descendant, or have as
 * a category a task that has it as one: the place that CLOSES the loop is kept and drawn, and counts for nothing. It takes no
 * part of its list's time, gives its task none, and does not make its parent a task that has sub-tasks (user 2026-12-30: the priority of
 * such a task was 0).
 *
 * Inside a loop a place counts where it leads further from the root of all trees than what it is under, so which one closes the
 * loop does not depend on the order they are read in, and a task keeps the place it was highest at.
 */
internal object TaskLoops {
    /** The cells and the category links ([ElementLink.id]) that close a loop. */
    class Closing(val cells: Set<CellId>, val links: Set<String>)

    private class Memo(val tasks: Any, val lists: Any, val cells: Any, val links: Any, val value: Closing)

    private val NONE = Closing(emptySet(), emptySet())

    @kotlin.concurrent.Volatile
    private var memo: Memo? = null

    /** Read once per tree. What is read again and again while weights move is given its [Closing.cells] instead ([RelativePriorityDomain]). */
    fun of(state: SchedulerState): Closing {
        memo?.let { if (it.tasks === state.tasks && it.lists === state.lists && it.cells === state.cells && it.links === state.elementCategories) return it.value }
        return read(state).also { memo = Memo(state.tasks, state.lists, state.cells, state.elementCategories, it) }
    }

    /** The cells of each task that count. */
    fun placesOf(state: SchedulerState): Map<TaskId, List<CellId>> {
        val closing = of(state).cells
        return state.cells.values.filter { it.taskId != null && it.id !in closing && SchedulerDomain.isPopulatedCell(state, it.id) }.groupBy({ it.taskId!! }, { it.id })
    }

    /** The task [link] says is under another, and that one, where both are tasks of the account. */
    fun tasksOf(state: SchedulerState, link: ElementLink): Pair<TaskId, TaskId>? {
        val parent = TaskLanes.taskOf(link.parent)?.takeIf { it in state.tasks } ?: return null
        val child = TaskLanes.taskOf(link.child)?.takeIf { state.tasks[it]?.title?.isNotBlank() == true && it != parent } ?: return null
        return parent to child
    }

    private fun read(state: SchedulerState): Closing {
        val kids = HashMap<TaskId, LinkedHashSet<TaskId>>()
        val timeless = ArrayList<TaskId>()
        fun parentOf(cell: Cell): TaskId? = SchedulerDomain.parentTaskIdOfList(state, cell.parentListId)
        val placed = state.cells.values.filter { it.taskId != null && !SchedulerDomain.isRootTask(it.taskId) && SchedulerDomain.isPopulatedCell(state, it.id) }
        for (cell in placed) {
            val task = cell.taskId!!
            if (TaskLanes.isTimelessRow(state, cell)) timeless += task else kids.getOrPut(parentOf(cell) ?: continue, ::LinkedHashSet) += task
        }
        val links = state.elementCategories.mapNotNull { link -> tasksOf(state, link)?.let { link to it } }
        for ((_, tasks) in links) kids.getOrPut(tasks.first, ::LinkedHashSet) += tasks.second

        val loop = loopsOf(kids)
        if (loop.isEmpty()) return NONE

        // How far each is from the root of all trees; then, of what it does not reach, from the first there is.
        val far = HashMap<TaskId, Int>()
        var furthest = 0
        for (start in listOf(WellKnownIds.ROOT_TASK) + (timeless + loop.keys).sortedBy { it.value }) {
            if (start in far) continue
            far[start] = furthest + 1
            val open = ArrayDeque(listOf(start))
            while (open.isNotEmpty()) open.removeFirst().let { task ->
                furthest = maxOf(furthest, far.getValue(task))
                for (kid in kids[task].orEmpty()) if (kid !in far) { far[kid] = far.getValue(task) + 1; open.addLast(kid) }
            }
        }
        fun closes(parent: TaskId, child: TaskId): Boolean =
            parent == child || loop[parent].let { it != null && it == loop[child] } && far.getValue(child) <= far.getValue(parent)
        return Closing(
            placed.filter { cell -> !TaskLanes.isTimelessRow(state, cell) && parentOf(cell)?.let { closes(it, cell.taskId!!) } == true }.mapTo(HashSet()) { it.id },
            links.filter { (_, tasks) -> closes(tasks.first, tasks.second) }.mapTo(HashSet()) { it.first.id },
        )
    }

    /** The tasks that are on a loop, each with the number of those it is on: Tarjan's strongly connected parts, without recursion. */
    private fun loopsOf(kids: Map<TaskId, Set<TaskId>>): Map<TaskId, Int> {
        val index = HashMap<TaskId, Int>()
        val low = HashMap<TaskId, Int>()
        val onStack = HashSet<TaskId>()
        val stack = ArrayDeque<TaskId>()
        val out = HashMap<TaskId, Int>()
        fun enter(task: TaskId) { low[task] = index.size; index[task] = index.size; stack.addLast(task); onStack += task }
        for (start in kids.keys) {
            if (start in index) continue
            val work = ArrayDeque<Pair<TaskId, Iterator<TaskId>>>()
            enter(start)
            work.addLast(start to kids[start].orEmpty().iterator())
            while (work.isNotEmpty()) {
                val (task, rest) = work.last()
                if (rest.hasNext()) {
                    val kid = rest.next()
                    if (kid !in index) {
                        enter(kid)
                        work.addLast(kid to kids[kid].orEmpty().iterator())
                    } else if (kid in onStack) low[task] = minOf(low.getValue(task), index.getValue(kid))
                    continue
                }
                work.removeLast()
                work.lastOrNull()?.let { (above, _) -> low[above] = minOf(low.getValue(above), low.getValue(task)) }
                if (low[task] != index[task]) continue
                val part = ArrayList<TaskId>()
                do { part += stack.removeLast().also { onStack -= it } } while (part.last() != task)
                if (part.size > 1 || task in kids[task].orEmpty()) part.forEach { out[it] = index.getValue(task) }
            }
        }
        return out
    }
}
