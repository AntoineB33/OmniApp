package org.example.project.scheduler.domain

import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.WellKnownIds
import org.example.project.scheduler.state.SchedulerState

/** `docs/general/directed graph.md`: the priority of [task] relative to [relativeTo], a task it is under by its categories. Synced, one row per pair. */
data class CategoryPriority(val task: TaskId, val relativeTo: TaskId, val share: Double) {
    val id: String get() = task.value + ">" + relativeTo.value
}

/**
 * **The tasks that are on the line at the same time** (`docs/general/directed graph.md`): what the categories and the category sub-lists of an
 * account's tasks say of its plan. Null ([of]) for an account whose tasks have neither: its plan is one task after another.
 *
 * What follows from them alone, with `docs/general/directed graph.md` read per sub-list:
 * - the tasks of one sub-list keep each other out, and share their parent's time among themselves ([priorityByCategories],
 *   [sameGroup]);
 * - children in no sub-list share it among themselves too, and may be there together (user 2026-12-28: *"they can overlap"*):
 *   they are planned one after another where their parts fit in their parent's time, those that do not in a lane more;
 * - a parent needs one of the tasks of each sub-list: the first group is planned as its parent always was, each other one is a
 *   LANE laid over it, where one of the first is ([Lane.under]);
 * - a task needs every one of its categories ([Lanes.needs]): it is laid over them, where they all are.
 *
 * A task that is a category is still planned itself (`A` at 40 % of the main tree, `F` at 10 % over it), unless what is under it alone
 * takes the whole of its time, or it is a tree's root: then those stand for it ([Lanes.groupings]), as sub-tasks do.
 */
object TaskLanes {
    /** A line of tasks one after another, laid over those before it. [under]: one of them is there wherever this one is (none: anywhere). */
    class Lane(val id: String, val tasks: List<TaskId>, val under: Set<TaskId>)

    class Lanes internal constructor(
        /** The tasks planned by their categories, though no cell gives them time. */
        val planned: Set<TaskId>,
        val groupings: Set<TaskId>,
        /** The lanes over the main one, each after those it needs. */
        val over: List<Lane>,
        /** The tasks that are there wherever a task is. */
        val needs: Map<TaskId, Set<TaskId>>,
        /** Of a task under one of several ([Under.eachOf]): one of these is there whole wherever it is, beside what it [needs]. */
        val needsOneOf: Map<TaskId, List<Set<TaskId>>>,
        private val laneOf: Map<TaskId, String>,
        private val under: Under,
    ) {
        private val kids: Map<TaskId, Set<TaskId>> get() = under.kids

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

        /** [task] with all that is there wherever it is; of several one of which must be, the first. */
        fun withNeeds(task: TaskId): Set<TaskId> {
            val out = LinkedHashSet<TaskId>()
            val open = ArrayDeque(listOf(task))
            while (open.isNotEmpty()) open.removeLast().let { if (out.add(it)) open.addAll(needs[it].orEmpty() + needsOneOf[it]?.first().orEmpty()) }
            return out
        }

        /**
         * Whether [a] and [b] cannot be on the line together: neither is under the other, and whatever way up the tree each is there
         * by, two of what is there with them are of one sub-list. A task that is nowhere is kept from all others.
         */
        fun apart(a: TaskId, b: TaskId): Boolean {
            if (a == b || b in subtree(a) || a in subtree(b)) return false
            val (x, y) = under.waysWith(a) to under.waysWith(b)
            if (x.isEmpty() || y.isEmpty()) return true
            // (a sub-list may hold a task and one it is under: what is there with both keeps neither out)
            return x.all { mine -> y.all { its -> mine.any { (list, tasks) -> its[list]?.let { of -> tasks.any { it !in of } && of.any { it !in tasks } } == true } } }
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
                val oneOf = needsOneOf[t]?.sumOf { of -> of.fold(1.0) { q, p -> q * there(p) } }?.coerceAtMost(1.0)
                val where = if (oneOf != null) needed.fold(oneOf) { q, p -> q * there(p) } else if (needed.isEmpty()) (if (lane.under.isEmpty()) 1.0 else lane.under.sumOf(::there).coerceAtMost(1.0)) else needed.fold(1.0) { q, p -> q * there(p) }
                val asked = priorities[t] ?: 0.0
                if (asked <= 0.0) 0.0 else if (where <= asked) 1.0 else asked / where
            }
        }
    }

    const val MAIN: String = ""

    internal fun taskOf(key: String): TaskId? = key.substringAfter('/', "").takeIf { it.isNotEmpty() && key == SearchDomain.taskKey(TaskId(it)) }?.let(::TaskId)

    private class Asked(val categories: Any, val subLists: Any, val rules: Any, val value: Boolean)

    @kotlin.concurrent.Volatile
    private var asked: Asked? = null

    /** Whether a task of [state] has a task as a category, or is in a sub-list. */
    fun any(state: SchedulerState): Boolean {
        if (state.elementCategories.isEmpty() && state.categorySubLists.isEmpty() && state.graphRules.isEmpty()) return false
        asked?.let { if (it.categories === state.elementCategories && it.subLists === state.categorySubLists && it.rules === state.graphRules) return it.value }
        val value = state.categorySubLists.any { taskOf(it.element) != null } || state.elementCategories.any { taskOf(it.parent) != null && taskOf(it.child) != null } ||
            state.graphRules.any { it.kind == GraphRule.Kind.Formula && taskOf(it.element) != null }
        return value.also { asked = Asked(state.elementCategories, state.categorySubLists, state.graphRules, it) }
    }

    /** The cells of [cells], of one list, that share its time with [cell]: those of its sub-list, or those of none. */
    fun sameGroup(state: SchedulerState, cell: CellId, cells: List<CellId>): List<CellId> {
        if (state.categorySubLists.isEmpty()) return cells
        val index = ElementCategories.subListIndex(state)
        fun group(id: CellId): String? = state.cells[id]?.taskId?.let { index[SearchDomain.taskKey(it)] }
        val own = group(cell)
        return cells.filter { group(it) == own }
    }

    /** The row under the root of all trees of a task created as no one's child: it gives it none of its time. */
    internal fun isTimelessRow(state: SchedulerState, cell: org.example.project.scheduler.model.Cell): Boolean =
        cell.parentListId == state.rootListId && cell.weightFormula.isBlank() && cell.priorityWeights.isNotEmpty() && cell.priorityWeights.all { it <= 0.0 }

    // ----- What is under what -------------------------------------------------------------------------

    /** The tasks and what they are under, by the tree and by the categories. */
    internal class Under(private val state: SchedulerState) {
        val group: Map<TaskId, String> = state.categorySubLists.mapNotNull { m -> taskOf(m.element)?.let { it to m.list } }.toMap()

        /** What the lists of the graph refuse ([GraphRules]). */
        val rules: GraphRules.OfTasks by lazy {
            GraphRules.OfTasks(state.graphRules) { of -> reached.filter { GraphRules.matches(SearchDomain.taskKey(it), of, ::keysAbove) } }
        }

        /** The tasks each is under in the tree: not the root of all trees for one that holds none of its time (created as no one's child). */
        val inTree = HashMap<TaskId, LinkedHashSet<TaskId>>()
        private val timeless = HashSet<TaskId>()
        val categories = HashMap<TaskId, LinkedHashSet<TaskId>>()
        val kids = HashMap<TaskId, LinkedHashSet<TaskId>>()

        /** What the formulas that are no list say, and the tasks each puts a task right under. */
        internal val formulas: GraphFormulas.Graph? = GraphFormulas.graphOf(state)
        private val byFormula = HashMap<TaskId, List<TaskId>>()

        /** Whether the formula of [task] says what it is under. */
        fun isByFormula(task: TaskId): Boolean = task in byFormula

        /** Planned by where they are: from the root of all trees down, by either. */
        val reached = LinkedHashSet<TaskId>()
        val pins: Map<TaskId, List<CategoryPriority>> = state.categoryPriorities.groupBy { it.task }
        /** The reader of [SchedulerDomain.nominalPriorities], its sums kept from one DAG to the next. */
        internal var nominal: SchedulerDomain.PriorityReader? = null

        init {
            // (what closes a loop is under nothing by it: [TaskLoops])
            val closing = TaskLoops.of(state)
            for (cell in state.cells.values.sortedBy { it.id.value }) {
                val task = cell.taskId ?: continue
                if (!SchedulerDomain.isPopulatedCell(state, cell.id) || SchedulerDomain.isRootTask(task) || cell.id in closing.cells) continue
                val parent = SchedulerDomain.parentTaskIdOfList(state, cell.parentListId) ?: continue
                if (isTimelessRow(state, cell)) { timeless += task; continue }
                inTree.getOrPut(task) { LinkedHashSet() } += parent
                kids.getOrPut(parent) { LinkedHashSet() } += task
            }
            for (link in state.elementCategories.sortedBy { it.id }) {
                if (link.id in closing.links) continue
                val (parent, child) = TaskLoops.tasksOf(state, link) ?: continue
                categories.getOrPut(child) { LinkedHashSet() } += parent
                kids.getOrPut(parent) { LinkedHashSet() } += child
            }
            for ((key, of) in formulas?.placed.orEmpty().entries.sortedBy { it.key }) {
                val child = taskOf(key)?.takeIf { state.tasks[it]?.title?.isNotBlank() == true } ?: continue
                val on = of.mapNotNull(::taskOf).filter { it in state.tasks }.ifEmpty { continue }
                byFormula[child] = on
                for (parent in on) { categories.getOrPut(child) { LinkedHashSet() } += parent; kids.getOrPut(parent) { LinkedHashSet() } += child }
            }
            val open = ArrayDeque(listOf(WellKnownIds.ROOT_TASK))
            while (open.isNotEmpty()) for (kid in kids[open.removeLast()].orEmpty()) if (reached.add(kid)) open.addLast(kid)
        }

        /**
         * What is there with [task], itself included, by sub-list: one map for each way up the tree (*"T needs one of its parents"*,
         * and all its categories), [WAYS] at most. None for a task that is nowhere.
         */
        fun waysWith(task: TaskId): List<Map<String, Set<TaskId>>> = ways[task].orEmpty()

        private val ways: Map<TaskId, List<Map<String, Set<TaskId>>>> by lazy {
            val known = HashMap<TaskId, List<Set<TaskId>>>()
            fun up(t: TaskId, below: Set<TaskId>): List<Set<TaskId>> {
                if (t == WellKnownIds.ROOT_TASK) return listOf(emptySet())
                known[t]?.let { return it }
                var out = inTree[t].orEmpty().filter { it !in below }.flatMap { up(it, below + t) }.distinct().take(WAYS).ifEmpty { listOf(emptySet()) }
                val each = eachOf(t)
                if (each.isNotEmpty()) {
                    val theirs = each.filter { it !in below }.flatMap { up(it, below + t) }.distinct()
                    if (theirs.isNotEmpty()) out = out.flatMap { mine -> theirs.map { mine + it } }.distinct().take(WAYS)
                }
                for (c in categories[t].orEmpty()) if (c !in below && each.isEmpty()) {
                    val theirs = up(c, below + t)
                    out = out.flatMap { mine -> theirs.map { mine + it } }.distinct().take(WAYS)
                }
                return out.map { it + t }.also { if (below.isEmpty()) known[t] = it }
            }
            // (a tree under the root that holds none of its time is somewhere all the same; one that is under nothing is not)
            val somewhere = LinkedHashSet(reached + timeless)
            val open = ArrayDeque(somewhere)
            while (open.isNotEmpty()) for (kid in kids[open.removeLast()].orEmpty()) if (somewhere.add(kid)) open.addLast(kid)
            somewhere.associateWith { t -> up(t, emptySet()).map { there -> there.filter { it in group }.groupBy(group::getValue).mapValues { it.value.toSet() } } }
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

        private val aboveAll = HashMap<TaskId, Set<TaskId>>()

        /** Every task [task] is under, by either, at any height. */
        fun aboveAll(task: TaskId): Set<TaskId> = aboveAll.getOrPut(task) {
            val out = LinkedHashSet<TaskId>()
            val open = ArrayDeque(above(task).toList())
            while (open.isNotEmpty()) open.removeLast().let { if (out.add(it)) open.addAll(above(it)) }
            out
        }

        /** [task] and what is under it, by either. */
        fun subtree(task: TaskId): Set<TaskId> {
            val out = LinkedHashSet<TaskId>()
            val open = ArrayDeque(listOf(task))
            while (open.isNotEmpty()) open.removeLast().let { if (out.add(it)) open.addAll(kids[it].orEmpty()) }
            return out
        }

        /** The nodes of the sub-lists that have several. */
        private val nodes: Map<String, Set<TaskId>> =
            state.graphRules.filter { it.kind == GraphRule.Kind.EachNode }.groupBy({ it.element }, { taskOf(it.other) }).mapValues { it.value.filterNotNull().toSet() }.filterValues { it.size > 1 }

        val hasEach: Boolean get() = nodes.isNotEmpty() || byFormula.values.any { it.size > 1 }

        private val each = HashMap<TaskId, List<TaskId>>()

        /**
         * `docs/general/directed graph.md`: *"A "sub-list" associated to nodes P means that any branch from a node P has at one point this exact
         * sub-list"*: the nodes P [task] is under by its sub-list, where they are several — under each of them, and there with ONE of them. Its other
         * categories are above it all the same, so a node they are not above is none. Empty: it is there with all of its categories.
         * So is a task its formula puts under several ([GraphFormulas.Graph.placesOf], which reads the rest of what it asks).
         */
        fun eachOf(task: TaskId): List<TaskId> {
            byFormula[task]?.let { if (it.size > 1) return it }
            if (nodes.isEmpty()) return emptyList()
            return each.getOrPut(task) {
                val of = categories[task].orEmpty()
                val among = nodes[group[task]].orEmpty().filter { it in of }
                if (among.size < 2) emptyList() else (of - among.toSet()).let { rest -> among.filter { n -> rest.all { it in aboveAll(n) } } }
            }
        }

        /** The part of [task] that is under each of what it is right under: a priority pinned is shared evenly among its nodes. */
        private fun partUnderEach(task: TaskId): Double = if (byCategories(task)) eachOf(task).size.let { if (it > 1) 1.0 / it else 1.0 } else 1.0

        private val homes = HashMap<TaskId, List<TaskId>>()

        /** What [task] is right under in the DAG: of its categories, those above no other of them. One in the tree is wherever the tree has it. */
        fun homesOf(task: TaskId): List<TaskId> = homes.getOrPut(task) {
            if (!byCategories(task)) inTree[task].orEmpty().toList()
            else eachOf(task).ifEmpty { categories.getValue(task).let { of -> of.filter { c -> of.none { it != c && c in aboveAll(it) && it !in aboveAll(c) } } } }
        }

        /** Whether [task] is right under several at once: it needs all of its categories, where one in the tree needs one of its parents. */
        fun needsSeveral(task: TaskId): Boolean = byCategories(task) && eachOf(task).isEmpty() && homesOf(task).size > 1

        /** The tasks right under [task] in the DAG, those that need others beside it aside. */
        fun directOf(task: TaskId): List<TaskId> = direct.getOrPut(task) { kids[task].orEmpty().filter { !needsSeveral(it) && task in homesOf(it) } }

        private val direct = HashMap<TaskId, List<TaskId>>()

        /** Where the groups of a parent that has several stand ([TaskDag]). Read once the priorities can be. */
        val placement: TaskDag.Placement by lazy {
            TaskDag.of(state, this) { hosts -> SchedulerDomain.nominalPriorities(state, this, hosts) }
        }

        /** What [members], under [parent], and what is under them must hold: the priorities pinned relative to [parent] or to what is above it. */
        fun neededBy(members: List<TaskId>, parent: TaskId, absolute: (TaskId) -> Double): Double {
            if (pins.isEmpty()) return 0.0
            val from = aboveAll(parent) + parent
            fun need(t: TaskId, below: Set<TaskId>): Double {
                if (t in below) return 0.0
                if (byCategories(t)) pinOf(t)?.let { if (it.relativeTo in from) return partUnderEach(t) * it.share * absolute(it.relativeTo) }
                return partUnderEach(t) * (directOf(t).groupBy { group[it] }.values.maxOfOrNull { of -> of.sumOf { need(it, below + t) } } ?: 0.0)
            }
            return members.sumOf { need(it, emptySet()) }
        }

        /** How long all of [tasks] are there together, by where the DAG has them; null where none of its paths goes through them all. */
        fun meeting(tasks: List<TaskId>, hosts: Map<TaskDag.Group, List<TaskId>>, absolute: (TaskId) -> Double): Double? {
            fun within(t: TaskId, of: TaskId, below: Set<TaskId>): Double {
                if (t == of || of in aboveAll(t)) return 1.0
                if (t in below) return 0.0
                val home = homesOf(t).firstOrNull() ?: return 0.0
                val on = hosts[TaskDag.Group(home, group[t])] ?: return within(home, of, below + t)
                val whole = on.sumOf(absolute)
                return if (whole <= 0.0) 0.0 else on.sumOf { absolute(it) * within(it, of, below + t) } / whole
            }
            return tasks.mapNotNull { t -> tasks.filter { it != t }.fold(absolute(t)) { q, of -> q * within(t, of, emptySet()) }.takeIf { it > 0.0 } }.maxOrNull()
        }

        /** The time the children of [parent] in [list] are given: all of its own, or that of what they stand under. */
        fun roomOf(parent: TaskId, list: String?, hosts: Map<TaskDag.Group, List<TaskId>>, absolute: (TaskId) -> Double): Double =
            if (hosts.isEmpty()) absolute(parent) else hosts[TaskDag.Group(parent, list)]?.sumOf(absolute) ?: absolute(parent)

        /** The children of [parent] that share its time with those of the sub-list [list] (null: of none). */
        fun groupOf(parent: TaskId, list: String?): List<TaskId> = kids[parent].orEmpty().filter { group[it] == list && parent in homesOf(it) }

        /**
         * `docs/general/directed graph.md`: **what the tasks that allow other descendants take beside those they must have**
         * ([GraphRule.Kind.AllowsOthers]), by the task taking them, as the groups stand under [hosts]: *"For every element, all the places
         * in the graph it can take will have it present there, starting from first layers"*. A task goes right under P where
         * - its categories are all above it there, and one of its parents where the tree has it;
         * - no sub-list keeps it out: it is in none, nothing under it is in one of what is above, and P holds none (*"with no other
         *   elements in the sub-list"*);
         * - it has what P asks of those it takes in ([GraphRules.CHARACTERISTICS]), by where it stands without P;
         * - no list of the graph refuses it, and it is not under P already, nor above it (a loop counts for nothing: of two that
         *   would each take the other, the highest does, then the first by id).
         */
        internal fun guestsFor(hosts: Map<TaskDag.Group, List<TaskId>>): Map<TaskId, List<TaskId>> {
            if (rules.open.isEmpty()) return emptyMap()
            val taken = LinkedHashMap<TaskId, ArrayList<TaskId>>()
            val takers = HashMap<TaskId, ArrayList<TaskId>>()
            fun up(t: TaskId, guests: Boolean): LinkedHashSet<TaskId> {
                val out = LinkedHashSet<TaskId>()
                val open = ArrayDeque(listOf(t))
                while (open.isNotEmpty()) {
                    val x = open.removeFirst()
                    val over = above(x).flatMap { home -> hosts[TaskDag.Group(home, group[x])].orEmpty() + home } + if (guests) takers[x].orEmpty() else emptyList()
                    for (o in over) if (out.add(o)) open.addLast(o)
                }
                return out
            }
            val holding = hosts.values.flatMapTo(HashSet()) { it }
            val open = rules.open.filter { it in reached && it !in holding && kids[it].orEmpty().none { k -> k in group } }
                .map { it to up(it, guests = false) }.sortedWith(compareBy({ it.second.size }, { it.first.value }))
            if (open.isEmpty()) return emptyMap()
            val loose = reached.filter { it !in group && !needsSeveral(it) }.sortedBy { it.value }
            for ((p, above) in open) {
                val there = above + p
                val lists = there.mapNotNullTo(HashSet()) { group[it] }
                for (t in loose) {
                    if (t in there || p in up(t, guests = true) || t in up(p, guests = true) || p in up(t, guests = false)) continue
                    if (!categories[t].orEmpty().all { it in there } || inTree[t].let { it != null && it.none { home -> home in there } }) continue
                    if (!matches(t, rules.only[p].orEmpty())) continue
                    if (isByFormula(t) || formulas?.holdsUnder(SearchDomain.taskKey(t), SearchDomain.taskKey(p)) == false) continue
                    val under = subtree(t)
                    if (under.any { group[it] in lists || it in there || rules.notAbove[it]?.any { no -> no in there } == true }) continue
                    taken.getOrPut(p, ::ArrayList) += t
                    takers.getOrPut(t, ::ArrayList) += p
                }
            }
            return taken
        }

        private val parentsByLink: Map<String, List<String>> by lazy {
            (state.elementLinks + state.elementCategories).groupBy({ it.child }, { it.parent })
        }
        private val keysAbove = HashMap<String, Set<String>>()

        /** Every element [key] is under, at any height: tasks, categories, any other. */
        internal fun keysAbove(key: String): Set<String> = keysAbove.getOrPut(key) {
            val out = LinkedHashSet<String>()
            val open = ArrayDeque(listOf(key))
            while (open.isNotEmpty()) {
                val x = open.removeLast()
                val task = taskOf(x)
                val over = parentsByLink[x].orEmpty() + if (task == null) emptyList() else
                    above(task).map(SearchDomain::taskKey) + state.tasks[task]?.categoryIds.orEmpty().map(ElementTree::categoryKey)
                for (o in over) if (o != key && out.add(o)) open.addLast(o)
            }
            out
        }

        /** Whether [task] has every one of [characteristics]. */
        private fun matches(task: TaskId, characteristics: List<GraphRule>): Boolean = GraphRules.matches(SearchDomain.taskKey(task), characteristics, ::keysAbove)

        /** Those of [guests] that take a part of what they are under: one whose priority is pinned has that one, wherever it stands. */
        internal fun sharing(guests: Map<TaskId, List<TaskId>>): Map<TaskId, List<TaskId>> =
            if (guests.isEmpty() || pins.isEmpty()) guests else guests.mapValues { (_, of) -> of.filter { pinOf(it) == null } }.filterValues { it.isNotEmpty() }

        /**
         * What each unpinned child of [parent] in [list] is given beside what is pinned under it ([neededBy]): *"all the direct children
         * of P share the priority of P, minus what must be taken from descendants of P with pinned priorities"*. [room]: [roomOf] them. [guests]: how many
         * more share it, taken in by [parent] ([guestsFor]).
         */
        fun freeShare(parent: TaskId, list: String?, room: Double, absolute: (TaskId) -> Double, guests: Int = 0): Double {
            val (pinned, free) = groupOf(parent, list).partition { byCategories(it) && pinOf(it) != null }
            val sharing = free.size + if (list == null) guests else 0
            if (sharing == 0 || room <= 0.0) return 0.0
            return (room - pinned.sumOf { absolute(it) * partUnderEach(it) } - neededBy(free, parent, absolute)).coerceAtLeast(0.0) / sharing
        }
    }

    private class UnderMemo(val on: List<Any>, val value: Under)

    @kotlin.concurrent.Volatile
    private var under: UnderMemo? = null

    private fun readOf(state: SchedulerState): List<Any> =
        listOf(state.tasks, state.lists, state.cells, state.elementCategories, state.categorySubLists, state.categoryPriorities, state.graphRules, state.elementLinks)

    private fun same(a: List<Any>, b: List<Any>): Boolean = a.indices.all { a[it] === b[it] }

    internal fun underOf(state: SchedulerState): Under? {
        if (!any(state)) return null
        val on = readOf(state)
        under?.let { if (same(it.on, on)) return it.value }
        return Under(state).also { under = UnderMemo(on, it) }
    }

    /** The priority of a task its categories alone give one ([Under.byCategories]): the one stated, else its part of what its siblings leave of each of its categories. */
    internal fun priorityByCategories(under: Under, task: TaskId, hosts: Map<TaskDag.Group, List<TaskId>>, absolute: (TaskId) -> Double, guests: (TaskId) -> Int = { 0 }): Double {
        under.pinOf(task)?.let { return it.share * absolute(it.relativeTo) }
        val list = under.group[task]
        val homes = under.homesOf(task)
        homes.singleOrNull()?.let { p ->
            return under.freeShare(p, list, under.roomOf(p, list, hosts, absolute), absolute, guests(p)) + under.neededBy(listOf(task), p, absolute)
        }
        if (under.eachOf(task).isNotEmpty()) return homes.sumOf { p ->
            under.freeShare(p, list, under.roomOf(p, list, hosts, absolute), absolute, guests(p)) + under.neededBy(listOf(task), p, absolute)
        }.coerceAtMost(1.0)
        // Of several: there where they all are — as often as chance has it where no path of the DAG goes through them all.
        val there = under.meeting(homes, hosts, absolute) ?: homes.fold(1.0) { q, p -> q * absolute(p) }
        return there * homes.minOf { p -> absolute(p).let { if (it <= 0.0) 0.0 else under.freeShare(p, list, it, absolute, guests(p)) / it } }
    }

    /** What the children of [parent] in the tree and in [list] share, beside those its categories give it. */
    internal fun partInTree(under: Under, parent: TaskId, list: String?, hosts: Map<TaskDag.Group, List<TaskId>>, absolute: (TaskId) -> Double, guests: Int = 0): Double {
        val room = under.roomOf(parent, list, hosts, absolute)
        val members = under.groupOf(parent, list)
        if (guests == 0 && under.pins.isEmpty() && members.none(under::byCategories)) return room
        return under.freeShare(parent, list, room, absolute, guests) * members.count { !under.byCategories(it) }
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

    /**
     * `docs/general/directed graph.md`: the priority of [task] relative to [to] as things stand: *"the multiplication of the priorities of all the
     * descendants of A up to T, relative to the direct ascendant. If there are several paths, it is summed"*. So of a task that is
     * under [to] and elsewhere too, the part it has under [to]. [priorities]: [SchedulerDomain.absoluteTaskPriorities].
     */
    fun relativePriority(state: SchedulerState, priorities: Map<TaskId, Double>, task: TaskId, to: TaskId): Double {
        val under = underOf(state) ?: Under(state)
        val places = TaskLoops.placesOf(state)
        fun whole(t: TaskId): Double = if (t == WellKnownIds.ROOT_TASK) 1.0 else priorities[t] ?: 0.0
        val inside = HashMap<TaskId, Double>()
        val guests = under.sharing(under.guestsFor(under.placement.hosts))
        val takers = guests.entries.flatMap { (p, of) -> of.map { it to p } }.groupBy({ it.first }, { it.second })
        // How much of a task's time is in [to]'s: one of several categories is in each of them all along.
        fun insideOf(t: TaskId): Double {
            if (t == to) return 1.0
            if (t == WellKnownIds.ROOT_TASK) return 0.0
            inside[t]?.let { return it }
            val each = if (under.byCategories(t)) under.eachOf(t) else emptyList()
            val part = if (each.isNotEmpty()) {
                val rooms = each.associateWith { p -> under.freeShare(p, under.group[t], under.roomOf(p, under.group[t], under.placement.hosts, ::whole), ::whole) }
                val all = rooms.values.sum()
                if (all <= 0.0 || under.pinOf(t) != null) each.sumOf(::insideOf) / each.size else rooms.entries.sumOf { (p, room) -> room * insideOf(p) } / all
            } else if (under.byCategories(t)) under.homesOf(t).maxOfOrNull(::insideOf) ?: 0.0 else {
                val from = places[t].orEmpty().mapNotNull { cell -> SchedulerDomain.parentTaskId(state, cell)?.let { it to whole(it) * RelativePriorityDomain.cellShare(state, cell) } }
                val all = from.sumOf { it.second }
                if (all <= 0.0) 0.0 else from.sumOf { (parent, time) -> if (time > 0.0) time * insideOf(parent) else 0.0 } / all
            }
            // (and what it has under each task that takes it in)
            val more = takers[t].orEmpty().map { p -> p to under.freeShare(p, null, whole(p), ::whole, guests.getValue(p).size) }
            val all = whole(t)
            val total = if (more.isEmpty() || all <= 0.0) part else (part * (all - more.sumOf { it.second }).coerceAtLeast(0.0) + more.sumOf { (p, time) -> time * insideOf(p) }) / all
            inside[t] = total
            return total
        }
        return whole(to).let { if (it <= 0.0) 0.0 else whole(task) * insideOf(task) / it }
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
            // (under each of several: what they are given is the time of all of those)
            val nodes = members.flatMapTo(LinkedHashSet()) { under.eachOf(it) }
            val whole = if (parent in nodes) nodes.filter { n -> nodes.none { n != it && n in under.aboveAll(it) } }.sumOf(::priority) else priority(parent)
            return members.sumOf(::priority) >= whole * (1.0 - EPS)
        }
        fun onlyUnder(t: TaskId, p: TaskId): Boolean = under.above(t) == setOf(p) || (t !in under.inTree && under.eachOf(t).let { p in it && it.containsAll(under.above(t)) })
        val groupings = under.kids.keys.filterTo(HashSet()) { p ->
            p != root && SchedulerDomain.isLeafInTree(state, p) &&
                under.kids.getValue(p).groupBy { under.group[it] }.any { (list, members) ->
                    if (root in under.above(p)) members.any { onlyUnder(it, p) }
                    else members.all { onlyUnder(it, p) } && filled(p, list)
                }
        }
        fun stoodFor(t: TaskId) = t == root || t in groupings || !SchedulerDomain.isLeafInTree(state, t)
        val held = state.cells.values.mapNotNullTo(HashSet()) { it.taskId }
        val leaves = state.tasks.values.filter { t ->
            t.title.isNotBlank() && !SchedulerDomain.isRootTask(t.id) && !stoodFor(t.id) && (t.id in held || t.id in under.reached || t.fulfilment.isNotEmpty())
        }.map { it.id }.sortedBy { it.value }

        // What each is laid over: its categories that are planned themselves, and those of what it stands for.
        // One set for each way it can be there: more than one only of what is under one of several nodes ([Under.eachOf]).
        val ways = HashMap<TaskId, List<Set<TaskId>>>()
        fun waysOf(t: TaskId, below: Set<TaskId> = emptySet()): List<Set<TaskId>> {
            ways[t]?.let { return it }
            if (t in below) return listOf(emptySet())
            var out = listOf(emptySet<TaskId>())
            fun with(those: List<Set<TaskId>>) { out = if (out.size == 1 && those.size == 1) listOf(out[0] + those[0]) else out.flatMap { a -> those.map { a + it } }.distinct().take(WAYS) }
            fun by(c: TaskId) = if (stoodFor(c)) waysOf(c, below + t) else listOf(setOf(c))
            val each = under.eachOf(t)
            if (each.isNotEmpty()) with(each.flatMap(::by).distinct()) else for (c in under.categories[t].orEmpty()) with(by(c))
            under.inTree[t]?.firstOrNull()?.let { with(waysOf(it, below + t)) }
            out = out.map { it - t }.distinct()
            // (what is there with less asks nothing of the way that asks more)
            if (out.size > 1) out = out.filter { a -> out.none { it != a && a.containsAll(it) } }
            if (below.isEmpty()) ways[t] = out
            return out
        }
        /** All it may be laid over. */
        fun needsOf(t: TaskId): Set<TaskId> = waysOf(t).let { of -> of.singleOrNull() ?: of.flatMapTo(LinkedHashSet()) { it } }
        for (t in leaves) needsOf(t)
        val needs = ways.mapValues { (_, of) -> of.reduce { a, b -> a intersect b } }
        val oneOf = ways.filterValues { it.size > 1 }.mapValues { (t, of) -> of.map { it - needs.getValue(t) } }

        // The parent a sub-list is planned under: the one most of its members have.
        val parentOfList = under.group.entries.groupBy({ it.value }, { it.key }).mapValues { (_, members) ->
            members.flatMap { under.above(it) }.groupingBy { it }.eachCount().entries.sortedWith(compareBy({ -it.value }, { it.key.value })).firstOrNull()?.key
        }
        fun parentOf(t: TaskId): TaskId? = under.group[t]?.let { parentOfList[it] } ?: under.above(t).firstOrNull { stoodFor(it) }
        val first = HashMap<TaskId, String?>()
        // (a parent needs one of each sub-list, and none of those in no sub-list)
        fun firstGroup(p: TaskId): String? = first.getOrPut(p) {
            val groups = under.kids[p].orEmpty().filter { k -> needsOf(k).isEmpty() && parentOf(k) == p }.map { under.group[it] }.distinct()
            groups.filterNotNull().sortedWith(compareBy({ !filled(p, it) }, { it })).firstOrNull()
        }
        // Those of [tasks], in no sub-list, whose parts do not fit in the time they share: which lane more each is in.
        fun beyond(tasks: List<TaskId>, room: (TaskId) -> Map<TaskId, Double>): Map<TaskId, Int> {
            val used = ArrayList<HashMap<TaskId, Double>>()
            val out = HashMap<TaskId, Int>()
            for (t in tasks.sortedBy { it.value }) {
                val of = room(t)
                val at = used.indexOfFirst { there -> of.all { (p, whole) -> (there[p] ?: 0.0) + priority(t) <= whole * (1.0 + EPS) } }
                    .let { if (it >= 0) it else { used += HashMap(); used.size - 1 } }
                for (p in of.keys) used[at][p] = (used[at][p] ?: 0.0) + priority(t)
                if (at > 0) out[t] = at
            }
            return out
        }
        val more = HashMap<TaskId, Map<TaskId, Int>>()
        fun moreOf(p: TaskId): Map<TaskId, Int> = more.getOrPut(p) {
            beyond(under.groupOf(p, null).filter { needsOf(it).isEmpty() && parentOf(it) == p }) { mapOf(p to priority(p)) }
        }
        fun suffix(n: Int?): String = if (n == null) "" else "#$n"
        fun laneOf(t: TaskId, below: Set<TaskId> = emptySet()): String {
            val p = parentOf(t)
            if (t == root || p == null || t in below) return MAIN
            val list = under.group[t]
            val beyond = if (list == null) moreOf(p)[t] else null
            return if (list == firstGroup(p) && beyond == null) laneOf(p, below + t) else "list/" + (list ?: p.value) + suffix(beyond)
        }

        val lane = HashMap<TaskId, String>()
        // Those laid over what they need: siblings by one of those go one after another where their parts fit.
        val over = leaves.filter { needsOf(it).isNotEmpty() }
        val with = HashMap<TaskId, TaskId>()
        fun lead(t: TaskId): TaskId { var x = t; while (with[x] != null && with[x] != x) x = with.getValue(x); return x }
        for (of in over.filter { it !in under.group }.flatMap { t -> needsOf(t).map { it to t } }.groupBy({ it.first }, { it.second }).values) {
            for (t in of) { val (a, b) = lead(of.first()) to lead(t); if (a != b) with[maxOf(a, b, compareBy { it.value })] = minOf(a, b, compareBy { it.value }) }
        }
        val overMore = HashMap<TaskId, Int>()
        for (of in over.filter { it !in under.group }.groupBy(::lead).values) overMore += beyond(of) { t -> needsOf(t).associateWith(::priority) }
        for (t in leaves) lane[t] = if (needsOf(t).isEmpty()) laneOf(t) else under.group[t]?.let { "list/$it" } ?: ("with/" + lead(t).value + suffix(overMore[t]))

        val all = Lanes(leaves.filterTo(HashSet()) { it in under.reached }, groupings, emptyList(), needs.filterKeys { it in lane }, oneOf.filterKeys { it in lane }, lane, under)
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
        return Lanes(all.planned, groupings, ordered, all.needs, all.needsOneOf, lane, under)
    }

    private const val EPS = 1e-6

    /** How many ways up the tree a task is read on ([Under.waysWith]). */
    private const val WAYS = 8
}
