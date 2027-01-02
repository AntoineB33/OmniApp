package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerState

/**
 * One row of what an element, or a sub-list, must NOT have in the graph ([GraphRules]): [other] is in the list [kind] of [element].
 * Synced, one row each.
 */
data class GraphRule(val element: String, val kind: Kind, val other: String) {
    enum class Kind {
        /** [other] must not be among the ascendants of [element]. */
        AntiCategory,
        /** [other] must not be among the descendants of [element]. */
        AntiSub,
        /** [element] is the id of a sub-list: [other] must not stand between it and the node it is associated to. */
        MidNode,
        /** [element] is the id of a sub-list associated to several nodes: it is on every branch from [other], one of them, whether or not another is there ([TaskLanes.Under.eachOf]). */
        EachNode,
        /** [element] allows other descendants than those it must have; [other] is [ANY]. No row: it does not, the default. */
        AllowsOthers,
        /** Of the others [element] allows ([AllowsOthers]), those alone that have [other] above them. */
        OnlyUnder,
        /** Those alone that have not [other] above them. */
        OnlyNotUnder,
        /** Those alone that have [other] below them. */
        OnlyOver,
        /** Those alone that have not [other] below them. */
        OnlyNotOver,
        /** [other] is a part of the formula of [element] no other list holds, as [GraphFormulaText.encode] writes it ([GraphFormulas]). */
        Formula,
    }

    val id: String get() = kind.name + "|" + element + "|" + other

    companion object {
        const val ANY: String = "*"
    }
}

/**
 * `docs/general/directed graph.md` § *Definition*: **the lists that say what must not be above or below** — *"Every element in the
 * "anti-category" list of a node must not appear among its ascendants"*, the *"anti-sub"* list, and the *"forbidden mid-node"* list of
 * a sub-list. What must be there has its places already: the categories and the sub-lists ([ElementCategories]), the direct parents
 * and children ([ElementTree]).
 *
 * - An edit that puts under an element what one of these lists refuses is refused ([settle]).
 * - Where the graph chooses ([TaskDag]: which sub-list stands under which), it chooses none they refuse.
 *
 * A key naming what the account no longer holds is ignored, never removed (the rule of [ElementLink]).
 */
object GraphRules {
    /** `docs/general/directed graph.md`: *"or if the only other elements allowed are elements that match characteristics"*, a characteristic being *"lists for
     *  ascendants or descendant it must or must not have"*. All of them hold of what is taken in. */
    val CHARACTERISTICS: List<GraphRule.Kind> = listOf(GraphRule.Kind.OnlyUnder, GraphRule.Kind.OnlyNotUnder, GraphRule.Kind.OnlyOver, GraphRule.Kind.OnlyNotOver)

    /** The lists a sub-list has, by its id. */
    val OF_LISTS: Set<GraphRule.Kind> = setOf(GraphRule.Kind.MidNode, GraphRule.Kind.EachNode)

    /** Whether [rule] names one of [keys], elements the account no longer holds: the id of a sub-list is none, though it is written as its first one was. */
    fun names(rule: GraphRule, keys: Set<String>): Boolean {
        if (rule.kind == GraphRule.Kind.Formula) return rule.element in keys
        val (kind, element) = describedOf(rule.element) ?: (rule.kind to rule.element)
        return rule.other in keys || (kind !in OF_LISTS && element in keys)
    }

    /** The lists an element has, those of a sub-list aside. */
    val OF_ELEMENTS: List<GraphRule.Kind> = listOf(GraphRule.Kind.AntiCategory, GraphRule.Kind.AntiSub, GraphRule.Kind.AllowsOthers, GraphRule.Kind.Formula) + CHARACTERISTICS

    /** Every list of a characteristic, with what it says of [those] it is of. */
    fun characteristicLabel(kind: GraphRule.Kind, those: String = "Only those"): String = when (kind) {
        GraphRule.Kind.OnlyUnder -> "$those with all of these above them:"
        GraphRule.Kind.OnlyNotUnder -> "$those with none of these above them:"
        GraphRule.Kind.OnlyOver -> "$those with all of these below them:"
        else -> "$those with none of these below them:"
    }

    /**
     * *"In those rules above, a node can be referenced by elements, but can also have lists for ascendants or descendant it must or must
     * not have"*: **the node a list refuses without naming it** — what stands for it as the element of its [CHARACTERISTICS]. One for each list
     * [kind] of [element]; it refuses every element that has all of them, none while it has none.
     */
    fun described(kind: GraphRule.Kind, element: String): String = kind.name + DESCRIBED + element

    /** The list and the element [described] is of; null for an element. */
    fun describedOf(key: String): Pair<GraphRule.Kind, String>? {
        val kind = DESCRIBABLE.firstOrNull { key.startsWith(it.name + DESCRIBED) } ?: return null
        return kind to key.substring(kind.name.length + DESCRIBED.length)
    }

    private const val DESCRIBED = "?"
    val DESCRIBABLE: List<GraphRule.Kind> = listOf(GraphRule.Kind.AntiCategory, GraphRule.Kind.AntiSub, GraphRule.Kind.MidNode)

    /** Every list of [element] and of what its lists describe, as [of] and [with] take them, always in the same order. */
    fun listsOf(element: String): List<Pair<String, GraphRule.Kind>> =
        OF_ELEMENTS.map { element to it } + (DESCRIBABLE - GraphRule.Kind.MidNode).flatMap { of -> CHARACTERISTICS.map { described(of, element) to it } }

    /** Whether [key] has every one of [characteristics], [above] giving what each element is under. */
    internal fun matches(key: String, characteristics: List<GraphRule>, above: (String) -> Set<String>): Boolean = characteristics.all { of ->
        when (of.kind) {
            GraphRule.Kind.OnlyUnder -> of.other in above(key)
            GraphRule.Kind.OnlyNotUnder -> of.other !in above(key)
            GraphRule.Kind.OnlyOver -> key in above(of.other)
            GraphRule.Kind.OnlyNotOver -> key !in above(of.other)
            else -> true
        }
    }

    /** The descriptions of [rules]: the list and the element each is of, and its characteristics. */
    private fun descriptions(rules: List<GraphRule>): List<Pair<Pair<GraphRule.Kind, String>, List<GraphRule>>> =
        rules.filter { it.kind in CHARACTERISTICS && describedOf(it.element) != null }.groupBy { it.element }.map { (key, of) -> describedOf(key)!! to of }

    /** Whether [element] allows other descendants than those it must have ([TaskLanes.Under.guestsFor]). */
    fun allowsOthers(state: SchedulerState, element: String): Boolean = of(state, element, GraphRule.Kind.AllowsOthers).isNotEmpty()

    fun of(state: SchedulerState, element: String, kind: GraphRule.Kind): List<String> =
        state.graphRules.filter { it.element == element && it.kind == kind }.map { it.other }

    /** [state] with the list [kind] of [element] being exactly [others]. */
    fun with(state: SchedulerState, element: String, kind: GraphRule.Kind, others: Collection<String>): SchedulerState {
        val describes = kind in CHARACTERISTICS && describedOf(element) != null
        val wanted = others.filterTo(LinkedHashSet()) {
            when (kind) {
                GraphRule.Kind.AllowsOthers -> it == GraphRule.ANY
                GraphRule.Kind.Formula -> GraphFormulaText.decode(it)?.let { f -> element !in GraphFormula.keysOf(f) } == true
                GraphRule.Kind.MidNode, GraphRule.Kind.EachNode -> ElementCategories.isElement(it)
                else -> if (describes) ElementCategories.isElement(it) else ElementCategories.canBe(element, it)
            }
        }
        if (element.isBlank() || (kind !in OF_LISTS && !describes && !ElementCategories.isElement(element))) return state
        val now = of(state, element, kind)
        if (now.toSet() == wanted) return state
        return state.copy(
            graphRules = state.graphRules.filterNot { it.element == element && it.kind == kind && it.other !in wanted } +
                (wanted - now.toSet()).map { GraphRule(element, kind, it) },
        )
    }

    fun healed(rows: List<GraphRule>): List<GraphRule> = rows.filter { it.element.isNotBlank() && it.other.isNotBlank() }.distinctBy { it.id }

    /** The rules between tasks, as [TaskDag] reads them. [matching]: the tasks that have these characteristics, those a list describes. */
    internal class OfTasks(rules: List<GraphRule>, matching: (List<GraphRule>) -> List<TaskId>) {
        /** What must not be above each task, by either of the two lists. */
        val notAbove = HashMap<TaskId, HashSet<TaskId>>()
        /** What must not stand between each sub-list and its parent. */
        val notBetween = HashMap<String, HashSet<TaskId>>()
        /** The tasks that allow other descendants than those they must have. */
        val open = LinkedHashSet<TaskId>()
        /** What the others each allows must have, or not have, above and below them: any elements. */
        val only = HashMap<TaskId, ArrayList<GraphRule>>()
        val isEmpty: Boolean get() = notAbove.isEmpty() && notBetween.isEmpty()

        private fun refuse(kind: GraphRule.Kind, of: String, other: TaskId) {
            if (kind == GraphRule.Kind.MidNode) { notBetween.getOrPut(of, ::HashSet) += other; return }
            val element = TaskLanes.taskOf(of)?.takeIf { it != other } ?: return
            if (kind == GraphRule.Kind.AntiCategory) notAbove.getOrPut(element, ::HashSet) += other
            else notAbove.getOrPut(other, ::HashSet) += element
        }

        init {
            for (rule in rules) {
                if (rule.kind == GraphRule.Kind.AllowsOthers) { TaskLanes.taskOf(rule.element)?.let(open::add); continue }
                if (rule.kind in CHARACTERISTICS) { TaskLanes.taskOf(rule.element)?.let { only.getOrPut(it, ::ArrayList) += rule }; continue }
                if (rule.kind == GraphRule.Kind.EachNode || rule.kind == GraphRule.Kind.Formula) continue
                refuse(rule.kind, rule.element, TaskLanes.taskOf(rule.other) ?: continue)
            }
            for ((list, of) in descriptions(rules)) for (task in matching(of)) refuse(list.first, list.second, task)
        }
    }

    /** What the account has all the same: pairs of an element and one above it that a list refuses there. */
    fun broken(state: SchedulerState): Set<Pair<String, String>> {
        val pairs = state.graphRules.mapNotNullTo(LinkedHashSet()) {
            when (it.kind) {
                GraphRule.Kind.AntiCategory -> it.element to it.other
                GraphRule.Kind.AntiSub -> it.other to it.element
                else -> null
            }
        }
        val described = descriptions(state.graphRules).filter { it.first.first != GraphRule.Kind.MidNode }
        if (pairs.isEmpty() && described.isEmpty()) return emptySet()
        val categories = ElementTree.ascendants(state)
        val under = TaskLanes.underOf(state) ?: TaskLanes.Under(state)
        val above = HashMap<String, Set<String>>()
        fun aboveOf(key: String) = above.getOrPut(key) {
            categories(key) + TaskLanes.taskOf(key)?.let { t -> under.aboveAll(t).map(SearchDomain::taskKey) }.orEmpty()
        }
        val whole = HashMap<String, Set<String>>()
        fun wholeOf(key: String) = whole.getOrPut(key) { aboveOf(key) + under.keysAbove(key) }
        // (the root of all trees is above whatever is done: no description is of it)
        val root = SearchDomain.taskKey(org.example.project.scheduler.model.WellKnownIds.ROOT_TASK)
        val elements by lazy {
            state.tasks.keys.map(SearchDomain::taskKey) + state.categories.map { ElementTree.categoryKey(it.id) } +
                (state.elementLinks + state.elementCategories).flatMap { listOf(it.child, it.parent) }
        }
        for ((list, of) in described) {
            val (kind, element) = list
            if (kind == GraphRule.Kind.AntiCategory) for (over in wholeOf(element)) { if (over != root && over != element && matches(over, of, ::wholeOf)) pairs += element to over }
            else for (below in elements) if (below != root && below != element && matches(below, of, ::wholeOf) && element in wholeOf(below)) pairs += below to element
        }
        return pairs.filterTo(LinkedHashSet()) { (below, over) -> over in wholeOf(below) }
    }

    /** What breaks all the same what the list [kind] of [element] describes: what is above it, or below it, there already. */
    fun brokenOf(state: SchedulerState, kind: GraphRule.Kind, element: String): List<String> {
        val of = described(kind, element)
        val rows = state.graphRules.filter { it.element == of }
        if (rows.isEmpty()) return emptyList()
        return broken(state.copy(graphRules = rows)).map { (below, over) -> if (kind == GraphRule.Kind.AntiCategory) over else below }
    }

    /** [after], made of [before] by an edit: refused where it puts something under what a list keeps it from. What was so already is let be. */
    fun settle(before: SchedulerState, after: SchedulerState): SchedulerState {
        if (after === before) return after
        // (a loop of the task tree or of "Parents" is drawn: user 2026-12-20, *"Any element can be associated with any element, as children, parents"*)
        if (after.elementCategories !== before.elementCategories || after.graphRules !== before.graphRules) {
            GraphFormulas.impossible(before, after)?.let { return EditRefusal.refused(before, after, "Refused: no graph can satisfy this", it) }
        }
        if (after.graphRules.isEmpty()) return after
        if (
            after.graphRules === before.graphRules && after.cells === before.cells && after.lists === before.lists && after.tasks === before.tasks &&
            after.elementCategories === before.elementCategories && after.elementLinks === before.elementLinks &&
            after.categories === before.categories && after.panels === before.panels && after.mdElements === before.mdElements
        ) return after
        // A description is written one list at a time, and says too much until the last: it is let be, what it finds there with it ([brokenOf]).
        if (after.graphRules !== before.graphRules && (after.graphRules.toSet() - before.graphRules.toSet()).let { new -> new.isNotEmpty() && new.all { describedOf(it.element) != null } }) return after
        // (one taken out leaves a description that says more)
        if (after.graphRules !== before.graphRules && (before.graphRules.toSet() - after.graphRules.toSet()).any { describedOf(it.element) != null }) return after
        val said = GraphFormulas.broken(after)
        if (said.isNotEmpty()) (said - GraphFormulas.broken(before)).firstOrNull()?.let { (element, formula) ->
            val names = GraphFormulas.Names(after)
            return EditRefusal.refused(
                before, after, "Refused: a formula would be false",
                "the formula of \"" + names.of(element) + "\" asks for " + names.write(formula) + ", which would not be true of each place it has",
            )
        }
        val now = broken(after)
        if (now.isEmpty()) return after
        val (below, above) = (now - broken(before)).firstOrNull() ?: return after
        val names = SearchDomain.resolve(after, listOf(below, above), { emptyMap() }).associate { SearchDomain.keyOf(it) to it.name }
        return EditRefusal.refused(
            before, after, "Refused: it breaks an anti-category or anti-sub list",
            "\"" + (names[below] ?: below) + "\" would be under \"" + (names[above] ?: above) + "\", which one of their lists forbids",
        )
    }
}
