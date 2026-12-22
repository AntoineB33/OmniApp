package org.example.project

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.TimeSource
import org.example.project.scheduler.domain.MdCategoryDag

/** `docs/general/md files.md`: the DAG of categories, as few nodes as possible, each md file in it once. */
class MdCategoryDagTest {
    private fun dag(files: Map<String, Set<String>>): List<MdCategoryDag.Node> {
        val nodes = MdCategoryDag.of(files, files.values.flatten().associateWith { it })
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

    private fun show(nodes: List<MdCategoryDag.Node>) = nodes.map { n -> n.path.joinToString(">") + n.files }.toSet()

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

    /** A large account, and one made to be hard: no significant CPU, and the same answer whatever the order of the files' sets. */
    @Test
    fun it_costs_little_whatever_the_files() {
        for ((categories, most) in listOf(60 to 4, 300 to 2, 400 to 6)) {
            val r = Random(categories)
            val files = (1..2000).associate { "f$it" to List(1 + r.nextInt(most)) { "c${r.nextInt(categories)}" }.toSet() }
            val pairs = files.filterValues { it.size == 2 || most > 2 }
            dag(pairs)
            val start = TimeSource.Monotonic.markNow()
            val nodes = MdCategoryDag.of(pairs, emptyMap())
            val took = start.elapsedNow().inWholeMilliseconds
            println("md category DAG: ${pairs.size} files, $categories categories, up to $most each: ${nodes.size} nodes in $took ms")
            assertTrue(took < 1500, "$took ms")
            assertEquals(show(nodes), show(MdCategoryDag.of(pairs.mapValues { it.value.reversed().toSet() }, emptyMap())))
        }
    }
}
