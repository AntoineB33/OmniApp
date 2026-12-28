package org.example.project.scheduler.domain

import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.WellKnownIds
import org.example.project.scheduler.state.SchedulerState

/** `docs/general/DAG.md`: the priority of [task] relative to [relativeTo], a task it is under by its categories. Synced, one row per pair. */
data class CategoryPriority(val task: TaskId, val relativeTo: TaskId, val share: Double) {
    val id: String get() = task.value + ">" + relativeTo.value
}

/**
 * **The tasks that are on the line at the same time** (`docs/general/DAG.md`): what the categories and the category sub-lists of an
 * account's tasks say of its plan. Null ([of]) for an account whose tasks have neither: its plan is one task after another.
 *
 * What follows from them alone, with `docs/general/defaults.md` read per sub-list:
 * - the tasks of one sub-list keep each other out, and share their parent's time among themselves ([priorityByCategories],
 *   [sameGroup]); children in no sub-list are one group;
 * - a parent needs one of the tasks of each group: the first group is planned as its parent always was, each other one is a
 *   LANE laid over it, where one of the first is ([Lane.under]);
 * - a task needs every one of its categories ([Lanes.needs]): it is laid over them, where they all are.
 *
 * A task that is a category is still planned itself (`A` at 40 % of the main tree, `F` at 10 % over it), unless what is under it alone
 * takes the whole of its time, or it is a tree's root: then those stand for it ([Lanes.groupings]), as sub-tasks do.
 */
object TaskLanes {
    /** A line of tasks one after another, laid over those before it. [under]: one of them is there wherever this one is (none: anywhere). */
    class Lane(val id: String, val tasks: List<TaskId>, val under: Set<TaskId>)

    class Lanes(
        /** The tasks planned by their categories, though no cell gives them time. */
        val planned: Set<TaskId>,
        val groupings: Set<TaskId>,
        /** The lanes over the main one, each after those it needs. */
        val over: List<Lane>,
        /** The tasks that are there wherever a task is. */
        val needs: Map<TaskId, Set<TaskId>>,
        private val laneOf: Map<TaskId, String>,
        private val kids: Map<TaskId, Set<TaskId>>,
    ) {
        /** The lane [task] is planned in ([MAIN] or one of [over]); null where it is not planned. */
        fun laneOf(task: TaskId): String? = laneOf[task]

        fun isOver(task: TaskId): Boolean = laneOf[task].let { it != null && it != MAIN }

        /** [task] and what is under it, by the tree and by the categories. */
        fun subtree(task: TaskId): Set<TaskId> {
            val out = LinkedHashSet<TaskId>()
            val open = ArrayDeque(listOf(task))
            while (open.isNotEmpty()) open.removeLast().let { if (out.add(it)) open.addAll(kids[it].orEmpty()) }
            return out
        }

        /** [task] with all that is there wherever it is. */
        fun withNeeds(task: TaskId): Set<TaskId> {
            val out = LinkedHashSet<TaskId>()
            val open = ArrayDeque(listOf(task))
            while (open.isNotEmpty()) open.removeLast().let { if (out.add(it)) open.addAll(needs[it].orEmpty()) }
            return out
        }

        /** Whether [a] and [b] cannot be on the line together: neither is under the other, and in some lane each has its own. */
        fun apart(a: TaskId, b: TaskId): Boolean {
            if (a == b || b in subtree(a) || a in subtree(b)) return false
            fun byLane(task: TaskId): Map<String, Set<TaskId>> =
                (if (task in laneOf) withNeeds(task) else subtree(task)).filter { it in laneOf }.groupBy({ laneOf.getValue(it) }, { it }).mapValues { it.value.toSet() }
            val (x, y) = byLane(a) to byLane(b)
            if (x.isEmpty() || y.isEmpty()) return true
            return x.any { (lane, mine) -> y[lane]?.none { it in mine } == true }
        }

        /** What the lane [lane] is asked for where [task] is: itself, or what it needs there; null where it asks nothing of it. */
        fun standsFor(task: TaskId, lane: String): TaskId? = withNeeds(task).firstOrNull { laneOf[it] == lane }

        /**
         * The part of its lane each task of [lane] is given where it may be: its [priorities] over the part of the time what it needs is
         * there. What they leave of 1 is nobody's.
         */
        fun sharesIn(lane: Lane, priorities: Map<TaskId, Double>): Map<TaskId, Double> {
            val main = laneOf.entries.sumOf { (t, l) -> if (l == MAIN) priorities[t] ?: 0.0 else 0.0 }
            fun there(task: TaskId): Double =
                (priorities[task] ?: 0.0).let { if (laneOf[task] == MAIN && main > 0.0) it / main else it }.coerceIn(0.0, 1.0)
            return lane.tasks.associateWith { t ->
                val needed = needs[t].orEmpty()
                val where = if (needed.isEmpty()) (if (lane.under.isEmpty()) 1.0 else lane.under.sumOf(::there).coerceAtMost(1.0)) else needed.fold(1.0) { q, p -> q * there(p) }
                val asked = priorities[t] ?: 0.0
                if (asked <= 0.0) 0.0 else if (where <= asked) 1.0 else asked / where
            }
        }
    }

    const val MAIN: String = ""

    private fun taskOf(key: String): TaskId? = key.substringAfter('/', "").takeIf { it.isNotEmpty() && key == SearchDomain.taskKey(TaskId(it)) }?.let(::TaskId)

    private class Asked(val categories: Any, val subLists: Any, val value: Boolean)

    @kotlin.concurrent.Volatile
    private var asked: Asked? = null

    /** Whether a task of [state] has a task as a category, or is in a sub-list. */
    fun any(state: SchedulerState): Boolean {
        if (state.elementCategories.isEmpty() && state.categorySubLists.isEmpty()) return false
        asked?.let { if (it.categories === state.elementCategories && it.subLists === state.categorySubLists) return it.value }
        val value = state.categorySubLists.any { taskOf(it.element) != null } || state.elementCategories.any { taskOf(it.parent) != null && taskOf(it.child) != null }
        return value.also { asked = Asked(state.elementCategories, state.categorySubLists, it) }
    }

    /** The cells of [cells], of one list, that share its time with [cell]: those of its sub-list, or those of none. */
    fun sameGroup(state: SchedulerState, cell: CellId, cells: List<CellId>): List<CellId> {
        if (state.categorySubLists.isEmpty()) return cells
        val index = ElementCategories.subListIndex(state)
        fun group(id: CellId): String? = state.cells[id]?.taskId?.let { index[SearchDomain.taskKey(it)] }
        val own = group(cell)
        return cells.filter { group(it) == own }
    }

    // ----- What is under what -------------------------------------------------------------------------

    /** The tasks and what they are under, by the tree and by the categories. */
    internal class Under(state: SchedulerState) {
        val group: Map<TaskId, String> = state.categorySubLists.mapNotNull { m -> taskOf(m.element)?.let { it to m.list } }.toMap()

        /** The tasks each is under in the tree: not the root of all trees for one that holds none of its time (created as no one's child). */
        val inTree = HashMap<TaskId, LinkedHashSet<TaskId>>()
        val categories = HashMap<TaskId, LinkedHashSet<TaskId>>()
        val kids = HashMap<TaskId, LinkedHashSet<TaskId>>()

        /** Planned by where they are: from the root of all trees down, by either. */
        val reached = LinkedHashSet<TaskId>()
        val pins: Map<TaskId, List<CategoryPriority>> = state.categoryPriorities.groupBy { it.task }

        init {
            for (cell in state.cells.values.sortedBy { it.id.value }) {
                val task = cell.taskId ?: continue
                if (!SchedulerDomain.isPopulatedCell(state, cell.id) || SchedulerDomain.isRootTask(task)) continue
                val parent = SchedulerDomain.parentTaskIdOfList(state, cell.parentListId) ?: continue
                if (cell.parentListId == state.rootListId && cell.weightFormula.isBlank() && cell.priorityWeights.isNotEmpty() && cell.priorityWeights.all { it <= 0.0 }) continue
                inTree.getOrPut(task) { LinkedHashSet() } += parent
                kids.getOrPut(parent) { LinkedHashSet() } += task
            }
            for (link in state.elementCategories.sortedBy { it.id }) {
                val parent = taskOf(link.parent)?.takeIf { it in state.tasks } ?: continue
                val child = taskOf(link.child)?.takeIf { state.tasks[it]?.title?.isNotBlank() == true && it != parent } ?: continue
                categories.getOrPut(child) { LinkedHashSet() } += parent
                kids.getOrPut(parent) { LinkedHashSet() } += child
            }
            val open = ArrayDeque(listOf(WellKnownIds.ROOT_TASK))
            while (open.isNotEmpty()) for (kid in kids[open.removeLast()].orEmpty()) if (reached.add(kid)) open.addLast(kid)
        }

        /** Whether its categories alone give [task] its time. */
        fun byCategories(task: TaskId): Boolean = task !in inTree && task in categories && task in reached

        fun above(task: TaskId): Set<TaskId> = inTree[task].orEmpty() + categories[task].orEmpty()

        /** Its priority stated relative to a task it is under. */
        fun pinOf(task: TaskId): CategoryPriority? {
            val pins = pins[task] ?: return null
            val above = LinkedHashSet<TaskId>()
            val open = ArrayDeque(above(task).toList())
            while (open.isNotEmpty()) open.removeLast().let { if (above.add(it)) open.addAll(above(it)) }
            return pins.firstOrNull { it.relativeTo in above }
        }

        /** The children of [parent] that share its time with those of the sub-list [list] (null: of none). */
        fun groupOf(parent: TaskId, list: String?): List<TaskId> = kids[parent].orEmpty().filter { group[it] == list }

        /** What each unpinned child of [parent] in [list] is given of its time, [absolute] being the priorities. */
        fun freeShare(parent: TaskId, list: String?, absolute: (TaskId) -> Double): Double {
            val members = groupOf(parent, list)
            val (pinned, free) = members.partition { byCategories(it) && pinOf(it) != null }
            val whole = absolute(parent)
            if (free.isEmpty() || whole <= 0.0) return 0.0
            return (1.0 - pinned.sumOf(absolute) / whole).coerceAtLeast(0.0) / free.size
        }
    }

    private class UnderMemo(val on: List<Any>, val value: Under)

    @kotlin.concurrent.Volatile
    private var under: UnderMemo? = null

    private fun readOf(state: SchedulerState): List<Any> =
        listOf(state.tasks, state.lists, state.cells, state.elementCategories, state.categorySubLists, state.categoryPriorities)

    private fun same(a: List<Any>, b: List<Any>): Boolean = a.indices.all { a[it] === b[it] }

    internal fun underOf(state: SchedulerState): Under? {
        if (!any(state)) return null
        val on = readOf(state)
        under?.let { if (same(it.on, on)) return it.value }
        return Under(state).also { under = UnderMemo(on, it) }
    }

    /** The priority of a task its categories alone give one ([Under.byCategories]): the one stated, else its part of what its siblings leave of each of its categories. */
    internal fun priorityByCategories(under: Under, task: TaskId, absolute: (TaskId) -> Double): Double {
        under.pinOf(task)?.let { return it.share * absolute(it.relativeTo) }
        return under.categories[task].orEmpty().sumOf { absolute(it) * under.freeShare(it, under.group[task], absolute) }.coerceAtMost(1.0)
    }

    /** What the children of [parent] in the tree and in [list] share of its time, beside those its categories give it. */
    internal fun partInTree(under: Under, parent: TaskId, list: String?, absolute: (TaskId) -> Double): Double {
        val members = under.groupOf(parent, list)
        if (members.none(under::byCategories)) return 1.0
        return under.freeShare(parent, list, absolute) * members.count { !under.byCategories(it) }
    }

    // ----- The lanes ----------------------------------------------------------------------------------

    private class LanesMemo(val on: List<Any>, val value: Lanes)

    @kotlin.concurrent.Volatile
    private var lanes: LanesMemo? = null

    fun of(state: SchedulerState): Lanes? {
        val under = underOf(state) ?: return null
        val on = readOf(state)
        lanes?.let { if (same(it.on, on)) return it.value }
        return laid(state, under).also { lanes = LanesMemo(on, it) }
    }

    /**
     * What a priority of [task] can be stated relative to beside its place in the task tree: the tasks it is under by its categories,
     * and the roots of the trees, whose categories it may not have yet. None for one the task tree gives its time.
     */
    fun relativeToOf(state: SchedulerState, task: TaskId): List<TaskId> {
        val under = underOf(state) ?: Under(state)
        if (task in under.inTree || task !in state.tasks) return emptyList()
        val out = LinkedHashSet<TaskId>()
        val open = ArrayDeque(under.above(task).toList())
        while (open.isNotEmpty()) open.removeFirst().let { if (it != task && it != WellKnownIds.ROOT_TASK && out.add(it)) open.addAll(under.above(it)) }
        out += under.pins[task].orEmpty().map { it.relativeTo }
        out += under.inTree.filterValues { WellKnownIds.ROOT_TASK in it }.keys.sortedBy { it.value }
        return out.filter { it in state.tasks && it != task }
    }

    /** The tasks each task is a category of, itself ([SchedulerState.elementCategories]). */
    fun categorizedIn(state: SchedulerState): Map<TaskId, List<TaskId>> =
        underOf(state)?.categories.orEmpty().entries.flatMap { (child, parents) -> parents.map { it to child } }.groupBy({ it.first }, { it.second })

    /** Whether [task], a leaf of the tree, is there only by the tasks it is a category of. */
    fun isGrouping(state: SchedulerState, task: TaskId): Boolean = any(state) && of(state)?.groupings?.contains(task) == true

    fun isPlannedByCategories(state: SchedulerState, task: TaskId): Boolean = any(state) && of(state)?.planned?.contains(task) == true

    /** Whether what ran as [a] was in the place of [b]: a task laid over another leaves it where it was. */
    fun inTheSameLane(state: SchedulerState, a: TaskId, b: TaskId): Boolean = of(state)?.let { it.laneOf(a) == it.laneOf(b) } ?: true

    private fun laid(state: SchedulerState, under: Under): Lanes {
        val root = WellKnownIds.ROOT_TASK
        val weights = SchedulerDomain.absoluteTaskPriorities(state, withEvolutions = false)
        fun priority(t: TaskId) = if (t == root) 1.0 else weights[t] ?: 0.0
        fun filled(parent: TaskId, list: String?): Boolean {
            val members = under.groupOf(parent, list)
            return members.any { !(under.byCategories(it) && under.pinOf(it) != null) } || members.sumOf(::priority) >= priority(parent) * (1.0 - EPS)
        }
        val groupings = under.kids.keys.filterTo(HashSet()) { p ->
            p != root && SchedulerDomain.isLeafInTree(state, p) &&
                under.kids.getValue(p).groupBy { under.group[it] }.any { (list, members) ->
                    if (root in under.above(p)) members.any { under.above(it) == setOf(p) }
                    else members.all { under.above(it) == setOf(p) } && filled(p, list)
                }
        }
        fun stoodFor(t: TaskId) = t == root || t in groupings || !SchedulerDomain.isLeafInTree(state, t)
        val held = state.cells.values.mapNotNullTo(HashSet()) { it.taskId }
        val leaves = state.tasks.values.filter { t ->
            t.title.isNotBlank() && !SchedulerDomain.isRootTask(t.id) && !stoodFor(t.id) && (t.id in held || t.id in under.reached || t.fulfilment.isNotEmpty())
        }.map { it.id }.sortedBy { it.value }

        // What each is laid over: its categories that are planned themselves, and those of what it stands for.
        val needs = HashMap<TaskId, Set<TaskId>>()
        fun needsOf(t: TaskId, below: Set<TaskId> = emptySet()): Set<TaskId> {
            needs[t]?.let { return it }
            if (t in below) return emptySet()
            val out = LinkedHashSet<TaskId>()
            for (c in under.categories[t].orEmpty()) if (stoodFor(c)) out += needsOf(c, below + t) else out += c
            under.inTree[t]?.firstOrNull()?.let { out += needsOf(it, below + t) }
            out -= t
            if (below.isEmpty()) needs[t] = out
            return out
        }
        for (t in leaves) needsOf(t)

        // The parent a sub-list is planned under: the one most of its members have.
        val parentOfList = under.group.entries.groupBy({ it.value }, { it.key }).mapValues { (_, members) ->
            members.flatMap { under.above(it) }.groupingBy { it }.eachCount().entries.sortedWith(compareBy({ -it.value }, { it.key.value })).firstOrNull()?.key
        }
        fun parentOf(t: TaskId): TaskId? = under.group[t]?.let { parentOfList[it] } ?: under.above(t).firstOrNull { stoodFor(it) }
        val first = HashMap<TaskId, String?>()
        fun firstGroup(p: TaskId): String? = first.getOrPut(p) {
            val groups = under.kids[p].orEmpty().filter { k -> needsOf(k).isEmpty() && parentOf(k) == p }.map { under.group[it] }.distinct()
            if (null in groups) null else groups.filterNotNull().sortedWith(compareBy({ !filled(p, it) }, { it })).firstOrNull()
        }
        fun laneOf(t: TaskId, below: Set<TaskId> = emptySet()): String {
            val p = parentOf(t)
            if (t == root || p == null || t in below) return MAIN
            val list = under.group[t]
            return if (list == firstGroup(p)) laneOf(p, below + t) else "list/" + (list ?: p.value)
        }

        val lane = HashMap<TaskId, String>()
        // Those laid over what they need: siblings by one of those keep each other out.
        val over = leaves.filter { needsOf(it).isNotEmpty() }
        val with = HashMap<TaskId, TaskId>()
        fun lead(t: TaskId): TaskId { var x = t; while (with[x] != null && with[x] != x) x = with.getValue(x); return x }
        for (of in over.filter { it !in under.group }.flatMap { t -> needsOf(t).map { it to t } }.groupBy({ it.first }, { it.second }).values) {
            for (t in of) { val (a, b) = lead(of.first()) to lead(t); if (a != b) with[maxOf(a, b, compareBy { it.value })] = minOf(a, b, compareBy { it.value }) }
        }
        for (t in leaves) lane[t] = if (needsOf(t).isEmpty()) laneOf(t) else under.group[t]?.let { "list/$it" } ?: ("with/" + lead(t).value)

        val kids: Map<TaskId, Set<TaskId>> = under.kids
        val all = Lanes(leaves.filterTo(HashSet()) { it in under.reached }, groupings, emptyList(), needs.filterKeys { it in lane }, lane, kids)
        val byLane = leaves.groupBy { lane.getValue(it) }.filterKeys { it != MAIN }.map { (id, tasks) ->
            // One of the first group of the parent whose other group this is.
            val p = parentOf(tasks.first()).takeIf { tasks.any { t -> needsOf(t).isEmpty() } }
            val firsts = if (p == null || p == root) emptySet() else laneOf(p).let { own -> all.subtree(p).filterTo(LinkedHashSet()) { lane[it] == own } }
            Lane(id, tasks, firsts)
        }.sortedBy { it.id }
        // Each after those it needs.
        val ordered = ArrayList<Lane>()
        val left = byLane.toMutableList()
        while (left.isNotEmpty()) {
            val waiting = left.mapTo(HashSet()) { it.id }
            val next = left.firstOrNull { l -> (l.under + l.tasks.flatMap { needsOf(it) }).none { t -> lane[t].let { it != l.id && it in waiting } } } ?: left.first()
            ordered += next
            left -= next
        }
        return Lanes(all.planned, groupings, ordered, all.needs, lane, kids)
    }

    private const val EPS = 1e-6
}
