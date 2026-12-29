package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerState

/**
 * **The sub-lists the sibling tasks of the task tree make of themselves.** Only a category sub-list keeps tasks apart (user 2026-12-28), and
 * a task that arrives beside others joins theirs (user 2026-12-29): what stands under one parent is one, unless the user said otherwise.
 *
 * - **Read off the tree, never stored** ([stored], [read]): of the sub-lists an account keeps those the user made and which tasks they took
 *   out of one. So an account written before has its siblings kept apart as they were (user: *"Yes, convert them"*), a new task costs the
 *   server nothing, and every device reads the same.
 * - **An element is in one sub-list at most**, so the siblings of a task under several parents are all of one: the tasks of both
 *   parents then keep each other out, as they did.
 */
object SiblingsAsSubLists {
    /** What the id of such a sub-list starts with: its tasks are siblings in the task tree, and not for the category tree ([ElementCategories.inCategoryTree]). */
    const val PREFIX: String = "tree/"

    /** What a stored row says of a task that is in no sub-list though it has siblings: each its own, for a build that does not know it. */
    private const val OUT: String = "out/"

    /** What is stored of the sub-lists of [state]. */
    fun stored(state: SchedulerState): List<CategorySubListMember> = own(state).categorySubLists + outOf(state).sorted().map { CategorySubListMember(it, OUT + it) }

    /** [state], whose sub-lists are as [stored], with those of its siblings. */
    fun read(state: SchedulerState): SchedulerState {
        val (out, own) = state.categorySubLists.filterNot { it.list.startsWith(PREFIX) }.partition { it.list.startsWith(OUT) }
        return of(if (own.size == state.categorySubLists.size) state else state.copy(categorySubLists = own), out.mapTo(HashSet()) { it.element })
    }

    /** [state] with its siblings' sub-lists as [read] would make them, those in none left in none. */
    private fun again(state: SchedulerState): SchedulerState {
        val next = of(own(state), outOf(state))
        return if (next.categorySubLists.toSet() == state.categorySubLists.toSet()) state else next
    }

    private fun own(state: SchedulerState): SchedulerState = state.copy(categorySubLists = state.categorySubLists.filterNot { it.list.startsWith(PREFIX) })

    private fun outOf(state: SchedulerState): Set<String> = ElementCategories.subListIndex(state).let { index -> ElementCategories.subListIndex(of(own(state))).keys - index.keys }

    /** [out]: the tasks that are in none. */
    fun of(state: SchedulerState, out: Set<String> = emptySet()): SchedulerState {
        val index = ElementCategories.subListIndex(state)
        val kids = HashMap<String, LinkedHashSet<String>>()
        for ((task, parents) in parentsOf(state)) for (parent in parents) {
            kids.getOrPut(SearchDomain.taskKey(parent)) { LinkedHashSet() } += SearchDomain.taskKey(task)
        }
        val lead = HashMap<String, String>()
        fun leadOf(key: String): String {
            var x = key
            while (true) x = lead[x]?.takeIf { it != x } ?: return x
        }
        for (siblings in kids.values) {
            val free = siblings.filter { it !in index && it !in out }
            // (an only child is one of its own: the next task beside it joins it, [joined])
            if (free.isEmpty() || (free.size == 1 && siblings.size > 1)) continue
            for (key in free) lead.getOrPut(key) { key }
            for (key in free) {
                val (a, b) = leadOf(free.first()) to leadOf(key)
                lead[maxOf(a, b)] = minOf(a, b)
            }
        }
        if (lead.isEmpty()) return state
        return state.copy(categorySubLists = state.categorySubLists + lead.keys.sorted().map { CategorySubListMember(it, PREFIX + leadOf(it)) })
    }

    /**
     * User 2026-12-29: **a task that arrives beside tasks of a sub-list joins it**, one with nothing beside it starts one, and one beside
     * tasks the user took out of theirs stays in none. [next], made of [state] by any edit, undo and redo included: what a tree is
     * undone to says nothing of the sub-lists.
     */
    fun afterEdit(state: SchedulerState, next: SchedulerState): SchedulerState {
        if (next.cells === state.cells && next.elementCategories === state.elementCategories) return next
        val (before, now) = Places(state) to Places(next)
        val arrived = next.cells.values.filter { cell ->
            if (cell.taskId == null) return@filter false
            val was = state.cells[cell.id]
            now.stands(cell) && (was == null || was.taskId != cell.taskId || was.parentListId != cell.parentListId || !before.stands(was))
        }
        if (arrived.isEmpty() && next.categorySubLists.none { it.list.startsWith(PREFIX) }) return next
        return again(joined(next, arrived.map { it.id }))
    }

    /**
     * Where the tasks stand. The row of no time a task created as no one's child has under the root is a place while it has no other and
     * no task as a category: it is kept apart from the trees, as it always was.
     */
    private class Places(val state: SchedulerState) {
        private val elsewhere: Set<TaskId> by lazy {
            state.cells.values.filter { SchedulerDomain.isPopulatedCell(state, it.id) && !TaskLanes.isTimelessRow(state, it) }.mapNotNullTo(HashSet()) { it.taskId }
        }
        private val categorized: Set<String> by lazy {
            state.elementCategories.filter { TaskId(it.parent.substringAfter('/', "")).let { id -> id in state.tasks && SearchDomain.taskKey(id) == it.parent } }.mapTo(HashSet()) { it.child }
        }

        fun stands(cell: org.example.project.scheduler.model.Cell): Boolean {
            val task = cell.taskId ?: return false
            if (!SchedulerDomain.isPopulatedCell(state, cell.id) || SchedulerDomain.isRootTask(task)) return false
            return !TaskLanes.isTimelessRow(state, cell) || (task !in elsewhere && SearchDomain.taskKey(task) !in categorized)
        }
    }

    /** [state] with the tasks of [arrived], rows that have just come where they are, in the sub-list of those beside them. */
    fun joined(state: SchedulerState, arrived: Collection<org.example.project.scheduler.model.CellId>): SchedulerState {
        val index = LinkedHashMap(ElementCategories.subListIndex(state))
        val places = Places(state)
        val left = arrived.toMutableSet()
        fun beside(id: org.example.project.scheduler.model.CellId): List<org.example.project.scheduler.model.Cell> =
            state.cells[id]?.let { state.lists[it.parentListId] }?.cellIds.orEmpty().filter { it != id && it !in left }.mapNotNull(state.cells::get).filter(places::stands)
        for (id in arrived) {
            val cell = state.cells[id]?.takeIf(places::stands) ?: continue
            left -= id
            val task = cell.taskId ?: continue
            if (SchedulerDomain.parentTaskIdOfList(state, cell.parentListId) == null) continue
            val key = SearchDomain.taskKey(task)
            val own = index[key]
            val siblings = beside(id).mapNotNull { it.taskId }.filter { it != task }.map(SearchDomain::taskKey).distinct()
            val lists = siblings.mapNotNull { index[it] }
            // (with nothing beside it, one of its own — unless it has one from another place it stands in)
            val elsewhere = state.cells.values.any { it.taskId == task && it.parentListId != cell.parentListId && it.id !in left && places.stands(it) }
            val to = lists.groupingBy { it }.eachCount().entries.sortedWith(compareBy({ -it.value }, { it.key })).firstOrNull()?.key
                ?: if (siblings.isNotEmpty() || (own != null && (elsewhere || !own.startsWith(PREFIX)))) null else fresh(PREFIX + key, index.filterKeys { it != key }.values)
            when {
                to == null || to == own -> Unit
                own == null || (own.startsWith(PREFIX) && !elsewhere) -> index[key] = to
                // Under several parents: the siblings of both are of one, as where the account was converted ([of]).
                own.startsWith(PREFIX) && to.startsWith(PREFIX) -> for ((k, list) in index.entries.toList()) if (list == own) index[k] = to
                // In a sub-list the user made: it stays there.
                else -> Unit
            }
        }
        val before = state.categorySubLists.associate { it.element to it.list }
        return if (index == before) state else state.copy(categorySubLists = index.map { (element, list) -> CategorySubListMember(element, list) })
    }

    private fun fresh(id: String, taken: Collection<String>): String =
        if (id !in taken) id else generateSequence(2) { it + 1 }.map { "$id#$it" }.first { it !in taken }

    /** The tasks that stand under several parents with siblings under each: those of all of them are in one sub-list. */
    fun underSeveral(state: SchedulerState): Map<TaskId, Set<TaskId>> = parentsOf(state).filterValues { it.size > 1 }

    /** What each task stands under in the tree. */
    private fun parentsOf(state: SchedulerState): Map<TaskId, Set<TaskId>> {
        val parents = HashMap<TaskId, LinkedHashSet<TaskId>>()
        val places = Places(state)
        for (cell in state.cells.values) {
            val task = cell.taskId ?: continue
            if (places.stands(cell)) parents.getOrPut(task) { LinkedHashSet() } += SchedulerDomain.parentTaskIdOfList(state, cell.parentListId) ?: continue
        }
        return parents
    }
}
