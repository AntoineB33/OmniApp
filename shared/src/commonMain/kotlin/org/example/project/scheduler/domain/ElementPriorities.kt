package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerState

/** `docs/general/window_row.md` § *Elements*: the priority the user stated for [element], no task, as a [share] of the whole. Synced, one row each. */
data class ElementPriority(val element: String, val share: Double)

/**
 * **Any element's priority** (`docs/general/window_row.md` § *Elements*: *"any element can get a priority value"*). A task's is the
 * scheduler's own ([SchedulerDomain.absoluteTaskPriorities]), stated where a task's always was. Any other element's is what the user
 * stated ([SchedulerState.elementPriorities]), else `docs/general/directed graph.md`'s default: 0 under no category, else what each of its
 * categories leaves to its children, once the stated ones are taken off, shared equally. The scheduler reads none of these.
 */
object ElementPriorities {
    fun of(state: SchedulerState, key: String): Double = tableOf(state)(key)

    fun stated(state: SchedulerState, key: String): Double? = state.elementPriorities.firstOrNull { it.element == key }?.share

    /** Whether [key] can hold a stated priority: an element, no task and no "New …" row. */
    fun canState(key: String): Boolean =
        !ElementDefaults.isCreationKey(key) && ElementTree.kindOf(key).let { it != null && it != SearchDomain.Kind.Task && ElementTree.isElement(it) }

    /** [state] with the priority of each of [keys] stated as [share] (null: stated no more, back to the default). */
    fun with(state: SchedulerState, keys: Collection<String>, share: Double?): SchedulerState {
        val wanted = keys.filter(::canState).toSet()
        if (share != null && !share.isFinite()) return state
        val value = share?.coerceIn(0.0, 1.0)
        val had = state.elementPriorities.mapTo(HashSet()) { it.element }
        val next = state.elementPriorities.mapNotNull { row ->
            if (row.element !in wanted) row else value?.let { if (row.share == it) row else row.copy(share = it) }
        } + if (value == null) emptyList() else wanted.filter { it !in had }.map { ElementPriority(it, value) }
        return if (next == state.elementPriorities) state else state.copy(elementPriorities = next)
    }

    fun healed(rows: List<ElementPriority>): List<ElementPriority> =
        rows.filter { it.element.isNotBlank() && it.share.isFinite() }.map { it.copy(share = it.share.coerceIn(0.0, 1.0)) }.distinctBy { it.element }

    /** Kept for the last account it was asked of: a list sorted by it asks once per row. */
    @kotlin.concurrent.Volatile
    private var memo: Pair<List<Any>, (String) -> Double>? = null

    private fun tableOf(state: SchedulerState): (String) -> Double {
        val read = listOf(
            state.tasks, state.lists, state.cells, state.panels, state.categories, state.elementLinks, state.elementCategories,
            state.categorySubLists, state.graphRules, state.categoryPriorities, state.elementPriorities, state.relativePriorityPins, MdDomain.parentIndex(state.mdElements),
        )
        memo?.let { (of, table) -> if (of.indices.all { of[it] === read[it] }) return table }
        val tasks = SchedulerDomain.absoluteTaskPriorities(state)
        val stated = state.elementPriorities.associate { it.element to it.share }
        val parents = ElementCategories.directIndex(state)
        val children = HashMap<String, MutableList<String>>()
        for ((child, of) in parents) for (parent in of) children.getOrPut(parent, ::ArrayList) += child
        val found = HashMap<String, Double>()
        // (two elements may each be in the other: the one being read is worth nothing to itself)
        val reading = HashSet<String>()
        fun value(key: String): Double {
            if (ElementTree.kindOf(key) == SearchDomain.Kind.Task) return tasks[TaskId(key.substringAfter('/'))] ?: 0.0
            stated[key]?.let { return it }
            found[key]?.let { return it }
            if (!reading.add(key)) return 0.0
            val share = parents[key].orEmpty().sumOf { parent ->
                val beside = children[parent].orEmpty()
                val left = (value(parent) - beside.sumOf { stated[it] ?: 0.0 }).coerceAtLeast(0.0)
                left / beside.count { it !in stated }
            }.coerceAtMost(1.0)
            reading -= key
            if (reading.isEmpty()) found[key] = share
            return share
        }
        val table = { key: String -> value(key) }
        memo = read to table
        return table
    }
}
