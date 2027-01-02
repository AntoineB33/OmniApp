package org.example.project.scheduler.domain

import org.example.project.claudelogs.ClaudeLogCatalog
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.CellListId
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.WellKnownIds
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.state.planQ

/**
 * **What a row's arrow opens on, whatever the row and the window** (`docs/general/directed graph.md`: *"Every row … have an expansion
 * button that shows their children"*, *"The children and parents of an element are given by this graph"*; user 2027-01-01: *"Use the
 * graph everywhere"*). The one funnel: a row of the task tree and a task's row read [drawnCells], any other row and the pop-ups [rows].
 *
 * - **Under a task, tasks**: the DAG the priorities are read off ([TaskLanes.Under], [TaskDag]). A row of the tree stays where the user
 *   put it, unless the DAG has its sub-list under others; a task that is there by a category, a sub-list or what its parent takes in
 *   is drawn by a cell it has elsewhere, as a task of several parents always was.
 * - **Under any other element**: the category tree ([SearchDomain.categoryTreeOf]), of every element that is in or holds another.
 * - **An element can have different children at different places** (*"from different apparition"*): a task that needs several others
 *   above it is drawn only where they all are.
 * - A category object is no row under a task: each row says the categories it has.
 */
object ElementGraph {
    // ----- Tasks --------------------------------------------------------------------------------------

    /** Where the DAG has the tasks, by what it changes of the rows of the tree. */
    internal class Tasks(private val state: SchedulerState, private val under: TaskLanes.Under) {
        /** The rows of a parent that stand under others in the DAG, and the tasks under it that have no row there. */
        private val gone = HashMap<TaskId, HashSet<TaskId>>()
        private val extra = HashMap<TaskId, LinkedHashSet<TaskId>>()
        /** What must be above the first beside the second. */
        private val needs = HashMap<Pair<TaskId, TaskId>, Set<TaskId>>()
        private val parents = HashMap<TaskId, LinkedHashSet<TaskId>>()
        private val above = HashMap<TaskId, Set<TaskId>>()

        /** A cell of each task, to draw it by where it has none. */
        private val cellOf: Map<TaskId, CellId> by lazy {
            val out = HashMap<TaskId, CellId>()
            for (cell in state.cells.values) {
                val task = cell.taskId ?: continue
                if (SchedulerDomain.isRootTask(task) || !SchedulerDomain.isPopulatedCell(state, cell.id)) continue
                out[task] = out[task]?.let { minOf(it, cell.id, compareBy { id -> id.value }) } ?: cell.id
            }
            out
        }

        init {
            val subLists = ElementCategories.inCategoryTree(state)
            val hosts = under.placement.hosts
            val hosted = HashMap<TaskDag.Group, List<TaskId>?>()
            fun hostsOf(home: TaskId, task: TaskId): List<TaskId>? = hosted.getOrPut(TaskDag.Group(home, under.group[task])) {
                val group = TaskDag.Group(home, under.group[task])
                hosts[group]?.takeIf { under.directOf(home).filter { under.group[it] == group.list }.all { subLists[SearchDomain.taskKey(it)] == group.list } }
            }
            for (task in under.inTree.keys + under.categories.keys) {
                val inTree = under.inTree[task].orEmpty()
                val categories = under.categories[task].orEmpty()
                // (of its categories, those above no other thing it is under)
                val lowest = if (under.byCategories(task)) under.homesOf(task)
                else categories.filter { c -> (inTree + categories).none { it != c && c in under.aboveAll(it) && it !in under.aboveAll(c) } }
                for (home in (inTree + lowest).distinct()) {
                    val on = if (task in under.directOf(home)) hostsOf(home, task) else null
                    for (t in on ?: listOf(home)) if (t != task) {
                        parents.getOrPut(task, ::LinkedHashSet) += t
                        if (t !in inTree) extra.getOrPut(t, ::LinkedHashSet) += task
                        if (inTree.isEmpty() && lowest.size > 1 && under.eachOf(task).isEmpty()) needs[task to t] = lowest.toSet() - home
                    }
                    if (on != null && home in inTree && home !in on) gone.getOrPut(home, ::HashSet) += task
                }
            }
            for ((taker, of) in under.guestsFor(hosts)) for (task in of) {
                extra.getOrPut(taker, ::LinkedHashSet) += task
                parents.getOrPut(task, ::LinkedHashSet) += taker
            }
            // Where nothing has all of what a task needs above it, it is under each.
            for ((task, of) in needs.keys.groupBy { it.first }) if (of.none { p -> needs.getValue(p).all { it in aboveOf(p.second) } }) of.forEach(needs::remove)
            // The row a task created as no one's child has under the root is its place while it has no other.
            for ((task, on) in parents) if (task !in under.inTree && on.any { it in cellOf || SchedulerDomain.isRootTask(it) }) gone.getOrPut(WellKnownIds.ROOT_TASK, ::HashSet) += task
            for ((home, of) in gone) of -= extra[home].orEmpty()
        }

        /** Every task above [task], wherever it stands. */
        private fun aboveOf(task: TaskId): Set<TaskId> = above.getOrPut(task) {
            val out = LinkedHashSet<TaskId>()
            val open = ArrayDeque(parents[task].orEmpty())
            while (open.isNotEmpty()) open.removeLast().let { if (out.add(it)) open.addAll(parents[it].orEmpty()) }
            out
        }

        val changesNothing: Boolean get() = extra.isEmpty() && gone.values.all { it.isEmpty() }

        fun goneFrom(parent: TaskId): Set<TaskId> = gone[parent].orEmpty()

        /** The tasks with no row of their own under [parent], where the tasks of [path] are above and it is the last. */
        fun extraUnder(parent: TaskId, path: List<TaskId>): List<TaskId> {
            val of = extra[parent] ?: return emptyList()
            // (what is above the first row drawn is not known: it may be anything that task is under)
            val over = path.toHashSet().also { it += aboveOf(path.firstOrNull() ?: parent) }
            val keys by lazy { over.mapTo(HashSet(), SearchDomain::taskKey) }
            return of.filter { needs[it to parent].orEmpty().all(over::contains) && under.formulas?.holdsAbove(SearchDomain.taskKey(it), SearchDomain.taskKey(parent), keys) != false }.sortedBy { state.tasks[it]?.title.orEmpty().lowercase() }
        }

        fun anyExtraUnder(parent: TaskId): Boolean = !extra[parent].isNullOrEmpty()

        fun isExtra(parent: TaskId, task: TaskId): Boolean = task in extra[parent].orEmpty()

        fun cellOf(task: TaskId): CellId? = cellOf[task]
    }

    private class TasksMemo(val of: TaskLanes.Under, val value: Tasks?)

    @kotlin.concurrent.Volatile
    private var tasks: TasksMemo? = null

    /** Null: the rows of the tree are the graph (the template's tree is no part of it). */
    internal fun tasksOf(state: SchedulerState): Tasks? {
        if (state.isDefaultSubtreeProjection) return null
        val under = TaskLanes.underOf(state) ?: return null
        tasks?.let { if (it.of === under) return it.value }
        return Tasks(state, under).takeUnless { it.changesNothing }.also { tasks = TasksMemo(under, it) }
    }

    /** **The cells drawn in the list [listId]**, under the rows [path] of the drawing (the one it hangs under last; empty: its first list). */
    fun drawnCells(state: SchedulerState, listId: CellListId, path: List<CellId>): List<CellId> {
        val own = state.lists[listId]?.cellIds ?: return emptyList()
        val graph = tasksOf(state) ?: return own
        val parent = SchedulerDomain.parentTaskIdOfList(state, listId) ?: return own
        // (a drawing that starts at a task's sub-list hangs under that task, which [path] does not say)
        val above = (listOfNotNull(SchedulerDomain.parentTaskIdOfList(state, state.rootListId)) + path.mapNotNull { state.cells[it]?.taskId }).ifEmpty { listOf(parent) }
        // (the list the root row itself is in hangs under nothing)
        if (own.any { SchedulerDomain.isRootTask(state.cells[it]?.taskId) }) return own
        val gone = graph.goneFrom(parent)
        val kept = if (gone.isEmpty()) own else own.filter { id -> state.cells[id]?.taskId.let { it == null || it !in gone || !SchedulerDomain.isPopulatedCell(state, id) } }
        val there = kept.mapNotNullTo(HashSet()) { state.cells[it]?.taskId }
        val more = graph.extraUnder(parent, above).filter { it !in there }.mapNotNull(graph::cellOf).filter { it !in kept }
        if (more.isEmpty()) return kept
        val end = kept.indexOfLast { SchedulerDomain.isPopulatedCell(state, it) } + 1
        return kept.subList(0, end) + more + kept.subList(end, kept.size)
    }

    /** Whether the cell [cellId], drawn under [via], is there by the graph alone: its own row is in another list. */
    fun isBorrowed(state: SchedulerState, cellId: CellId, via: CellId?): Boolean {
        val cell = state.cells[cellId] ?: return false
        val parent = (if (via == null) WellKnownIds.ROOT_TASK else state.cells[via]?.taskId) ?: return false
        if (SchedulerDomain.parentTaskIdOfList(state, cell.parentListId) == parent) return false
        return tasksOf(state)?.isExtra(parent, cell.taskId ?: return false) == true
    }

    /** The tasks under [task] in the graph, in the order they are drawn; [path]: the tasks above, it last. */
    private fun tasksUnder(state: SchedulerState, task: TaskId, path: List<TaskId>): List<TaskId> {
        val own = state.tasks[task]?.childListId?.let { state.lists[it] }?.cellIds.orEmpty()
            .filter { SchedulerDomain.isPopulatedCell(state, it) }.mapNotNull { state.cells[it]?.taskId }.distinct()
        val graph = tasksOf(state) ?: return own
        return (own.filter { it !in graph.goneFrom(task) } + graph.extraUnder(task, path)).distinct()
    }

    // ----- Any element --------------------------------------------------------------------------------

    /** The elements that are no task right under the element [key]: linked under it, or with it as a category no other thing they are under has above it. */
    fun othersUnder(state: SchedulerState, key: String): List<String> {
        fun isTask(k: String) = ElementTree.kindOf(k) == Kind.Task
        val linked = ElementTree.childrenOf(state, key).filterNot(::isTask)
        val members = state.elementCategories.filter { it.parent == key && !isTask(it.child) }.map { it.child }.filter { it !in linked }
        if (members.isEmpty()) return linked
        val above = ElementTree.ascendants(state)
        return linked + members.filter { m -> (ElementCategories.of(state, m) + ElementTree.parentsOf(state, m)).none { it != key && key in above(it) && it !in above(key) } }
    }

    private class TreeMemo(val of: List<Any>, val value: SearchDomain.NavigationTree, val rows: List<SearchDomain.Result>)

    @kotlin.concurrent.Volatile
    private var tree: TreeMemo? = null

    /** The category tree of every element that is in another or holds one. */
    private fun treeOf(state: SchedulerState): TreeMemo {
        // (what a task records or the plan moves changes none of it)
        val of = listOf<Any>(
            state.mdElements, state.elementLinks, state.categories, state.elementCategories, state.categorySubLists, state.graphRules, state.cells, state.lists,
            state.categoryPriorities, state.planQ(), state.tasks.values.map { Triple(it.id, it.title, it.categoryIds) },
            state.panels.filter { it.categoryIds.isNotEmpty() }.map { Triple(it.id, it.startEpochMillis, it.categoryIds) },
        )
        tree?.let { last -> if (of.indices.all { last.of[it] === of[it] || (it > 8 && last.of[it] == of[it]) }) return last }
        val keys = LinkedHashSet<String>()
        for (index in listOf(ElementCategories.directIndex(state), ElementTree.directParents(state))) for ((child, over) in index) { keys += child; keys += over }
        val rows = SearchDomain.resolve(state, keys.toList(), { emptyMap() })
        return TreeMemo(of, SearchDomain.categoryTreeOf(state, rows), rows).also { tree = it }
    }

    /** The kinds whose children are made of something else than what the user put in what: a computed tree, the logs. */
    private val COMPUTED = setOf(Kind.SearchConfiguration, Kind.Context) + SearchDomain.CLAUDE_KINDS

    /**
     * **The rows under [parent]**: an element's key, or the place it has in the category tree ([SearchDomain.nodeKeyOf] of the row opened,
     * itself one of these). [path]: the keys of the elements above it and its own, the last. None of them is under itself.
     */
    fun rows(
        state: SchedulerState, parent: String, path: Collection<String>, windows: List<SearchDomain.WindowEntry> = emptyList(),
        schedulerRuns: List<org.example.project.scheduler.state.SchedulerRunEntry> = emptyList(), claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY,
    ): List<SearchDomain.Result> {
        fun named(keys: List<String>) = SearchDomain.resolve(state, keys.filter { it !in path }.distinct(), { emptyMap() }, windows, schedulerRuns, claudeLogs)
        val atNode = parent.startsWith(SearchDomain.CATEGORY_NODE)
        val kind = ElementTree.kindOf(parent)
        if (!atNode && kind == Kind.Task) {
            val above = path.filter { ElementTree.kindOf(it) == Kind.Task }.map { TaskId(it.substringAfter('/')) }
            return named(tasksUnder(state, TaskId(parent.substringAfter('/')), above.ifEmpty { listOf(TaskId(parent.substringAfter('/'))) }).map(SearchDomain::taskKey) + othersUnder(state, parent))
        }
        val linked = if (atNode) emptyList() else ElementTree.childrenOf(state, parent, claudeLogs)
        if (!atNode && (kind == null || kind in COMPUTED)) return named(linked + othersUnder(state, parent))
        if (!atNode && linked.isEmpty() && state.elementCategories.none { it.parent == parent } && GraphFormulas.graphOf(state)?.placed.orEmpty().values.none { parent in it }) return emptyList()
        val graph = treeOf(state)
        val at = if (atNode) graph.value.rowsOf[parent].orEmpty() else SearchDomain.underElement(state, graph.value, graph.rows, parent)
        // One row an element: where it stands at several places under this one, it opens on what it holds at any.
        val places = at.groupBy(SearchDomain::keyOf)
        val reached = HashSet<String>()
        val open = ArrayList(at)
        val seen = HashSet<String>()
        while (open.isNotEmpty()) open.removeAt(open.size - 1).let { row ->
            reached += SearchDomain.keyOf(row)
            SearchDomain.nodeKeyOf(row).let { node -> if (seen.add(node)) open += graph.value.rowsOf[node].orEmpty() }
        }
        // What is linked here and nowhere lower (a link that closes a loop, what the account alone can name) stays.
        val keys = places.keys + linked.filter { it !in reached }
        val order = linked.withIndex().associate { it.value to it.index }
        val fresh = named(keys.filter { !it.startsWith(Kind.Type.name + "/") }).associateBy(SearchDomain::keyOf)
        return keys.filter { it !in path }.sortedBy { order[it] ?: -1 }.mapNotNull { key ->
            val here = places[key]
            val row = fresh[key] ?: here?.first() ?: return@mapNotNull null
            at(row, here?.singleOrNull()?.let(SearchDomain::nodeKeyOf)?.takeIf { it.startsWith(SearchDomain.CATEGORY_NODE) })
        }
    }

    /** [row] at the place [node] of the category tree; null: wherever it is. */
    internal fun at(row: SearchDomain.Result, node: String?): SearchDomain.Result = when (row) {
        is SearchDomain.TaskResult -> row.copy(node = node)
        is SearchDomain.ItemResult -> row.copy(node = node)
    }

    /** Takes [child] out of [parent]: the category it has there, else the link. Null: it is there by something else (its sub-list, its text, the logs). */
    fun takenOut(state: SchedulerState, parent: String, child: String, claudeLogs: ClaudeLogCatalog = ClaudeLogCatalog.EMPTY): List<org.example.project.scheduler.state.SchedulerIntent>? {
        if (child in ElementTree.childrenOf(state, parent, claudeLogs)) {
            return if (ElementTree.canUnlink(state, parent, child, claudeLogs)) ElementTree.parentIntents(state, listOf(child), parent, on = false) else null
        }
        if (state.elementCategories.none { it.parent == parent && it.child == child }) return null
        return listOf(org.example.project.scheduler.state.SchedulerIntent.SetElementCategories(child, ElementCategories.of(state, child) - parent))
    }
}
