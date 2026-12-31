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

    /** The lists an element has, those of a sub-list aside. */
    val OF_ELEMENTS: List<GraphRule.Kind> = listOf(GraphRule.Kind.AntiCategory, GraphRule.Kind.AntiSub, GraphRule.Kind.AllowsOthers) + CHARACTERISTICS

    /** Every list of a characteristic, with what it says of the tasks an element takes in. */
    fun characteristicLabel(kind: GraphRule.Kind): String = when (kind) {
        GraphRule.Kind.OnlyUnder -> "Only those with all of these above them:"
        GraphRule.Kind.OnlyNotUnder -> "Only those with none of these above them:"
        GraphRule.Kind.OnlyOver -> "Only those with all of these below them:"
        else -> "Only those with none of these below them:"
    }

    /** Whether [element] allows other descendants than those it must have ([TaskLanes.Under.guestsFor]). */
    fun allowsOthers(state: SchedulerState, element: String): Boolean = of(state, element, GraphRule.Kind.AllowsOthers).isNotEmpty()

    fun of(state: SchedulerState, element: String, kind: GraphRule.Kind): List<String> =
        state.graphRules.filter { it.element == element && it.kind == kind }.map { it.other }

    /** [state] with the list [kind] of [element] being exactly [others]. */
    fun with(state: SchedulerState, element: String, kind: GraphRule.Kind, others: Collection<String>): SchedulerState {
        val wanted = others.filterTo(LinkedHashSet()) {
            when (kind) {
                GraphRule.Kind.AllowsOthers -> it == GraphRule.ANY
                GraphRule.Kind.MidNode -> ElementCategories.isElement(it)
                else -> ElementCategories.canBe(element, it)
            }
        }
        if (element.isBlank() || (kind != GraphRule.Kind.MidNode && !ElementCategories.isElement(element))) return state
        val now = of(state, element, kind)
        if (now.toSet() == wanted) return state
        return state.copy(
            graphRules = state.graphRules.filterNot { it.element == element && it.kind == kind && it.other !in wanted } +
                (wanted - now.toSet()).map { GraphRule(element, kind, it) },
        )
    }

    fun healed(rows: List<GraphRule>): List<GraphRule> = rows.filter { it.element.isNotBlank() && it.other.isNotBlank() }.distinctBy { it.id }

    /** The rules between tasks, as [TaskDag] reads them. */
    internal class OfTasks(rules: List<GraphRule>) {
        /** What must not be above each task, by either of the two lists. */
        val notAbove = HashMap<TaskId, HashSet<TaskId>>()
        /** What must not stand between each sub-list and its parent. */
        val notBetween = HashMap<String, HashSet<TaskId>>()
        /** The tasks that allow other descendants than those they must have. */
        val open = LinkedHashSet<TaskId>()
        /** What the others each allows must have, or not have, above and below them: any elements. */
        val only = HashMap<TaskId, ArrayList<GraphRule>>()
        val isEmpty: Boolean get() = notAbove.isEmpty() && notBetween.isEmpty()

        init {
            for (rule in rules) {
                if (rule.kind == GraphRule.Kind.AllowsOthers) { TaskLanes.taskOf(rule.element)?.let(open::add); continue }
                if (rule.kind in CHARACTERISTICS) { TaskLanes.taskOf(rule.element)?.let { only.getOrPut(it, ::ArrayList) += rule }; continue }
                val other = TaskLanes.taskOf(rule.other) ?: continue
                if (rule.kind == GraphRule.Kind.MidNode) { notBetween.getOrPut(rule.element, ::HashSet) += other; continue }
                val element = TaskLanes.taskOf(rule.element) ?: continue
                if (rule.kind == GraphRule.Kind.AntiCategory) notAbove.getOrPut(element, ::HashSet) += other
                else notAbove.getOrPut(other, ::HashSet) += element
            }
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
        if (pairs.isEmpty()) return emptySet()
        val categories = ElementTree.categoriesAbove(state)
        val under = TaskLanes.underOf(state) ?: TaskLanes.Under(state)
        val above = HashMap<String, Set<String>>()
        fun aboveOf(key: String) = above.getOrPut(key) {
            categories(key) + TaskLanes.taskOf(key)?.let { t -> under.aboveAll(t).map(SearchDomain::taskKey) }.orEmpty()
        }
        return pairs.filterTo(LinkedHashSet()) { (below, over) -> over in aboveOf(below) }
    }

    /** [after], made of [before] by an edit: refused where it puts something under what a list keeps it from. What was so already is let be. */
    fun settle(before: SchedulerState, after: SchedulerState): SchedulerState {
        if (after === before || after.graphRules.isEmpty()) return after
        if (
            after.graphRules === before.graphRules && after.cells === before.cells && after.lists === before.lists && after.tasks === before.tasks &&
            after.elementCategories === before.elementCategories && after.elementLinks === before.elementLinks &&
            after.categories === before.categories && after.panels === before.panels && after.mdElements === before.mdElements
        ) return after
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
