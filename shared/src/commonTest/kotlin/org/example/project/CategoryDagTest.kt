package org.example.project

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.TimeSource
import org.example.project.scheduler.domain.CategoryDag

/** `docs/general/md files.md`: the DAG of categories, as few nodes as possible, each md file in it once. */
class CategoryDagTest {
    private fun dag(files: Map<String, Set<String>>): List<CategoryDag.Node> {
        val nodes = CategoryDag.of(files, files.values.flatten().associateWith { it })
        // Whatever the files: each once, its categories those of its node and of all above it, parents before children.
        assertEquals(files.filterValues { it.isNotEmpty() }.keys.sorted(), nodes.flatMap { it.files }.sorted())
        val above = ArrayList<Set<String>>()
        for ((i, node) in nodes.withIndex()) {
            assertTrue(node.parents.all { it < i })
            above += node.parents.flatMapTo(hashSetOf(node.category)) { above[it] }
            assertEquals(above[i], node.path.toSet())
            assertEquals(node.path.size, node.path.toSet().size)
            assertEquals(node.category, node.path.last())
            for (f in node.files) assertEquals(files.getValue(f), above[i])
        }
        return nodes
    }

    private fun show(nodes: List<CategoryDag.Node>) = nodes.map { n -> n.path.joinToString(">") + n.files }.toSet()

    @Test
    fun a_category_is_on_several_nodes_and_a_node_under_several() {
        val h = "Health"; val w = "Work"; val s = "Sport"; val t = "Travel"
        val nodes = dag(mapOf("a" to setOf(h), "b" to setOf(w), "c" to setOf(h, s), "d" to setOf(w, s), "e" to setOf(h, w, t), "f" to emptySet()))
        assertEquals(setOf("Health[a]", "Work[b]", "Health>Sport[c]", "Work>Sport[d]", "Health>Work>Travel[e]"), show(nodes))
        assertEquals(2, nodes.single { it.category == t }.parents.size)
    }

    @Test
    fun where_as_few_nodes_do_the_category_of_more_files_is_higher_then_the_first_by_title() {
        assertEquals(setOf("A[]", "A>B[x]"), show(dag(mapOf("x" to setOf("B", "A")))))
        assertEquals(setOf("B[]", "B>A[x]", "B>C[y]"), show(dag(mapOf("x" to setOf("A", "B"), "y" to setOf("B", "C")))))
    }

    /** Against every DAG there is over four categories: a set of nodes is one when each is reached from the smaller ones. */
    @Test
    fun no_dag_has_fewer_nodes() {
        val families = (0 until (1 shl 15)).filter { family ->
            (1..15).all { s ->
                (family shr (s - 1)) and 1 == 0 ||
                    (s and (1..15).filter { it != s && it and s == it && (family shr (it - 1)) and 1 == 1 }.fold(0) { a, b -> a or b }.inv()).countOneBits() <= 1
            }
        }
        val r = Random(1)
        repeat(300) {
            val wanted = List(1 + r.nextInt(6)) { 1 + r.nextInt(15) }.toSet()
            val mask = wanted.fold(0) { a, s -> a or (1 shl (s - 1)) }
            val fewest = families.filter { it and mask == mask }.minOf { it.countOneBits() }
            val files = wanted.associate { s -> "f$s" to (0..3).filter { (s shr it) and 1 == 1 }.map { "c$it" }.toSet() }
            assertEquals(fewest, dag(files).size, "$files")
        }
    }

    /**
     * `docs/general/directed graph.md`: *"Every element in the DAG must have all the elements in its "category" list to be in its ascendants"*: the
     * categories too, in each place they have. Against every such DAG over four categories.
     */
    @Test
    fun a_category_in_a_category_stands_under_it_wherever_it_is() {
        // (each family of sets of categories where each set is reached from the smaller ones)
        val families = (0 until (1 shl 15)).filter { family ->
            (1..15).all { s ->
                (family shr (s - 1)) and 1 == 0 ||
                    (s and (1..15).filter { it != s && it and s == it && (family shr (it - 1)) and 1 == 1 }.fold(0) { a, b -> a or b }.inv()).countOneBits() <= 1
            }
        }
        val r = Random(4)
        var more = 0
        repeat(400) { round ->
            // What each is in, at any height: only ones before it, whatever their names.
            val over = IntArray(4)
            for (c in 0..3) for (o in 0 until c) if (r.nextInt(3) == 0) over[c] = over[c] or (1 shl o) or over[o]
            fun closed(s: Int) = (0..3).filter { (s shr it) and 1 == 1 }.fold(s) { a, c -> a or over[c] }
            val wanted = List(1 + r.nextInt(6)) { closed(1 + r.nextInt(15)) }.toSet()
            val names = listOf("a", "b", "c", "d").shuffled(r)
            fun named(s: Int) = (0..3).filter { (s shr it) and 1 == 1 }.map(names::get).toSet()
            val nodes = CategoryDag.of(wanted.associate { "f$it" to named(it) }, emptyMap()) { named(over[names.indexOf(it)]) }
            val above = ArrayList<Set<String>>()
            for (node in nodes) {
                val up = node.parents.flatMapTo(HashSet()) { above[it] }
                assertTrue(up.containsAll(named(over[names.indexOf(node.category)])), "round $round: ${node.category} under $up")
                above += up + node.category
                for (f in node.files) assertEquals(named(f.drop(1).toInt()), above.last(), "round $round")
            }
            assertEquals(wanted.map { "f$it" }.toSet(), nodes.flatMap { it.files }.toSet(), "round $round")
            val mask = wanted.fold(0) { a, s -> a or (1 shl (s - 1)) }
            val open = (1..15).filter { closed(it) != it }.fold(0) { a, s -> a or (1 shl (s - 1)) }
            val fewest = families.filter { it and mask == mask && it and open == 0 }.minOf { it.countOneBits() }
            more += nodes.size - fewest
            assertTrue(nodes.size in fewest..fewest + 1, "round $round: ${nodes.size} nodes where $fewest do")
        }
        println("categories in categories: $more nodes more than there could be, in 400 DAGs")
    }

    /** A large account, and one made to be hard: no significant CPU, and the same answer whatever the order of the files' sets. */
    @Test
    fun it_costs_little_whatever_the_files() {
        for ((categories, most) in listOf(60 to 4, 300 to 2, 400 to 6)) {
            val r = Random(categories)
            val files = (1..2000).associate { "f$it" to List(1 + r.nextInt(most)) { "c${r.nextInt(categories)}" }.toSet() }
            val pairs = files.filterValues { it.size == 2 || most > 2 }
            dag(pairs)
            val start = TimeSource.Monotonic.markNow()
            val nodes = CategoryDag.of(pairs, emptyMap())
            val took = start.elapsedNow().inWholeMilliseconds
            println("md category DAG: ${pairs.size} files, $categories categories, up to $most each: ${nodes.size} nodes in $took ms")
            assertTrue(took < 1500, "$took ms")
            assertEquals(show(nodes), show(CategoryDag.of(pairs.mapValues { it.value.reversed().toSet() }, emptyMap())))
        }
    }

    /** `docs/general/window_row.md`: *"If the user wants another order, they can change it"*, one under the other. */
    @Test
    fun the_users_order_puts_the_categories_one_under_the_other() {
        val files = mapOf("x" to setOf("A", "B", "C"), "y" to setOf("B", "C"), "z" to setOf("A"))
        fun shown(first: List<String>) = show(CategoryDag.of(files, files.values.flatten().associateWith { it }, first))
        assertEquals(setOf("C[]", "C>B[y]", "C>B>A[x]", "A[z]"), shown(listOf("C", "B", "A")))
        assertTrue("B>C[y]" in shown(listOf("B", "C")), "${shown(listOf("B", "C"))}")
    }

    /** *"The minimum-node DAG is calculated according to q"*: with little of it, a DAG all the same. */
    @Test
    fun with_little_q_it_is_a_dag_all_the_same() {
        val r = Random(3)
        val files = (1..200).associate { "f$it" to List(1 + r.nextInt(5)) { "c${r.nextInt(30)}" }.toSet() }
        val nodes = CategoryDag.of(files, emptyMap(), work = CategoryDag.workFor(1e-6))
        assertEquals(files.keys, nodes.flatMap { it.files }.toSet())
        for (n in nodes) for (f in n.files) assertEquals(files.getValue(f), n.path.toSet())
        assertTrue(CategoryDag.workFor(0.5) > CategoryDag.workFor(0.05))
    }
}
