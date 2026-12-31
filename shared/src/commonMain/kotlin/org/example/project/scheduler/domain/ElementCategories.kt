package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerState

/** `docs/general/directed graph.md`: [element] is in the category sub-list [list]. One row per element, so it is in one at most. Synced. */
data class CategorySubListMember(val element: String, val list: String)

/**
 * **An element's list of categories, and the category sub-lists** (`docs/general/directed graph.md`, `docs/general/window_row.md`
 * § *Elements*: *"Every element has those sets of elements that can contain any element: categories, children, parents,
 * associations"*). The one funnel that reads and writes them.
 *
 * - A [org.example.project.scheduler.model.Category] an element carries stays where it was ([ElementTree.parentIntents]).
 *   Any other element as a category — the task A of the task F — is a row of [SchedulerState.elementCategories], and the task tree
 *   does not move. The task a task is under in the tree is one too, read off the tree and stored nowhere else ([treeCategories]).
 *   So is the md element whose text holds a child link to another (`[>Name](name.md)`), of that one ([MdDomain.parentIndex]).
 * - A sub-list is the elements whose rows name it ([SchedulerState.categorySubLists]): *"An element in a "category sub-list"
 *   appear with all the other elements of this set as siblings, and only them, for the category DAG."* ([CategoryLayout]).
 *
 * A key naming what the account no longer holds is ignored, never removed (the rule of [ElementLink]).
 */
object ElementCategories {
    /** The direct categories of [key]: those it carries, then the other elements that are one of it. */
    fun of(state: SchedulerState, key: String): List<String> {
        val held = state.categories.mapTo(HashSet()) { ElementTree.categoryKey(it.id) }
        return (ElementTree.parentsOf(state, key).filter { it in held } + treeCategories(state, key) + textCategories(state, key) +
            state.elementCategories.filter { it.child == key }.map { it.parent }).distinct()
    }

    /** The md elements whose text makes [key] their child, by key: its categories, as the task a task is under is. */
    private fun textCategories(state: SchedulerState, key: String): Set<String> =
        if (ElementTree.kindOf(key) != SearchDomain.Kind.Md) emptySet() else MdDomain.parentIndex(state.mdElements)[key].orEmpty()

    /** The direct categories of every element that has some, by its key: [of], for all of them at once. */
    fun directIndex(state: SchedulerState): Map<String, Set<String>> {
        val held = state.categories.mapTo(HashSet()) { ElementTree.categoryKey(it.id) }
        val out = LinkedHashMap<String, MutableSet<String>>()
        fun add(child: String, parent: String) { out.getOrPut(child, ::LinkedHashSet) += parent }
        for (task in state.tasks.values) for (id in task.categoryIds) ElementTree.categoryKey(id).let { if (it in held) add(SearchDomain.taskKey(task.id), it) }
        for (panel in state.panels) for (id in panel.categoryIds) ElementTree.categoryKey(id).let { if (it in held) add(ElementTree.blockKey(panel.id), it) }
        for (link in state.elementLinks) if (link.parent in held) add(link.child, link.parent)
        for ((task, parents) in allTreeCategories(state)) parents.forEach { add(SearchDomain.taskKey(task), it) }
        for ((md, parents) in MdDomain.parentIndex(state.mdElements)) parents.forEach { add(md, it) }
        for (link in state.elementCategories) add(link.child, link.parent)
        return out
    }

    /** `docs/general/window_row.md` § *Elements*: *"A list shows all the elements that have this element as a category."* Those [category] is a direct category of. */
    fun membersOf(state: SchedulerState, category: String): List<String> = directIndex(state).filterValues { category in it }.keys.toList()

    /**
     * User 2026-12-29: a task's parent in the task tree is its category. None for a task under several: it needs one of its parents,
     * and would need all of its categories; which of them are, the user says.
     */
    fun treeCategories(state: SchedulerState, key: String): List<String> {
        val task = TaskId(key.substringAfter('/', "")).takeIf { SearchDomain.taskKey(it) == key } ?: return emptyList()
        return treeCategoryOf(placesOf(state, state.cells.values.filter { it.taskId == task })[task].orEmpty(), task)
    }

    /** The parents of the tasks of [cells] in the tree, but for a row that holds none of its task's time ([TaskLanes.isTimelessRow]). */
    private fun placesOf(state: SchedulerState, cells: Collection<org.example.project.scheduler.model.Cell>): Map<TaskId, Set<TaskId>> {
        val out = HashMap<TaskId, MutableSet<TaskId>>()
        for (cell in cells) {
            val task = cell.taskId?.takeUnless(SchedulerDomain::isRootTask) ?: continue
            if (!SchedulerDomain.isPopulatedCell(state, cell.id) || TaskLanes.isTimelessRow(state, cell)) continue
            out.getOrPut(task, ::LinkedHashSet) += SchedulerDomain.parentTaskIdOfList(state, cell.parentListId) ?: continue
        }
        return out
    }

    /** [treeCategories] of every task at once. */
    internal fun allTreeCategories(state: SchedulerState): Map<TaskId, List<String>> =
        placesOf(state, state.cells.values).mapValues { (task, parents) -> treeCategoryOf(parents, task) }

    private fun treeCategoryOf(parents: Set<TaskId>, task: TaskId): List<String> =
        parents.singleOrNull()?.takeIf { it != task }?.let { listOf(SearchDomain.taskKey(it)) }.orEmpty()

    /**
     * [state] with [category], an element that is no category object, among the categories of [key] ([on]) or not. One it is by a
     * child link of its text: taken off, the link stays, a plain one ([MdDomain.withoutChildLinks]).
     */
    fun with(state: SchedulerState, key: String, category: String, on: Boolean): SchedulerState {
        if (on && !canBe(key, category)) return state
        val next = if (on) ElementTree.linked(state.elementCategories, category, key) else ElementTree.unlinked(state.elementCategories, category, key)
        val rows = if (next == state.elementCategories) state else state.copy(elementCategories = next)
        if (on || category !in textCategories(state, key)) return rows
        val plain = MdDomain.withoutChildLinks(state.mdElements, category.substringAfter('/'), key.substringAfter('/'))
        return rows.copy(mdElements = MdDomain.withLinksFollowingRenames(state.mdElements, plain))
    }

    /** Whether [category] can be a category of [key]: two elements, no "New …" row, not itself. */
    fun canBe(key: String, category: String): Boolean = key != category && isElement(key) && isElement(category)

    internal fun isElement(key: String): Boolean =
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

    /** Those of [members] that keep the sub-list of [anchors] from being [members]: they are in another (*"An element can't appear in several"*).
     *  The one its siblings of the task tree make of themselves ([SiblingsAsSubLists]) is left for one the user makes. */
    fun refused(state: SchedulerState, anchors: Collection<String>, members: Collection<String>): List<String> {
        val index = subListIndex(state)
        val own = anchors.firstNotNullOfOrNull { index[it] }
        return (anchors + members).distinct().filter { key -> index[key].let { it != null && it != own && !it.startsWith(SiblingsAsSubLists.PREFIX) } }
    }

    /** [state] with the sub-list [anchors] are in — a new one where they are in none — made of [members]; as it was where one is [refused]. */
    fun withSubList(state: SchedulerState, anchors: Collection<String>, members: Collection<String>): SchedulerState {
        val wanted = members.distinct().filter(::isElement)
        if (refused(state, anchors, wanted).isNotEmpty()) return state
        val index = subListIndex(state)
        val own = anchors.firstNotNullOfOrNull { index[it] }
        val others = state.categorySubLists.filterNot { it.list == own || it.element in wanted }
        // (what the siblings made of themselves becomes the user's own once they say what is in it)
        val kept = own?.takeUnless { it.startsWith(SiblingsAsSubLists.PREFIX) }
        // One element alone has no sibling to be put with.
        if (wanted.size < 2) return if (own == null) state
            else state.copy(categorySubLists = others, graphRules = if (state.graphRules.none { it.ofList(own) }) state.graphRules else state.graphRules.filterNot { it.ofList(own) })
        val taken = others.mapTo(HashSet()) { it.list }
        val id = kept ?: wanted.min().let { first -> generateSequence(1) { it + 1 }.map { if (it == 1) first else "$first#$it" }.first { it !in taken } }
        val next = others + wanted.map { CategorySubListMember(it, id) }
        if (next.toSet() == state.categorySubLists.toSet()) return state
        // (one that joins a sub-list is associated to what the sub-list is)
        val nodes = kept?.let { associatedTo(state, it) }.orEmpty()
        val made = state.copy(categorySubLists = next)
        return wanted.filter { index[it] != own }.fold(made) { s, m -> nodes.fold(s) { acc, node -> with(acc, m, node, on = true) } }
    }

    /**
     * `docs/general/directed graph.md`: *"A "sub-list" associated to nodes P"* — the elements that are a category of all of [list]:
     * *"any branch from a node P has at one point this exact sub-list"* ([TaskDag]).
     */
    fun associatedTo(state: SchedulerState, list: String): List<String> {
        val members = state.categorySubLists.filter { it.list == list }.map { it.element }
        if (members.isEmpty()) return emptyList()
        val by = state.elementCategories.groupBy({ it.child }, { it.parent })
        return members.map { by[it].orEmpty() }.reduce { a, b -> a.filter(b::contains) }
    }

    private fun GraphRule.ofList(list: String): Boolean = GraphRules.describedOf(element).let { of -> if (of == null) kind in GraphRules.OF_LISTS && element == list else of.first in GraphRules.OF_LISTS && of.second == list }

    /**
     * [state] with the sub-list [list] associated to exactly [nodes]. One is a category of its elements and no more. Several: it is under
     * each of them ([GraphRule.Kind.EachNode]), where categories given one by one are all above at once.
     */
    fun withSubListNodes(state: SchedulerState, list: String, nodes: Collection<String>): SchedulerState {
        val members = state.categorySubLists.filter { it.list == list }.map { it.element }
        val now = associatedTo(state, list).toSet()
        val changed = (now - nodes.toSet()).map { it to false } + (nodes.toSet() - now - members.toSet()).map { it to true }
        val next = changed.fold(state) { s, (node, on) -> members.fold(s) { acc, m -> with(acc, m, node, on) } }
        return GraphRules.with(next, list, GraphRule.Kind.EachNode, associatedTo(next, list).takeIf { it.size > 1 }.orEmpty())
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
