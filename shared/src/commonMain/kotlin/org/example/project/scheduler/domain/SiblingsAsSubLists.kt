package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.WellKnownIds
import org.example.project.scheduler.state.SchedulerState

/**
 * **The sibling tasks of an account written before 2026-12-29, as category sub-lists.** Until then two tasks under the same parent
 * kept each other out by that alone; since, only a category sub-list does (user 2026-12-28: those in none *"can overlap"*). So that the
 * calendar stays as it was (user: *"Yes, convert them"*), what stood under one parent in no sub-list becomes one, ONCE, on load.
 *
 * - **An element is in one sub-list at most**, so the siblings of a task under several parents are all of one: the tasks of both
 *   parents then keep each other out, as they did.
 * - **Once**: [MARK], a row among the sub-lists, says it was done. A build that does not know it keeps it as it keeps a row naming an
 *   element the account no longer holds, so what the user has taken out of a sub-list since is not put back.
 * - **The same on every device**: the ids are read off the tasks, and the merge reads its three sides through it.
 */
object SiblingsAsSubLists {
    /** The row that says the siblings of the account were made sub-lists. In no state: written and read by the codec alone. */
    val MARK = CategorySubListMember("siblings-as-sub-lists", "2026-12-29")

    /** What the id of such a sub-list starts with: its tasks are siblings in the task tree, and not for the category tree ([ElementCategories.inCategoryTree]). */
    const val PREFIX: String = "tree/"

    fun of(state: SchedulerState): SchedulerState {
        val index = ElementCategories.subListIndex(state)
        val kids = HashMap<String, LinkedHashSet<String>>()
        for ((task, parents) in parentsOf(state)) for (parent in parents) {
            kids.getOrPut(SearchDomain.taskKey(parent)) { LinkedHashSet() } += SearchDomain.taskKey(task)
        }
        val tasks = state.tasks.keys.mapTo(HashSet(), SearchDomain::taskKey)
        for (link in state.elementCategories) if (link.parent in tasks && link.child in tasks) kids.getOrPut(link.parent) { LinkedHashSet() } += link.child
        val lead = HashMap<String, String>()
        fun leadOf(key: String): String {
            var x = key
            while (true) x = lead[x]?.takeIf { it != x } ?: return x
        }
        for (siblings in kids.values) {
            val free = siblings.filter { it !in index }
            if (free.size < 2) continue
            for (key in free) lead.getOrPut(key) { key }
            for (key in free) {
                val (a, b) = leadOf(free.first()) to leadOf(key)
                lead[maxOf(a, b)] = minOf(a, b)
            }
        }
        if (lead.isEmpty()) return state
        return state.copy(categorySubLists = state.categorySubLists + lead.keys.sorted().map { CategorySubListMember(it, PREFIX + leadOf(it)) })
    }

    /** The tasks that stand under several parents with siblings under each: those of all of them are in one sub-list. */
    fun underSeveral(state: SchedulerState): Map<TaskId, Set<TaskId>> = parentsOf(state).filterValues { it.size > 1 }

    /** What each task stands under in the tree. The row of no time a task created as no one's child has under the root is no place of one that has another. */
    private fun parentsOf(state: SchedulerState): Map<TaskId, Set<TaskId>> {
        val parents = HashMap<TaskId, LinkedHashSet<TaskId>>()
        val timeless = HashSet<TaskId>()
        val categorized = state.elementCategories.mapTo(HashSet()) { it.child }
        for (cell in state.cells.values) {
            val task = cell.taskId ?: continue
            if (!SchedulerDomain.isPopulatedCell(state, cell.id) || SchedulerDomain.isRootTask(task)) continue
            val parent = SchedulerDomain.parentTaskIdOfList(state, cell.parentListId) ?: continue
            if (TaskLanes.isTimelessRow(state, cell)) timeless += task else parents.getOrPut(task) { LinkedHashSet() } += parent
        }
        for (task in timeless) if (task !in parents && SearchDomain.taskKey(task) !in categorized) parents[task] = linkedSetOf(WellKnownIds.ROOT_TASK)
        return parents
    }
}
