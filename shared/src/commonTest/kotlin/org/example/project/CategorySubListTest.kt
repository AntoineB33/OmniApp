package org.example.project

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.CategorySubListMember
import org.example.project.scheduler.domain.ElementCategories
import org.example.project.scheduler.domain.ElementLink
import org.example.project.scheduler.domain.ElementTree
import org.example.project.scheduler.domain.MdDomain
import org.example.project.scheduler.domain.MdElement
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.shownRowOrder

/** `docs/general/directed graph.md`: tasks as categories, and the category sub-lists. */
class CategorySubListTest {
    private val names = listOf("main tree", "A", "B", "C", "D", "E", "F")
    private fun task(name: String) = "Task/$name"

    private fun tasks() = SchedulerState.empty().let { s ->
        s.copy(
            tasks = s.tasks + names.associate { TaskId(it) to Task(TaskId(it), it) },
            titleToTaskIds = s.titleToTaskIds + names.associateWith { listOf(TaskId(it)) },
        )
    }

    private fun SchedulerState.then(vararg intents: SchedulerIntent) = intents.fold(this) { s, i -> SchedulerReducer.reduce(s, i) }

    /** The document's example, as the user does it. */
    private fun example() = tasks().then(
        *listOf("A", "B", "C", "D", "E").map { SchedulerIntent.SetElementCategories(task(it), listOf(task("main tree"))) }.toTypedArray(),
        SchedulerIntent.SetElementCategories(task("F"), listOf(task("A"), task("D"))),
        SchedulerIntent.SetCategorySubList(listOf(task("A")), listOf("A", "B", "C").map(::task)),
        SchedulerIntent.SetCategorySubList(listOf(task("E")), listOf("E", "D").map(::task)),
    )

    private fun drawn(state: SchedulerState, keys: List<String>): String {
        val tree = SearchDomain.categoryTreeOf(state, SearchDomain.resolve(state, keys))
        fun line(row: SearchDomain.Result, depth: Int): List<String> =
            listOf("  ".repeat(depth) + row.name) + tree.rowsOf[SearchDomain.nodeKeyOf(row)].orEmpty().flatMap { line(it, depth + 1) }
        return tree.roots.flatMap { line(it, 0) }.joinToString("\n")
    }

    @Test
    fun the_example_of_the_document() {
        assertEquals(
            """
            main tree
              A
                F
              B
              C
            main tree
              D
                F
              E
            """.trimIndent(),
            drawn(example(), names.map(::task)),
        )
    }

    @Test
    fun a_task_as_a_category_is_neither_a_parent_nor_a_child() {
        val s = example()
        assertEquals(listOf(task("A"), task("D")), ElementCategories.of(s, task("F")))
        assertEquals(emptyList(), ElementTree.parentsOf(s, task("F")))
        assertEquals(emptyList(), ElementTree.childrenOf(s, task("A")))
        assertEquals(tasks().cells, s.cells)
        assertEquals(emptyList(), ElementCategories.of(s.then(SchedulerIntent.SetElementCategories(task("F"), listOf(task("F")))), task("F")), "never of itself")
    }

    @Test
    fun an_element_is_in_one_sub_list_at_most() {
        val s = example()
        assertEquals(listOf(task("A")), ElementCategories.refused(s, listOf(task("E")), listOf("E", "D", "A").map(::task)))
        assertEquals(s.categorySubLists, s.then(SchedulerIntent.SetCategorySubList(listOf(task("E")), listOf("E", "D", "A").map(::task))).categorySubLists)
        // Taken out of its own, it can join the other.
        val moved = s.then(
            SchedulerIntent.SetCategorySubList(listOf(task("A")), listOf("B", "C").map(::task)),
            SchedulerIntent.SetCategorySubList(listOf(task("E")), listOf("E", "D", "A").map(::task)),
        )
        assertEquals(setOf(task("D"), task("E")), ElementCategories.besides(moved, task("A")).toSet())
        assertEquals(listOf(task("C")), ElementCategories.besides(moved, task("B")))
        // One alone is no sub-list.
        assertEquals(emptyList(), ElementCategories.besides(moved.then(SchedulerIntent.SetCategorySubList(listOf(task("B")), listOf(task("B")))), task("C")))
    }

    @Test
    fun they_are_stored_undone_and_absent_in_what_was_written_before() {
        val s = example()
        val encoded = SchedulerStateCodec.encode(s)
        val back = SchedulerStateCodec.decode(encoded)!!
        assertEquals(s.elementCategories.toSet() to s.categorySubLists.toSet(), back.elementCategories.toSet() to back.categorySubLists.toSet())
        // The shape before: neither field.
        val before = encoded.replace(Regex(""","(elementCategories|categorySubLists)":\[[^]]*]"""), "")
        assertTrue("categorySubLists\":[" !in before)
        val old = SchedulerStateCodec.decode(before)!!
        assertEquals(0 to 0, old.elementCategories.size to old.categorySubLists.size)
        assertEquals(s.tasks.keys, old.tasks.keys)
        // Healed: an element in two sub-lists is in the first.
        val twice = s.copy(categorySubLists = s.categorySubLists + CategorySubListMember(task("A"), "other"))
        assertEquals(s.categorySubLists.toSet(), SchedulerStateCodec.decode(SchedulerStateCodec.encode(twice))!!.categorySubLists.toSet())
        // One unit each, undone and done again, stored units included.
        val undone = back.then(SchedulerIntent.Undo)
        assertEquals(emptyList(), ElementCategories.besides(undone, task("E")))
        assertEquals(2, ElementCategories.besides(undone, task("A")).size)
        assertEquals(listOf(task("D")), ElementCategories.besides(undone.then(SchedulerIntent.Redo), task("E")))
    }

    /** Row by row: each device's change is kept, and an element put in two sub-lists is in one. */
    @Test
    fun two_devices_merge() {
        val base = example()
        val here = base.then(SchedulerIntent.SetElementCategories(task("F"), listOf("A", "D", "E").map(::task)), SchedulerIntent.SetCategorySubList(listOf(task("A")), listOf("A", "B", "C", "F").map(::task)))
        val there = base.then(SchedulerIntent.SetElementCategories(task("E"), emptyList()), SchedulerIntent.SetCategorySubList(listOf(task("D")), listOf("E", "D", "F").map(::task)))
        val (b, l, r) = listOf(base, here, there).map(SchedulerStateCodec::encodeSnapshot)
        val merged = SchedulerStateCodec.decodeSnapshot(org.example.project.scheduler.sync.SnapshotMerge.merge(b, l, r)!!)!!
        // (and the node of the sub-list it joined)
        assertEquals(setOf("A", "D", "E", "main tree").map(::task).toSet(), ElementCategories.of(merged, task("F")).toSet())
        assertEquals(emptyList(), ElementCategories.of(merged, task("E")))
        assertEquals(1, merged.categorySubLists.count { it.element == task("F") })
    }

    /** With a sub-list, the lists written in a note's file say the same siblings. */
    @Test
    fun the_notes_of_a_sub_list_are_siblings_of_each_other_only() {
        val s = SchedulerState.empty().copy(
            mdElements = (1..5).map { MdElement("m$it", "# Note $it") } + MdElement("top", "# Top"),
            elementCategories = (1..5).map { ElementLink("Md/top>Md/m$it", "Md/top", "Md/m$it") },
        )
        assertEquals(MdDomain.Related(siblings = listOf("m2", "m3", "m4", "m5"), parents = listOf("top")), MdDomain.relations(s)["m1"])
        val with = s.then(SchedulerIntent.SetCategorySubList(listOf("Md/m1"), listOf("Md/m1", "Md/m2")))
        val related = MdDomain.relations(with)
        assertEquals(MdDomain.Related(siblings = listOf("m2"), parents = listOf("top")), related["m1"])
        assertEquals(MdDomain.Related(siblings = listOf("m4", "m5"), parents = listOf("top")), related["m3"])
        assertEquals((1..5).map { "m$it" }, related.getValue("top").children)
        // At the root too, where nothing is above them.
        val loose = s.copy(elementCategories = emptyList()).then(SchedulerIntent.SetCategorySubList(listOf("Md/m1"), listOf("Md/m1", "Md/m2")))
        assertEquals(MdDomain.Related(siblings = listOf("m2")), MdDomain.relations(loose)["m1"])
        assertEquals(MdDomain.Related(), MdDomain.relations(loose)["m3"], "no parent, no sibling")
    }

    /** Whatever the categories and the sub-lists, circles included: every row is drawn, a sub-list's members together and alone. */
    @Test
    fun a_sub_list_stands_together_and_alone_whatever_the_account() {
        val r = Random(5)
        repeat(1500) { round ->
            val keys = (1..9).map { "Md/m$it" }
            // In circles in half of the rounds.
            val circles = round % 2 == 1
            val links = keys.flatMapIndexed { i, child ->
                keys.filterIndexed { j, p -> p != child && (circles || j < i) && r.nextInt(5) == 0 }.map { ElementLink(ElementTree.linkId(it, child), it, child) }
            }
            val lists = keys.filter { r.nextInt(2) == 0 }.map { CategorySubListMember(it, "l" + r.nextInt(3)) }
            val s = SchedulerState.empty().copy(mdElements = keys.map { MdElement(it.substringAfter('/'), "# " + it) }, elementCategories = links, categorySubLists = lists)
            val tree = SearchDomain.categoryTreeOf(s, SearchDomain.resolve(s, keys))
            val seen = HashSet<String>()
            val nodes = HashSet<String>()
            val holders = ArrayList<List<SearchDomain.Result>>()
            fun walk(rows: List<SearchDomain.Result>) {
                holders += rows
                for (row in rows) {
                    seen += SearchDomain.keyOf(row)
                    if (nodes.add(SearchDomain.nodeKeyOf(row))) walk(tree.rowsOf[SearchDomain.nodeKeyOf(row)].orEmpty())
                }
            }
            walk(tree.roots)
            assertEquals(emptySet(), keys.toSet() - seen, "round $round: a row is not drawn")
            val open = HashSet<String>()
            repeat(4) { shownRowOrder(s, tree.roots, open, typeRows = tree.rowsOf).forEach { shown -> open += shown.child?.rowKey ?: ("result/" + SearchDomain.keyOf(tree.roots[shown.index])) } }
            val rowKeys = shownRowOrder(s, tree.roots, open, typeRows = tree.rowsOf).mapNotNull { it.child?.rowKey }
            assertEquals(rowKeys.size, rowKeys.toSet().size, "round $round: two rows under one key")
            if (circles) return@repeat
            val index = lists.associate { it.element to it.list }
            for (list in lists.groupBy({ it.list }, { it.element }).values.filter { it.size > 1 }) {
                for (rows in holders.map { h -> h.map(SearchDomain::keyOf) }.filter { h -> h.any { it in list } }) {
                    assertEquals(list.toSet(), rows.toSet(), "round $round: $index $links")
                }
            }
        }
    }
}
