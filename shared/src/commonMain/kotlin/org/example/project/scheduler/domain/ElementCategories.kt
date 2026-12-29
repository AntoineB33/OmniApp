package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerState

/** `docs/general/DAG.md`: [element] is in the category sub-list [list]. One row per element, so it is in one at most. Synced. */
data class CategorySubListMember(val element: String, val list: String)

/**
 * **An element's list of categories, and the category sub-lists** (`docs/general/DAG.md`, `docs/general/window_row.md`
 * § *Elements*: *"Every element has those sets of elements that can contain any element: categories, children, parents,
 * associations"*). The one funnel that reads and writes them.
 *
 * - A [org.example.project.scheduler.model.Category] an element carries stays where it was ([ElementTree.parentIntents]).
 *   Any other element as a category — the task A of the task F — is a row of [SchedulerState.elementCategories]: neither
 *   its parent nor its child, so the task tree does not move.
 * - A sub-list is the elements whose rows name it ([SchedulerState.categorySubLists]): *"An element in a "category sub-list"
 *   appear with all the other elements of this set as siblings, and only them, for the category DAG."* ([CategoryLayout]).
 *
 * A key naming what the account no longer holds is ignored, never removed (the rule of [ElementLink]).
 */
object ElementCategories {
    /** The direct categories of [key]: those it carries, then the other elements that are one of it. */
    fun of(state: SchedulerState, key: String): List<String> {
        val held = state.categories.mapTo(HashSet()) { ElementTree.categoryKey(it.id) }
        return (ElementTree.parentsOf(state, key).filter { it in held } + state.elementCategories.filter { it.child == key }.map { it.parent }).distinct()
    }

    /** [state] with [category], an element that is no category object, among the categories of [key] ([on]) or not. */
    fun with(state: SchedulerState, key: String, category: String, on: Boolean): SchedulerState {
        if (on && !canBe(key, category)) return state
        val next = if (on) ElementTree.linked(state.elementCategories, category, key) else ElementTree.unlinked(state.elementCategories, category, key)
        return if (next == state.elementCategories) state else state.copy(elementCategories = next)
    }

    /** Whether [category] can be a category of [key]: two elements, no "New …" row, not itself. */
    fun canBe(key: String, category: String): Boolean = key != category && isElement(key) && isElement(category)

    private fun isElement(key: String): Boolean =
        !ElementDefaults.isCreationKey(key) && ElementTree.kindOf(key)?.let(ElementTree::isElement) == true

    /** The sub-list each element is in. */
    fun subListIndex(state: SchedulerState): Map<String, String> = state.categorySubLists.associate { it.element to it.list }

    /** [subListIndex] for the category tree: not the sub-lists made of siblings of the task tree ([SiblingsAsSubLists]), which say nothing of categories. */
    fun inCategoryTree(state: SchedulerState): Map<String, String> = subListIndex(state).filterValues { !it.startsWith(SiblingsAsSubLists.PREFIX) }

    /**
     * What makes the tasks of [cells] never there at the same time, null where nothing is left to do or two of them are in two
     * sub-lists: the sub-list one of them is in taken by the others, or a new one. Of one cell alone, with the tasks beside it: it
     * joins the sub-list most of them are in, or makes one of those in none.
     */
    fun oneAtATime(state: SchedulerState, cells: List<org.example.project.scheduler.model.CellId>): org.example.project.scheduler.state.SchedulerIntent.SetCategorySubList? {
        val index = subListIndex(state)
        fun keysOf(ids: List<org.example.project.scheduler.model.CellId>) =
            ids.filter { SchedulerDomain.isPopulatedCell(state, it) }.mapNotNull { state.cells[it]?.taskId }.filterNot(SchedulerDomain::isRootTask).map(SearchDomain::taskKey).distinct()
        val chosen = keysOf(cells)
        val own = chosen.mapNotNull { index[it] }.distinct()
        if (chosen.isEmpty() || own.size > 1) return null
        var list = own.firstOrNull()
        var members = chosen
        if (chosen.size == 1) {
            val beside = keysOf(state.cells[cells.first()]?.let { state.lists[it.parentListId] }?.cellIds.orEmpty()) - chosen.toSet()
            if (list == null) list = beside.mapNotNull { index[it] }.groupingBy { it }.eachCount().entries.sortedWith(compareBy({ -it.value }, { it.key })).firstOrNull()?.key
            if (list == null || own.isNotEmpty()) members = chosen + beside.filter { it !in index }
        }
        val whole = (state.categorySubLists.filter { it.list == list }.map { it.element } + members).distinct()
        if (whole.size < 2 || whole.all { it in index }) return null
        return org.example.project.scheduler.state.SchedulerIntent.SetCategorySubList(whole.filter { it in index }.take(1).ifEmpty { chosen.take(1) }, whole)
    }

    /** The other elements of the sub-list [key] is in; none where it is in none. */
    fun besides(state: SchedulerState, key: String): List<String> {
        val list = state.categorySubLists.firstOrNull { it.element == key }?.list ?: return emptyList()
        return state.categorySubLists.filter { it.list == list && it.element != key }.map { it.element }
    }

    /** Those of [members] that keep the sub-list of [anchors] from being [members]: they are in another (*"An element can't appear in several"*). */
    fun refused(state: SchedulerState, anchors: Collection<String>, members: Collection<String>): List<String> {
        val index = subListIndex(state)
        val own = anchors.firstNotNullOfOrNull { index[it] }
        return (anchors + members).distinct().filter { key -> index[key].let { it != null && it != own } }
    }

    /** [state] with the sub-list [anchors] are in — a new one where they are in none — made of [members]; as it was where one is [refused]. */
    fun withSubList(state: SchedulerState, anchors: Collection<String>, members: Collection<String>): SchedulerState {
        val wanted = members.distinct().filter(::isElement)
        if (refused(state, anchors, wanted).isNotEmpty()) return state
        val index = subListIndex(state)
        val own = anchors.firstNotNullOfOrNull { index[it] }
        val others = state.categorySubLists.filterNot { it.list == own }
        // One element alone has no sibling to be put with.
        if (wanted.size < 2) return if (own == null) state else state.copy(categorySubLists = others)
        val taken = others.mapTo(HashSet()) { it.list }
        val id = own ?: wanted.min().let { first -> generateSequence(1) { it + 1 }.map { if (it == 1) first else "$first#$it" }.first { it !in taken } }
        val next = others + wanted.map { CategorySubListMember(it, id) }
        return if (next.toSet() == state.categorySubLists.toSet()) state else state.copy(categorySubLists = next)
    }

    /**
     * [state] with the priority of [task] relative to [relativeTo] stated as [share] (null: stated no more). One for each
     * task it is relative to; the first it is under is read ([TaskLanes]).
     */
    fun withPriority(state: SchedulerState, task: TaskId, relativeTo: TaskId, share: Double?): SchedulerState {
        if (task == relativeTo || task !in state.tasks || relativeTo !in state.tasks) return state
        val next = CategoryPriority(task, relativeTo, (share ?: 0.0).coerceIn(0.0, 1.0))
        val at = state.categoryPriorities.indexOfFirst { it.id == next.id }
        val others = state.categoryPriorities.filterNot { it.id == next.id }
        return when {
            share == null -> if (at < 0) state else state.copy(categoryPriorities = others)
            at < 0 -> state.copy(categoryPriorities = others + next)
            state.categoryPriorities[at] == next -> state
            else -> state.copy(categoryPriorities = state.categoryPriorities.toMutableList().also { it[at] = next })
        }
    }

    /** What an older or broken payload holds, healed: a blank key, an element in two sub-lists (the first is kept). */
    fun healedSubLists(rows: List<CategorySubListMember>): List<CategorySubListMember> =
        rows.filter { it.element.isNotBlank() && it.list.isNotBlank() }.distinctBy { it.element }

    /** The same for the categories: a blank key, an element in itself, one twice. */
    fun healedCategories(rows: List<ElementLink>): List<ElementLink> =
        rows.filter { it.parent.isNotBlank() && it.child.isNotBlank() && it.parent != it.child }
            .map { it.copy(id = ElementTree.linkId(it.parent, it.child)) }.distinctBy { it.id }
}
