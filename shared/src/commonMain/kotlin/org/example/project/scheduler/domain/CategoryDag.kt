package org.example.project.scheduler.domain

/**
 * `docs/general/md files.md` (user 2026-12-22): *"The app creates a DAG where each node is a category with a list of md
 * files, assembled so that the number of nodes is a small as possible (without using significant CPU). An md file can appear
 * only once."*
 *
 * The same DAG lays out any elements by their categories ([SearchDomain.categoryTreeOf], user 2026-12-22); "file" below is
 * one of them.
 *
 * A file stands in one node, and **its categories are that node's and those of every node above it**, no other. So a
 * category may be on several nodes ("Sport" under "Health" and under "Work"), and files of the same categories share one.
 * **A category stands under its own categories, wherever it is** (`docs/general/directed graph.md`: *"Every element in the DAG must have all the
 * elements in its "category" list to be in its ascendants"*), and maybe under others. Of two that are each in the other, which no DAG
 * can satisfy, the first is above.
 *
 * **How few.** One node per different set of categories is needed whatever is done. A set S is reached when at most one
 * category of it is in no smaller set there is: that one is the node's own. Any node added only to reach another can be a
 * root of a single category (whatever it stood under is under S too), so what is left is which categories get a root of their
 * own: for every S, all but one of those no smaller set holds — a vertex cover. Solved exactly while it costs less than
 * [WORK], the greedy choice from there on. Counted, not timed: the same data and `q` make the same DAG. Where categories are in
 * categories, the node added for one is under what it is in alone, those nodes added too where there are none: seldom one more than
 * could be (*"it doesn't need to completely reach those optimization goals"*).
 *
 * Where several are as small, the category more files have is the higher one, then the one that is in fewer categories itself
 * (a task tree's root is above what is in it), then the first by title.
 *
 * **The user's own order** (`window_row.md` § *Tree navigation*, a section since removed: *"If the user wants another order, they can change it in the search
 * configuration"*): the categories they put in order come one under the other in it, whatever nodes that takes; the rest is as above.
 */
object CategoryDag {
    /** Elementary steps of the exact search at the default `q`, past which each choice left is the greedy one. */
    private const val WORK = 100_000

    /** *"The minimum-node DAG is calculated according to q, so it is never significant in CPU usage"*: as many steps as [q] gives. */
    fun workFor(q: Double): Int = (WORK * q / org.example.project.scheduler.state.DEFAULT_PLAN_RESOURCES).toInt().coerceAtLeast(1)

    /** [parents] are indices in the list of nodes, always before this one. [path]: the categories of its files, the root's first. */
    class Node(val category: String, val parents: List<Int>, val files: List<String>, val path: List<String>)

    /**
     * [files]: each file's categories, all of them; [titles]: a category's name. A file with no category is in no node. [first]: the
     * categories the user put in order, the highest first; [work]: [workFor]; [over]: the categories a category is in, all of them.
     */
    fun of(files: Map<String, Set<String>>, titles: Map<String, String>, first: List<String> = emptyList(), work: Int = WORK, over: (String) -> Set<String> = { emptySet() }): List<Node> {
        val count = HashMap<String, Int>()
        for (set in files.values) for (c in set) count[c] = (count[c] ?: 0) + 1
        // The highest first: every category is its place in this order from here on.
        val order = count.keys.sortedWith(compareBy({ first.indexOf(it).let { i -> if (i < 0) first.size else i } }, { -count.getValue(it) }, { over(it).size }, { titles[it].orEmpty().lowercase() }, { it }))
        val place = order.withIndex().associate { it.value to it.index }
        val filesOf = LinkedHashMap<Set<Int>, MutableList<String>>()
        for ((file, set) in files) if (set.isNotEmpty()) filesOf.getOrPut(set.mapTo(HashSet(), place::getValue), ::ArrayList).add(file)
        // What is above each category, at any height, and with it: every set below holds all that is above what it holds.
        val above = order.indices.map { c -> over(order[c]).mapNotNull(place::get).filterTo(HashSet()) { o -> o != c && (o < c || order[c] !in over(order[o])) } }
        fun with(categories: Collection<Int>): Set<Int> = categories.flatMapTo(HashSet(categories)) { above[it] }

        // One node per step down the user's order.
        val asked = first.count { it in count }
        val steps = filesOf.keys.flatMapTo(HashSet()) { set -> set.filter { it < asked }.sorted().let { chain -> chain.indices.map { with(chain.take(it + 1)) } } }

        // What no smaller set holds of each: all but one of them get a node, and so does what another of them is in.
        val near = HashMap<Int, MutableSet<Int>>()
        val taken = LinkedHashSet<Int>()
        val wanted = filesOf.keys + steps
        val given = Smaller(wanted)
        for (set in if (above.all { it.isEmpty() }) filesOf.keys else wanted) {
            val left = set - given.of(set).flatten().toSet()
            val (held, low) = left.partition { c -> left.any { c in above[it] } }
            taken += held
            for (a in low) for (b in low) if (a != b) near.getOrPut(a, ::HashSet).add(b)
        }
        taken += Cover(work).of(near.filterKeys { it !in taken }.mapValues { (_, n) -> n - taken })
        val all = (wanted + taken.map { with(setOf(it)) }).toMutableSet()
        // …under what it is in: a node for each of those that none of the sets inside its own holds.
        val holding = HashMap<Int, MutableList<Set<Int>>>()
        if (taken.any { above[it].isNotEmpty() }) for (set in all) for (c in set) holding.getOrPut(c, ::ArrayList) += set
        val open = ArrayDeque(taken)
        while (open.isNotEmpty()) {
            val c = open.removeFirst()
            val own = with(setOf(c))
            for (o in above[c]) if (holding.getValue(o).none { c !in it && own.containsAll(it) }) {
                val set = with(setOf(o))
                if (all.add(set)) for (x in set) holding.getOrPut(x, ::ArrayList) += set
                open += o
            }
        }
        val sets = all.sortedWith { a, b ->
            if (a.size != b.size) a.size - b.size
            else a.sorted().zip(b.sorted()).firstOrNull { it.first != it.second }?.let { it.first - it.second } ?: 0
        }
        val index = sets.withIndex().associate { it.value to it.index }
        val smaller = Smaller(sets)
        val nodes = ArrayList<Node>()
        for (set in sets) {
            val below = smaller.of(set).sortedBy(index::getValue)
            // Its own category: the lowest one the sets without it leave the rest covered for; else the lowest that will do.
            fun covered(c: Int, by: List<Set<Int>>) = by.flatten().toSet().containsAll(set - c)
            val lowest = set.sortedDescending()
            val own = lowest.firstOrNull { c -> covered(c, below.filter { c !in it }) } ?: lowest.first { covered(it, below) }
            val from = below.filter { own !in it }.takeIf { covered(own, it) } ?: below
            // Under as few nodes as it takes, the fullest first.
            val left = (set - own).toMutableSet()
            val parents = ArrayList<Int>()
            while (left.isNotEmpty()) {
                val best = from.maxBy { s -> s.count { it in left } }
                left -= best
                parents += index.getValue(best)
            }
            parents.sort()
            nodes += Node(order[own], parents, filesOf[set].orEmpty(), (parents.flatMap { nodes[it].path } + order[own]).let { p -> p.dropLast(1).filter { it != order[own] }.distinct() + p.last() })
        }
        return nodes
    }

    /** The sets strictly inside another, found by their first category instead of against every set. */
    private class Smaller(sets: Collection<Set<Int>>) {
        private val byFirst = sets.groupBy { it.min() }

        fun of(set: Set<Int>): List<Set<Int>> = set.flatMap { byFirst[it].orEmpty() }.filter { it.size < set.size && set.containsAll(it) }
    }

    /** The fewest vertices touching every edge, the first ones (the highest categories) where as few do. */
    private class Cover(private val most: Int) {
        private var work = 0

        fun of(start: Map<Int, Set<Int>>): Set<Int> {
            var graph = start.filterValues { it.isNotEmpty() }
            val taken = HashSet<Int>()
            while (true) {
                // One whose neighbours all touch each other can be left out, and they are all taken: never worse.
                val out = graph.keys.sortedDescending().firstOrNull { v -> graph.getValue(v).let { n -> n.all { a -> work += n.size; n.all { it == a || it in graph.getValue(a) } } } } ?: break
                taken += graph.getValue(out)
                graph = graph.minus(graph.getValue(out) + out)
            }
            if (graph.isEmpty()) return taken
            // Parts that touch nowhere are read apart.
            val part = LinkedHashSet<Int>().also { it += graph.keys.min() }
            val queue = ArrayDeque(part)
            while (queue.isNotEmpty()) for (n in graph.getValue(queue.removeFirst())) if (part.add(n)) queue.addLast(n)
            if (part.size < graph.size) return taken + of(graph.filterKeys { it in part }) + of(graph.filterKeys { it !in part })
            val top = graph.keys.sorted().maxBy { graph.getValue(it).size }
            val with = of(graph.minus(setOf(top))) + top
            if (work > most) return taken + with
            val near = graph.getValue(top)
            val without = of(graph.minus(near + top)) + near
            return taken + if (without.size < with.size) without else with
        }

        private fun Map<Int, Set<Int>>.minus(gone: Set<Int>): Map<Int, Set<Int>> {
            work += size
            return filterKeys { it !in gone }.mapValues { (_, n) -> n.filterTo(HashSet()) { it !in gone } }.filterValues { it.isNotEmpty() }
        }
    }
}
