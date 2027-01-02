package org.example.project.scheduler.domain

import org.example.project.scheduler.model.WellKnownIds
import org.example.project.scheduler.domain.GraphFormula.Where
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/general/directed graph.md` § *Definition*: **the formula of each element** ([GraphFormula]), the one way to say where it
 * stands in the graph: its categories, its direct parents, what must not be above or below it, its sub-list and the others it takes
 * in are parts of it.
 *
 * - **What is asked at once is kept apart** ([GraphFormula.partsOf]), each where the app always kept it: a category is an [ElementLink], a
 *   direct parent a place in the tree or a link, a "never above" a [GraphRule]. So an account written before formulas has them already,
 *   its graph unchanged, and two devices that each change a part are both heard. A part none of these can hold — one with an "or",
 *   one about descendants — is a [GraphRule.Kind.Formula] row, as written.
 * - **Such a part places the element** ([Graph.placesOf]): right under each element it names, above, where the whole formula is true, the
 *   highest first; not again under one it is under already. An element the task tree or "Parents" puts somewhere stays there.
 * - **It is true wherever the element stands**: an edit that would make one false is refused ([broken], [GraphRules.settle]). So is one after which two
 *   elements would each have to be under the other ([impossible]; user 2027-01-02: *"it is impossible … it isn't applied and an error message appears"*).
 */
object GraphFormulas {
    private val OF_NODES = setOf(Where.Ascendant, Where.Descendant)
    private val FROM_BELOW = setOf(Where.Descendant, Where.Child, Where.Sibling)

    /** A formula taken apart: what each of the lists of the element holds of it, and what none does. */
    class Stated(
        val categories: Set<String>,
        /** Null: it says nothing of them. */
        val parents: Set<String>?,
        val rules: Map<Pair<String, GraphRule.Kind>, Set<String>>,
        val siblings: Set<String>?,
        val rest: List<GraphFormula>,
        /** Why it cannot be the formula of the element; null where it can. */
        val error: String?,
    )

    /** What is kept of [element]'s formula in lists: each part of [formula] in the one that holds it. */
    fun stated(element: String, formula: GraphFormula): Stated {
        val categories = LinkedHashSet<String>()
        var parents: Set<String>? = null
        val rules = LinkedHashMap<Pair<String, GraphRule.Kind>, LinkedHashSet<String>>()
        var siblings: Set<String>? = null
        val rest = ArrayList<GraphFormula>()
        var error: String? = null
        fun rule(of: String, kind: GraphRule.Kind, other: String) { rules.getOrPut(of to kind, ::LinkedHashSet) += other }
        for (part in GraphFormula.partsOf(formula)) {
            val no = (part as? GraphFormula.Not)?.of
            val oneOf = (if (part is GraphFormula.Or) part.of else listOf(part)).map { (it as? GraphFormula.Has)?.takeIf { h -> h.where == Where.DirectParent }?.key }
            when {
                element in GraphFormula.keysOf(part) -> error = "An element cannot be in its own formula"
                part is GraphFormula.Has && part.where == Where.Ascendant -> categories += part.key
                oneOf.none { it == null } ->
                    if (parents == null) parents = oneOf.filterNotNull().toSet()
                    else error = "A place has one direct parent: say \"direct parent (… or …)\" for one at each place"
                no is GraphFormula.Has && no.where == Where.Ascendant -> rule(element, GraphRule.Kind.AntiCategory, no.key)
                no is GraphFormula.Has && no.where == Where.Descendant -> rule(element, GraphRule.Kind.AntiSub, no.key)
                no is GraphFormula.HasAny && no.where in OF_NODES && characteristicsOf(no.that) != null &&
                    GraphRules.described(listFor(no.where), element).let { of -> rules.keys.none { it.first == of } } ->
                    characteristicsOf(no.that)!!.forEach { (kind, key) -> rule(GraphRules.described(listFor(no.where), element), kind, key) }
                part is GraphFormula.Others ->
                    if (ElementTree.kindOf(element) != SearchDomain.Kind.Task) error = "Only a task can take in other descendants"
                    else {
                        val that = part.that?.let { characteristicsOf(it) ?: run { error = "\"other descendants any\" can say what is above and below them, with \"and\" and \"no\" alone"; emptyList() } }.orEmpty()
                        rule(element, GraphRule.Kind.AllowsOthers, GraphRule.ANY)
                        that.forEach { (kind, key) -> rule(element, kind, key) }
                    }
                part is GraphFormula.OnlySiblings -> if (siblings == null) siblings = part.keys.toSet() else error = "An element has one \"siblings only\""
                holdsNoTest(part) -> error = "\"siblings only\" and \"other descendants\" cannot be in an \"or\", after a \"no\", nor in an \"any\""
                part is GraphFormula.Or && part.of.isEmpty() -> error = "Nothing can be true of this formula"
                else -> rest += part
            }
        }
        return Stated(categories, parents, rules, siblings, rest, error)
    }

    private fun listFor(where: Where): GraphRule.Kind = if (where == Where.Ascendant) GraphRule.Kind.AntiCategory else GraphRule.Kind.AntiSub

    private fun holdsNoTest(part: GraphFormula): Boolean = when (part) {
        is GraphFormula.OnlySiblings, is GraphFormula.Others -> true
        is GraphFormula.Not -> holdsNoTest(part.of)
        is GraphFormula.HasAny -> holdsNoTest(part.that)
        is GraphFormula.And -> part.of.any(::holdsNoTest)
        is GraphFormula.Or -> part.of.any(::holdsNoTest)
        is GraphFormula.Has -> false
    }

    /** [that] as the characteristics of [GraphRules], where they can say it. */
    private fun characteristicsOf(that: GraphFormula): List<Pair<GraphRule.Kind, String>>? {
        val parts = GraphFormula.partsOf(that)
        if (parts.isEmpty()) return null
        return parts.map { part ->
            val has = part as? GraphFormula.Has ?: (part as? GraphFormula.Not)?.of as? GraphFormula.Has ?: return null
            val kind = when (has.where) {
                Where.Ascendant -> if (part is GraphFormula.Has) GraphRule.Kind.OnlyUnder else GraphRule.Kind.OnlyNotUnder
                Where.Descendant -> if (part is GraphFormula.Has) GraphRule.Kind.OnlyOver else GraphRule.Kind.OnlyNotOver
                else -> return null
            }
            kind to has.key
        }
    }

    private fun described(state: SchedulerState, of: String): GraphFormula? {
        val parts = GraphRules.CHARACTERISTICS.flatMap { kind ->
            GraphRules.of(state, of, kind).map { key ->
                val has = GraphFormula.Has(if (kind == GraphRule.Kind.OnlyUnder || kind == GraphRule.Kind.OnlyNotUnder) Where.Ascendant else Where.Descendant, key)
                if (kind == GraphRule.Kind.OnlyUnder || kind == GraphRule.Kind.OnlyOver) has else GraphFormula.Not(has)
            }
        }
        return if (parts.isEmpty()) null else GraphFormula.and(parts)
    }

    /** What [element] is right under where the task tree or "Parents" says it, a task created as no one's child aside, and itself, in a loop. */
    fun parentsOf(state: SchedulerState, element: String): List<String> {
        val linked = ElementTree.linkedParents(state)[element].orEmpty() + rightUnder(state, element).filterNot { isGone(state, it) }
        val task = TaskLanes.taskOf(element) ?: return linked.distinct() - element
        return linked + state.cells.values.filter { it.taskId == task && SchedulerDomain.isPopulatedCell(state, it.id) && !TaskLanes.isTimelessRow(state, it) }.sortedBy { it.id.value }
            .mapNotNull { SchedulerDomain.parentTaskIdOfList(state, it.parentListId) }.map(SearchDomain::taskKey).distinct() - element
    }

    /** **The whole formula of [element]**, whatever holds each part of it. The sub-list the siblings of the tree make of themselves is none. */
    fun of(state: SchedulerState, element: String): GraphFormula {
        val out = ArrayList<GraphFormula>()
        val parents = parentsOf(state, element)
        if (parents.isNotEmpty()) out += GraphFormula.or(parents.map { GraphFormula.Has(Where.DirectParent, it) })
        val each = nodesOf(state, element)
        if (each.isNotEmpty()) out += GraphFormula.or(each.map { GraphFormula.Has(Where.Ascendant, it) })
        ElementCategories.of(state, element).filter { it !in parents && it !in each }.mapTo(out) { GraphFormula.Has(Where.Ascendant, it) }
        out += rest(state, element)
        GraphRules.of(state, element, GraphRule.Kind.AntiCategory).mapTo(out) { GraphFormula.Not(GraphFormula.Has(Where.Ascendant, it)) }
        GraphRules.of(state, element, GraphRule.Kind.AntiSub).mapTo(out) { GraphFormula.Not(GraphFormula.Has(Where.Descendant, it)) }
        for (where in OF_NODES) described(state, GraphRules.described(listFor(where), element))?.let { out += GraphFormula.Not(GraphFormula.HasAny(where, it)) }
        if (GraphRules.allowsOthers(state, element)) out += GraphFormula.Others(described(state, element))
        siblingsOf(state, element).takeIf { it.isNotEmpty() }?.let { out += GraphFormula.OnlySiblings(it) }
        val gone = HashMap<String, Boolean>()
        return GraphFormula.without(GraphFormula.and(out)) { key -> gone.getOrPut(key) { isGone(state, key) } } ?: GraphFormula.NOTHING
    }

    /** The parts of the formula of [element] that are rows of their own, [rightUnder] aside. */
    fun rest(state: SchedulerState, element: String): List<GraphFormula> = rowsOf(state, element).filter { directParentsIn(it) == null }

    private fun rowsOf(state: SchedulerState, element: String): List<GraphFormula> =
        state.graphRules.filter { it.kind == GraphRule.Kind.Formula && it.element == element }.mapNotNull { GraphFormulaText.decode(it.other) }

    /** The direct parents of [element] neither the tree nor "Parents" can hold: the category objects, which are links as categories. */
    private fun rightUnder(state: SchedulerState, element: String): List<String> = rowsOf(state, element).flatMap { directParentsIn(it).orEmpty() }

    /** The elements [formula] says one of is the direct parent, where it says nothing else. */
    private fun directParentsIn(formula: GraphFormula): List<String>? =
        (if (formula is GraphFormula.Or) formula.of else listOf(formula)).map { (it as? GraphFormula.Has)?.takeIf { h -> h.where == Where.DirectParent }?.key ?: return null }

    /** Whether [key] names an element the account no longer holds: nothing is said of it (user 2027-01-02). Of a kind that comes and goes on its own, no. */
    fun isGone(state: SchedulerState, key: String): Boolean {
        val id = key.substringAfter('/')
        return when (ElementTree.kindOf(key)) {
            SearchDomain.Kind.Task -> org.example.project.scheduler.model.TaskId(id) !in state.tasks
            SearchDomain.Kind.Category -> state.categories.none { it.id.value == id }
            SearchDomain.Kind.Md -> state.mdElements.none { it.id == id }
            SearchDomain.Kind.Alarm -> state.alarms.none { it.id == id }
            SearchDomain.Kind.Timer -> state.timers.none { it.id == id }
            SearchDomain.Kind.Chrono -> state.chronos.none { it.id == id }
            SearchDomain.Kind.Quota -> state.quotas.none { it.id == id }
            SearchDomain.Kind.WorkplaceSetup -> state.workplaceSetups.none { it.id == id }
            SearchDomain.Kind.Audio -> state.audios.none { it.id == id }
            SearchDomain.Kind.Playlist -> state.playlists.none { it.id == id }
            else -> false
        }
    }

    private fun siblingsOf(state: SchedulerState, element: String): List<String> =
        if (ElementCategories.inCategoryTree(state)[element] == null) emptyList() else ElementCategories.besides(state, element)

    /** The nodes the sub-list of [element] is under each of ([GraphRule.Kind.EachNode]): one of them is above it, not all. */
    private fun nodesOf(state: SchedulerState, element: String): List<String> {
        val list = ElementCategories.inCategoryTree(state)[element] ?: return emptyList()
        return GraphRules.of(state, list, GraphRule.Kind.EachNode).takeIf { it.size > 1 }.orEmpty()
    }

    /**
     * The edits that make [formula] the formula of [element], each part written where it is kept; or why it cannot be. Each is made of the state the
     * one before it left.
     */
    fun intents(state: SchedulerState, element: String, formula: GraphFormula): Result<List<(SchedulerState) -> List<SchedulerIntent>>> {
        fun refused(why: String) = Result.failure<List<(SchedulerState) -> List<SchedulerIntent>>>(IllegalArgumentException(why))
        val asked = GraphFormula.partsOf(formula)
        // (what its sub-list says of it is the sub-list's: as it is, or not at all in the formula of one of its elements)
        val each = nodesOf(state, element).takeIf { it.isNotEmpty() }?.let { of -> GraphFormula.or(of.map { GraphFormula.Has(Where.Ascendant, it) }) }
        val kept = each?.let { own -> asked.firstOrNull { it is GraphFormula.Or && own is GraphFormula.Or && it.of.toSet() == own.of.toSet() } }
        if (each != null && kept == null) return refused("It stands under each node of its sub-list: change those in \"Category sub-list\"")
        val to = stated(element, GraphFormula.and(asked.filter { it !== kept }))
        to.error?.let { return refused(it) }
        val out = ArrayList<(SchedulerState) -> List<SchedulerIntent>>()
        val (parents, wanted) = parentsOf(state, element) to to.parents.orEmpty()
        val task = TaskLanes.taskOf(element)
        fun isCategory(key: String): Boolean = ElementTree.kindOf(key) == SearchDomain.Kind.Category
        for (parent in wanted - parents.toSet()) {
            if (isCategory(parent)) continue
            if (!ElementTree.canLink(state, parent, element)) return refused("It cannot be put right under one of these")
            out += { s -> ElementTree.parentIntents(s, listOf(element), parent, on = true) }
        }
        val leaving = parents.filter { it !in wanted && !isCategory(it) }
        // A task keeps a row somewhere: with no parent left, the one under the root of all trees that holds none of its time.
        if (task != null && leaving.any { TaskLanes.taskOf(it) != null } && wanted.none { TaskLanes.taskOf(it) != null }) {
            val root = SearchDomain.taskKey(WellKnownIds.ROOT_TASK)
            if (root !in parents && state.cells.values.none { it.taskId == task && it.parentListId == state.rootListId }) out += { listOf(SchedulerIntent.AddTaskPath(task, WellKnownIds.ROOT_TASK)) }
            out += { s -> s.cells.values.filter { it.taskId == task && it.parentListId == s.rootListId }.flatMap { cell -> cell.priorityWeights.indices.filter { cell.priorityWeights[it] > 0.0 }.map { SchedulerIntent.SetPriorityWeight(cell.id, it, 0.0) } } }
            leaving.filter { it != root }.mapTo(out) { parent -> { s: SchedulerState -> ElementTree.parentIntents(s, listOf(element), parent, on = false) } }
        } else leaving.mapTo(out) { parent -> { s: SchedulerState -> ElementTree.parentIntents(s, listOf(element), parent, on = false) } }

        val nodes = nodesOf(state, element).toSet()
        val now = ElementCategories.of(state, element).filter { it !in parents && it !in nodes }.toSet()
        if (now != to.categories) out += { s ->
            val tree = ElementCategories.treeCategories(s, element)
            listOf(SchedulerIntent.SetElementCategories(element, (tree + nodes + to.categories).distinct()))
        }
        val beside = siblingsOf(state, element).toSet()
        if (beside != to.siblings.orEmpty()) {
            val with = to.siblings.orEmpty()
            ElementCategories.refused(state, listOf(element), with).takeIf { it.isNotEmpty() && with.isNotEmpty() }?.let { return refused("One of its siblings is in another sub-list already") }
            out += { listOf(SchedulerIntent.SetCategorySubList(listOf(element), if (with.isEmpty()) beside.toList() else listOf(element) + with)) }
        }
        for ((of, kind) in GraphRules.listsOf(element)) {
            val others = if (kind == GraphRule.Kind.Formula) (to.rest + listOfNotNull(wanted.filter(::isCategory).takeIf { it.isNotEmpty() }?.let { of -> GraphFormula.or(of.map { GraphFormula.Has(Where.DirectParent, it) }) })).map(GraphFormulaText::encode) else to.rules[of to kind].orEmpty().toList()
            if (others.toSet() != GraphRules.of(state, of, kind).toSet()) out += { listOf(SchedulerIntent.SetGraphRules(of, kind, others)) }
        }
        return Result.success(out)
    }

    // ----- Quick add ----------------------------------------------------------------------------------

    /**
     * User 2027-01-02: **a child quickly added to a parent has the formula "my direct parent is" it**, so stands right under it wherever it is; added to another, *"my
     * direct parent is P or Q"*. The formula of [element] with [parent] among its direct parents ([on]) or no longer.
     */
    fun withParent(state: SchedulerState, element: String, parent: String, on: Boolean): GraphFormula {
        val (right, rest) = GraphFormula.partsOf(of(state, element)).partition { directParentsIn(it) != null }
        val parents = right.flatMap { directParentsIn(it).orEmpty() }.let { if (on) it + parent else it - parent }.distinct()
        return GraphFormula.and(listOfNotNull(parents.takeIf { it.isNotEmpty() }?.let { of -> GraphFormula.or(of.map { GraphFormula.Has(Where.DirectParent, it) }) }) + rest)
    }

    /** The elements [parent] is a direct parent of, by their formulas ([parentsOf]). */
    fun directChildren(state: SchedulerState, parent: String): List<String> {
        val task = TaskLanes.taskOf(parent)
        val inTree = if (task == null) emptyList() else state.cells.values.filter { it.taskId != null && SchedulerDomain.parentTaskIdOfList(state, it.parentListId) == task }.map { SearchDomain.taskKey(it.taskId!!) }
        val linked = if (ElementTree.kindOf(parent) == SearchDomain.Kind.Category) emptyList() else state.elementLinks.filter { it.parent == parent }.map { it.child }
        val right = state.graphRules.filter { it.kind == GraphRule.Kind.Formula }.map { it.element }.distinct().filter { parent in rightUnder(state, it) }
        return (inTree + linked + right).distinct().filter { !ElementDefaults.isCreationKey(it) && !isGone(state, it) && parent in parentsOf(state, it) }
    }

    /** The sub-list most of the children of [parent] are in, which a child quickly added joins unless told not to; null: they are in none. */
    fun siblingsList(state: SchedulerState, parent: String): String? {
        val index = ElementCategories.subListIndex(state)
        return (directChildren(state, parent) + ElementCategories.membersOf(state, parent)).distinct().mapNotNull { index[it] }
            .groupingBy { it }.eachCount().entries.sortedWith(compareBy({ -it.value }, { it.key })).firstOrNull()?.key
    }

    /** [state], where [child] is now under [parent], with it in the sub-list [list]. One in another the user made stays in that one. */
    fun besideSiblings(state: SchedulerState, child: String, parent: String, list: String?): SchedulerState {
        // (the one the siblings of the task tree make of themselves is theirs to join: [SiblingsAsSubLists])
        if (list == null || list.startsWith(SiblingsAsSubLists.PREFIX)) return state
        if (ElementCategories.subListIndex(state)[child]?.startsWith(SiblingsAsSubLists.PREFIX) == false) return state
        val members = state.categorySubLists.filter { it.list == list }.map { it.element }
        // Under a task a task has what the sub-list is associated to by its place.
        if (TaskLanes.taskOf(child) != null && TaskLanes.taskOf(parent) != null)
            return state.copy(categorySubLists = state.categorySubLists.filterNot { it.element == child } + CategorySubListMember(child, list))
        return ElementCategories.withSubList(state, members.take(1), members + child)
    }

    // ----- Where they put the elements ----------------------------------------------------------------

    private class Memo(val on: List<Any>, val value: Graph?)

    @kotlin.concurrent.Volatile
    private var memo: Memo? = null

    /** Null: no element has a part that is a row of its own. */
    fun graphOf(state: SchedulerState): Graph? {
        if (state.graphRules.none { it.kind == GraphRule.Kind.Formula }) return null
        val on = listOf(state.graphRules, state.tasks, state.lists, state.cells, state.categories, state.elementLinks, state.elementCategories, state.categorySubLists, state.mdElements)
        memo?.let { last -> if (on.indices.all { last.on[it] === on[it] }) return last.value }
        return Graph(state).also { memo = Memo(on, it) }
    }

    class Graph internal constructor(private val state: SchedulerState) {
        private val known = HashMap<String, Boolean>()
        private fun gone(key: String): Boolean = known.getOrPut(key) { isGone(state, key) }

        /** The parts of each element that are rows of their own, what they say of elements that are gone left out. */
        private val rows: Map<String, List<GraphFormula>> = state.graphRules.filter { it.kind == GraphRule.Kind.Formula && !gone(it.element) }.groupBy { it.element }
            .mapValues { (_, rows) -> rows.sortedBy { it.id }.mapNotNull { row -> GraphFormulaText.decode(row.other)?.let { GraphFormula.without(it, ::gone) } } }.filterValues { it.isNotEmpty() }

        private val parts: Map<String, List<GraphFormula>> = rows.mapValues { (_, of) -> of.filter { directParentsIn(it) == null } }.filterValues { it.isNotEmpty() }
        /** [rightUnder], of each that has some. */
        private val right: Map<String, List<String>> = rows.mapValues { (_, of) -> of.flatMap { directParentsIn(it).orEmpty() }.distinct() }.filterValues { it.isNotEmpty() }

        /** What each is right under, where the tree, "Parents" and its formula put it. */
        private val direct = HashMap<String, LinkedHashSet<String>>()
        /** The same, the places that close a loop ([TaskLoops]) with them. */
        private val said = HashMap<String, LinkedHashSet<String>>()
        /** Its categories, those its parents in the tree are to it aside. */
        private val categories = HashMap<String, Set<String>>()

        init {
            val closing = TaskLoops.of(state)
            for (cell in state.cells.values.sortedBy { it.id.value }) {
                val task = cell.taskId ?: continue
                if (!SchedulerDomain.isPopulatedCell(state, cell.id) || SchedulerDomain.isRootTask(task) || TaskLanes.isTimelessRow(state, cell)) continue
                val parent = SearchDomain.taskKey(SchedulerDomain.parentTaskIdOfList(state, cell.parentListId) ?: continue)
                said.getOrPut(SearchDomain.taskKey(task), ::LinkedHashSet) += parent
                if (cell.id !in closing.cells) direct.getOrPut(SearchDomain.taskKey(task), ::LinkedHashSet) += parent
            }
            for (of in listOf(ElementTree.linkedParents(state), right)) for ((child, over) in of) for (on in listOf(said, direct)) on.getOrPut(child, ::LinkedHashSet) += over
            for ((child, over) in ElementCategories.directIndex(state)) (over - said[child].orEmpty() - child).let { if (it.isNotEmpty()) categories[child] = it }
        }

        // ----- Which can stand somewhere, each after what it must be under -----------------------------

        /** What each must be under, each to be true at once. */
        private fun asked(key: String): List<GraphFormula> {
            val each = lists[key]?.let { nodes[it] }.orEmpty()
            val out = ArrayList<GraphFormula>()
            said[key]?.let { of -> out += GraphFormula.or(of.map { GraphFormula.Has(Where.DirectParent, it) }) }
            categories[key]?.filter { it !in each }?.mapTo(out) { GraphFormula.Has(Where.Ascendant, it) }
            if (each.isNotEmpty()) out += GraphFormula.or(each.map { GraphFormula.Has(Where.Ascendant, it) })
            return out + parts[key].orEmpty()
        }

        /** The nodes of the sub-lists that have several: one of them is above each of its elements. */
        private val nodes: Map<String, Set<String>> =
            state.graphRules.filter { it.kind == GraphRule.Kind.EachNode && !gone(it.other) }.groupBy({ it.element }, { it.other }).mapValues { it.value.toSet() }.filterValues { it.size > 1 }

        private val lists: Map<String, String> = if (nodes.isEmpty()) emptyMap() else ElementCategories.inCategoryTree(state)

        private fun canBe(formula: GraphFormula, on: (String) -> Boolean): Boolean = when (formula) {
            is GraphFormula.Has -> (formula.where != Where.Ascendant && formula.where != Where.DirectParent) || on(formula.key)
            is GraphFormula.And -> formula.of.all { canBe(it, on) }
            is GraphFormula.Or -> formula.of.any { canBe(it, on) }
            else -> true
        }

        /** The elements in the order they can be put in the graph, each after enough of what it asks for. */
        private val rank = HashMap<String, Int>()

        /** **Those nothing can place**: each must be under one that must be under it, in some way. With what they ask. */
        private val stuck: Map<String, List<GraphFormula>>

        init {
            val waiting = (said.keys + categories.keys + parts.keys).sorted().associateWithTo(LinkedHashMap()) { asked(it) }
            do {
                val ready = waiting.filterValues { of -> of.all { f -> canBe(f) { it !in waiting } } }.keys
                for (key in ready) { rank[key] = rank.size; waiting -= key }
            } while (ready.isNotEmpty())
            stuck = waiting
        }

        /** Some elements each of which must be under the next, the last under the first; none of [but]. Null: there are none. */
        fun circle(but: Graph?): List<String>? {
            val from = stuck.keys.firstOrNull { it !in but?.stuck.orEmpty() } ?: return null
            val way = ArrayList<String>()
            var key = from
            while (key !in way) {
                way += key
                // (one is missing for every one there is: it is stuck for that)
                key = stuck.getValue(key).first { f -> !canBe(f) { it !in stuck } }.let { f -> GraphFormula.askedAbove(f).first { it in stuck } }
            }
            return way.subList(way.indexOf(key), way.size)
        }

        private val places = HashMap<String, List<String>>()
        private val whole = HashMap<String, Set<String>>()

        /** The elements right under each; null while it is not known where those with a formula stand. */
        private var under: Map<String, Set<String>>? = null
        private var settled = false

        init {
            val keys = parts.keys.sortedWith(compareBy({ rank[it] ?: Int.MAX_VALUE }, { it }))
            // First under what needs none of those after it, so that each has a place; then wherever else it can be.
            for (key in keys) places[key] = placesFor(key) { (rank[it] ?: -1) < (rank[key] ?: -1) }
            for (key in keys) places[key] = placesFor(key)
            // Where they stand says what is below each, which a formula can ask about: read once more with it.
            if (parts.values.any { of -> of.any { GraphFormula.asks(it, FROM_BELOW) } }) {
                under = turned()
                for (key in keys) places[key] = placesFor(key)
            }
            under = turned()
            settled = true
        }

        private fun over(key: String): Set<String> = direct[key].orEmpty() + categories[key].orEmpty() + places[key].orEmpty()

        /** Everything above [key], wherever it stands. */
        private fun above(key: String): Set<String> = whole[key] ?: LinkedHashSet<String>().also { out ->
            val open = ArrayDeque(listOf(key))
            while (open.isNotEmpty()) for (o in over(open.removeLast())) if (out.add(o)) open.addLast(o)
            // (not known for good before every formula is read)
            if (settled) whole[key] = out
        }

        private fun turned(): Map<String, Set<String>> {
            val out = HashMap<String, LinkedHashSet<String>>()
            for (key in direct.keys + categories.keys + places.keys) for (o in over(key)) out.getOrPut(o, ::LinkedHashSet) += key
            return out
        }

        private fun below(key: String): Set<String> {
            val out = LinkedHashSet<String>()
            val open = ArrayDeque(listOf(key))
            while (open.isNotEmpty()) for (k in under?.get(open.removeLast()).orEmpty()) if (k != key && out.add(k)) open.addLast(k)
            return out
        }

        /** Whether the lists of "no" ([GraphRules]), of [key] or of what it would be under, keep it from standing right under [parent]. */
        private fun kept(key: String, parent: String, up: Set<String>): Boolean {
            val over = up + parent
            val at = At(key, parent, over)
            fun those(of: String, kind: GraphRule.Kind): GraphFormula? = described(state, GraphRules.described(kind, of))
            return GraphRules.of(state, key, GraphRule.Kind.AntiCategory).any { it in over } ||
                those(key, GraphRule.Kind.AntiCategory)?.let { GraphFormula.holds(GraphFormula.HasAny(Where.Ascendant, it), at) } == true ||
                over.any { o -> key in GraphRules.of(state, o, GraphRule.Kind.AntiSub) || those(o, GraphRule.Kind.AntiSub)?.let { GraphFormula.holds(it, at) } == true }
        }

        private fun placesFor(key: String, among: (String) -> Boolean = { true }): List<String> {
            val formulas = parts.getValue(key)
            if (!direct[key].isNullOrEmpty()) return emptyList()
            val of = formulas.flatMapTo(LinkedHashSet(), GraphFormula::askedAbove).filter(among)
            if (of.isEmpty()) return emptyList()
            val categories = categories[key].orEmpty()
            // (nothing is under itself: of two that would each be under the other, the first read is above)
            val fit = of.filter { n -> n != key && above(n).let { up -> key !in up && categories.all { it == n || it in up } } && formulas.all { GraphFormula.holds(it, At(key, n, above(n) + n), if (under == null) FROM_BELOW else emptySet()) } && !kept(key, n, above(n)) }
            val parents = formulas.flatMapTo(HashSet(), ::directlyUnder)
            return fit.filter { n -> n in parents || above(n).let { up -> fit.none { it != n && it in up } } }
        }

        private fun directlyUnder(formula: GraphFormula): Set<String> = when (formula) {
            is GraphFormula.Has -> if (formula.where == Where.DirectParent) setOf(formula.key) else emptySet()
            is GraphFormula.And -> formula.of.flatMapTo(HashSet(), ::directlyUnder)
            is GraphFormula.Or -> formula.of.flatMapTo(HashSet(), ::directlyUnder)
            else -> emptySet()
        }

        /** What is around [key] right under [parent] (null: under nothing one place has), [up] being above it. */
        private inner class At(private val key: String, private val parent: String?, private val up: Set<String>) : GraphFormula.Around {
            override fun there(where: Where): Set<String> = when (where) {
                Where.Ascendant -> up
                Where.DirectParent -> if (parent != null) setOf(parent) else lowest(key)
                Where.Descendant -> below(key)
                Where.Child -> under?.get(key).orEmpty()
                Where.Sibling -> there(Where.DirectParent).flatMapTo(LinkedHashSet()) { under?.get(it).orEmpty() } - key
            }
            override fun of(key: String): GraphFormula.Around = At(key, null, above(key))
        }

        private fun lowest(key: String): Set<String> = over(key).let { of -> of.filterTo(LinkedHashSet()) { c -> of.none { it != c && c in above(it) && it !in above(c) } } }

        /** **What the formula of [key] puts it right under**, where nothing else says it. */
        fun placesOf(key: String): List<String> = places[key].orEmpty()

        /** Every element a formula places, with what it is under. */
        val placed: Map<String, List<String>> = (places.keys + right.keys).associateWith { (right[it].orEmpty() + places[it].orEmpty()).distinct() }.filterValues { it.isNotEmpty() }

        /** Whether the formula of [key] is true right under [parent], [up] being above it there. */
        fun holdsAt(key: String, parent: String, up: Set<String>): Boolean = parts[key]?.let { of -> At(key, parent, up + parent).let { at -> of.all { GraphFormula.holds(it, at) } } } ?: true

        /** [holdsAt] on one way down, the tasks [tasks] being the only ones above [parent] there, and it. */
        fun holdsAbove(key: String, parent: String, tasks: Set<String>): Boolean =
            key !in parts || holdsAt(key, parent, tasks + above(parent).filter { ElementTree.kindOf(it) != SearchDomain.Kind.Task })

        /** The same with what is above [parent] anywhere. */
        fun holdsUnder(key: String, parent: String): Boolean = holdsAt(key, parent, above(parent))

        /** Whether putting [more] above [key] makes false what is true of it. */
        fun refusesAbove(key: String, more: Set<String>): Boolean {
            val of = parts[key] ?: return false
            val now = At(key, null, above(key))
            val then = At(key, null, above(key) + more)
            return of.any { GraphFormula.holds(it, now) && !GraphFormula.holds(it, then) }
        }

        /** The parts that are false at one of the places of their element, with it. */
        fun broken(): Set<Pair<String, GraphFormula>> {
            val out = LinkedHashSet<Pair<String, GraphFormula>>()
            for ((key, of) in parts) {
                val from = direct[key]?.toList().orEmpty().ifEmpty { placesOf(key) }
                val ats = if (from.isEmpty()) listOf(At(key, null, above(key))) else categories[key].orEmpty().flatMap { above(it) + it }.toSet().let { more -> from.map { At(key, it, above(it) + it + more) } }
                for (part in of) if (ats.any { !GraphFormula.holds(part, it) }) out += key to part
            }
            return out
        }
    }

    /**
     * Why [after], an edit of [before], cannot be: elements that each would have to be under another of them, which no graph can satisfy. Null: it can, or could
     * not before either (two devices merged).
     */
    fun impossible(before: SchedulerState, after: SchedulerState): String? {
        fun of(state: SchedulerState) = graphOf(state) ?: Graph(state)
        val graph = of(after)
        graph.circle(null) ?: return null
        val circle = graph.circle(of(before)) ?: return null
        val names = Names(after)
        return "it is impossible: " + circle.indices.joinToString(", and ") { i -> "\"" + names.of(circle[i]) + "\" would have to be under \"" + names.of(circle[(i + 1) % circle.size]) + "\"" }
    }

    /** What is false of the formulas of [state]. */
    fun broken(state: SchedulerState): Set<Pair<String, GraphFormula>> = graphOf(state)?.broken().orEmpty()

    /** [rules] once the elements [keys] are deleted: nothing is said of them in a formula any more. */
    fun without(rules: List<GraphRule>, keys: Set<String>): List<GraphRule> = rules.mapNotNull { rule ->
        if (rule.kind != GraphRule.Kind.Formula) return@mapNotNull rule
        if (rule.element in keys) return@mapNotNull null
        val formula = GraphFormulaText.decode(rule.other)?.takeIf { f -> GraphFormula.keysOf(f).any { it in keys } } ?: return@mapNotNull rule
        GraphFormula.without(formula) { it in keys }?.let { rule.copy(other = GraphFormulaText.encode(it)) }
    }.distinctBy { it.id }

    // ----- The names ----------------------------------------------------------------------------------

    /** What each element is called in a formula: its name, with its type where two have it, with a number where that is not enough. */
    class Names(state: SchedulerState) {
        private val nameOf = HashMap<String, String>()
        private val keyOf = HashMap<String, MutableList<String>>()

        init {
            val root = SearchDomain.taskKey(WellKnownIds.ROOT_TASK)
            // (what "Parents" does not pick from can be named all the same: a note, an audio, a playlist)
            val more = listOf(SearchDomain.Kind.Md, SearchDomain.Kind.Audio, SearchDomain.Kind.Playlist).flatMap { kind ->
                SearchDomain.kindRows(state, kind, "", { emptyMap() }).map { SearchDomain.keyOf(it) to kind.label + ": " + it.name }
            }
            val elements = (ElementTree.pickable(state) + more).distinctBy { it.first }.filter { !ElementDefaults.isCreationKey(it.first) }.map { (key, label) -> Triple(key, label.substringAfter(": "), label) }.filter { it.second.isNotBlank() || it.first == root }
            val same = elements.groupBy { it.second.trim().lowercase() }
            val sameKind = elements.groupBy { it.third.trim().lowercase() }
            for ((key, name, label) in elements) {
                val alike = sameKind.getValue(label.trim().lowercase())
                nameOf[key] = if (same.getValue(name.trim().lowercase()).size == 1) name.trim() else if (alike.size == 1) label.trim() else
                    label.trim() + " #" + (alike.map { it.first }.sorted().indexOf(key) + 1)
                for (said in setOf(name.trim(), label.trim(), nameOf.getValue(key))) keyOf.getOrPut(said.lowercase(), ::ArrayList) += key
            }
        }

        fun of(key: String): String = nameOf[key] ?: key

        fun key(said: String): Result<String> {
            val of = keyOf[said.trim().lowercase()].orEmpty().distinct()
            return when {
                of.size == 1 -> Result.success(of[0])
                of.isEmpty() -> if (said !in nameOf && ElementCategories.isElement(said)) Result.success(said) else Result.failure(IllegalArgumentException("No element is called \"$said\""))
                else -> Result.failure(IllegalArgumentException("Several elements are called \"$said\": write " + of.take(4).joinToString(" or ") { "\"" + nameOf.getValue(it) + "\"" }))
            }
        }

        fun write(formula: GraphFormula): String = GraphFormulaText.write(formula, ::of)
        fun read(text: String): GraphFormulaText.Read = GraphFormulaText.read(text, ::key)
    }
}
