package org.example.project.scheduler.domain

/**
 * **The category tree** (`docs/general/DAG.md`): [CategoryDag], with the category sub-lists the user made.
 *
 * With no sub-list it is that DAG, node for node. An element of a sub-list stands with the others of it and nothing else:
 *
 * - **The sub-list is laid as one element**, whose categories are those all its members have, in a node of its own: the
 *   category it is under is on one more node where something else is under it too (a category may be on several nodes). With no
 *   category left to put it under, what else is there is kept apart by a node of no category ([Node.category] null).
 * - **A category that is in a sub-list has that place and no other**, so what it holds is under it there: an element of A and
 *   of D, each in a sub-list, is under A and under D (*"An element can appear several times in the category tree"*). What other
 *   categories it has are laid under those, by a DAG of their own.
 */
object CategoryLayout {
    /** [parents], indices of nodes. [elements]: what stands in it, its nodes aside. [path]: its categories, the root's first. */
    class Node(val id: String, val category: String?, val parents: List<Int>, val elements: List<String>, val path: List<String>, val subList: String?)

    /** [loose]: the elements at the root, in no node. */
    class Layout(val nodes: List<Node>, val loose: List<String>) {
        /** Every element and category met going down from the root. */
        fun drawn(): Set<String> {
            val under = Array(nodes.size) { ArrayList<Int>() }
            nodes.forEachIndexed { i, node -> node.parents.forEach { under[it] += i } }
            val out = loose.toHashSet()
            val open = nodes.indices.filterTo(ArrayList()) { nodes[it].parents.isEmpty() }
            val seen = open.toHashSet()
            while (open.isNotEmpty()) open.removeAt(open.size - 1).let { i ->
                out += nodes[i].elements
                nodes[i].category?.let(out::add)
                under[i].forEach { if (seen.add(it)) open += it }
            }
            return out
        }
    }

    private class Made(val category: String?, val subList: String?) {
        val parents = LinkedHashSet<Made>()
        val elements = ArrayList<String>()
    }

    /**
     * [elements] laid out: [categoriesOf], every category an element is in, at any height; [subListOf], the sub-list each
     * element is in; the others as [CategoryDag.of]'s.
     */
    fun of(
        elements: List<String>, categoriesOf: (String) -> Set<String>, subListOf: Map<String, String>,
        titles: Map<String, String>, order: List<String> = emptyList(), work: Int,
    ): Layout {
        val memo = HashMap<String, Set<String>>()
        fun carried(key: String): Set<String> = memo.getOrPut(key) { categoriesOf(key) - key }
        val fixed = elements.flatMapTo(LinkedHashSet()) { carried(it) }.filterTo(LinkedHashSet()) { it in subListOf }
        val placed = (elements + fixed).distinct()
        val groups = placed.filter { it in subListOf }.groupBy(subListOf::getValue)

        /** What is laid as one: an element alone, or a sub-list. */
        class Item(val key: String, val members: List<String>?, val set: Set<String>)
        val items = placed.filter { it !in subListOf }.map { Item(it, null, carried(it)) } +
            groups.map { (list, members) -> Item("sub-list $list", members, members.map(::carried).reduce { a, b -> a intersect b } - members.toSet()) }

        val nodes = ArrayList<Made>()
        val places = fixed.associateWith { Made(it, null) }
        val loose = ArrayList<String>()
        fun put(members: List<String>, into: Collection<Made>) {
            for (m in members) places[m]?.parents?.addAll(into) ?: if (into.isEmpty()) loose += m else into.forEach { it.elements += m }
        }

        // Under which fixed categories each goes: the lowest it has, the others being above those.
        fun lowest(set: Set<String>): Set<String> = set.filterTo(LinkedHashSet()) { it in fixed }.let { own ->
            own.filterTo(LinkedHashSet()) { c -> own.none { o -> o != c && c in carried(o) && (o !in carried(c) || o < c) } }
        }
        val under = items.groupBy { lowest(it.set) }
        // The sub-lists with no category left to be under, and what holds them: placed once all the rest is.
        val direct = ArrayList<Pair<Item, List<Made>>>()
        for ((roots, here) in under) {
            val holders = roots.map(places::getValue)
            val above = roots.flatMapTo(HashSet()) { carried(it) + it }
            fun rest(item: Item) = item.set.filterTo(LinkedHashSet()) { it !in above && it !in fixed }
            val (straight, deeper) = here.partition { rest(it).isEmpty() }
            val dag = CategoryDag.of(deeper.associate { it.key to rest(it) }, titles, order, (work / under.size).coerceAtLeast(1))
            val byKey = deeper.associateBy { it.key }
            val made = dag.map { Made(it.category, null) }
            val hasNodes = dag.flatMapTo(HashSet()) { it.parents }
            dag.forEachIndexed { i, node ->
                val parents = if (node.parents.isEmpty()) holders else node.parents.map(made::get)
                made[i].parents += parents
                val (lists, alone) = node.files.map(byKey::getValue).partition { it.members != null }
                made[i].elements += alone.map { it.key }
                // (a node made only for one that is now on its own is not drawn empty)
                if (alone.isNotEmpty() || i in hasNodes || lists.isEmpty()) nodes += made[i]
                for (list in lists) Made(node.category, list.key).also { it.parents += parents; nodes += it; put(list.members!!, listOf(it)) }
            }
            val (lists, alone) = straight.partition { it.members != null }
            put(alone.map { it.key }, holders)
            lists.mapTo(direct) { it to holders }
        }
        // Kept apart from what else is there, in any of the places it stands in.
        val apart = direct.map { (_, holders) ->
            if (holders.isEmpty()) loose.isNotEmpty() || nodes.any { it.parents.isEmpty() } || direct.count { it.second.isEmpty() } > 1
            else holders.any { h -> h.elements.isNotEmpty() || (nodes + places.values).any { h in it.parents } || direct.count { h in it.second } > 1 }
        }
        direct.forEachIndexed { i, (list, holders) ->
            if (apart[i]) Made(null, list.key).also { it.parents += holders; nodes += it; put(list.members!!, listOf(it)) }
            else put(list.members!!, holders)
        }
        nodes += places.values

        val paths = HashMap<Made, List<String>>()
        fun pathOf(node: Made, below: Set<Made>): List<String> = paths[node] ?: run {
            val up = node.parents.filter { it !in below }.flatMap { pathOf(it, below + node) }.filter { it != node.category }.distinct()
            (up + listOfNotNull(node.category)).also { if (below.isEmpty()) paths[node] = it }
        }
        val index = nodes.withIndex().associate { it.value to it.index }
        return Layout(
            nodes.map { n ->
                val path = pathOf(n, emptySet())
                Node("CategoryNode/" + path.sorted().joinToString(",") + n.subList?.let { "|$it" }.orEmpty(), n.category, n.parents.map(index::getValue), n.elements, path, n.subList)
            },
            loose,
        )
    }
}
