package org.example.project

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.CategorySubListMember
import org.example.project.scheduler.domain.ElementLink
import org.example.project.scheduler.domain.ElementTree
import org.example.project.scheduler.domain.GraphRule
import org.example.project.scheduler.domain.MdDomain
import org.example.project.scheduler.domain.MdElement
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.shownRowOrder

/** `docs/general/directed graph.md`: *"Every element in the "direct parents" list of an element must appear among its direct parents."* */
class DirectParentsTest {
    private fun md(name: String) = "Md/$name"

    private fun links(of: List<Pair<String, String>>) = of.map { (child, parent) -> ElementLink(ElementTree.linkId(md(parent), md(child)), md(parent), md(child)) }

    /** [parents] and [categories]: child to parent. */
    private fun notes(names: List<String>, parents: List<Pair<String, String>>, categories: List<Pair<String, String>> = emptyList()) =
        SchedulerState.empty().copy(mdElements = names.map { MdElement(it, "# $it") }, elementLinks = links(parents), elementCategories = links(categories))

    private fun treeOf(state: SchedulerState) = SearchDomain.categoryTreeOf(state, SearchDomain.resolve(state, state.mdElements.map { md(it.id) }))

    private fun drawn(state: SchedulerState): String {
        val tree = treeOf(state)
        fun line(row: SearchDomain.Result, depth: Int): List<String> =
            listOf("  ".repeat(depth) + row.name) + if (depth > 8) emptyList() else tree.rowsOf[SearchDomain.nodeKeyOf(row)].orEmpty().flatMap { line(it, depth + 1) }
        return tree.roots.flatMap { line(it, 0) }.joinToString("\n")
    }

    /** As the user does it, through "Parents". */
    @Test
    fun a_note_given_a_parent_stands_right_under_it_in_life_context_and_in_the_files() {
        val names = listOf("Life", "Health", "Sleep", "Food", "Alone")
        fun SchedulerState.under(child: String, parent: String) =
            ElementTree.parentIntents(this, listOf(md(child)), md(parent), on = true).fold(this) { s, i -> SchedulerReducer.reduce(s, i) }
        val s = notes(names, emptyList()).under("Health", "Life").under("Sleep", "Health").under("Food", "Health")
        assertEquals("Life\n  Health\n    Sleep\n    Food\nAlone", drawn(s))
        val related = MdDomain.relations(s)
        assertEquals(MdDomain.Related(parents = listOf("Life"), children = listOf("Sleep", "Food")), related["Health"])
        assertEquals(MdDomain.Related(parents = listOf("Health"), siblings = listOf("Food")), related["Sleep"])
        assertTrue("## Parents\n\n- health.md" in MdDomain.folderFiles(s).getValue("sleep.md"))
        assertEquals("Life\n  Health\n    Sleep\nFood\nAlone", drawn(SchedulerReducer.reduce(s, SchedulerIntent.Undo)))
    }

    /** A file made in the md folder says its direct parents in the list the app writes there; one unit, undone whole. */
    @Test
    fun a_new_file_names_its_direct_parents() {
        fun file(title: String, vararg parents: String) = MdDomain.FolderChange(
            "${title.lowercase()}.md", MdDomain.withLists("# $title", MdDomain.Related(parents = parents.toList()), parents.associateWith { it }),
        )
        val s = notes(listOf("Life"), emptyList())
        val changes = listOf(file("Sleep", "Health.md"), file("Health", "life.md", "gone.md"), file("House", "life.md", "health.md"))
        val next = SchedulerReducer.reduce(s, SchedulerIntent.ApplyMdFolderChanges(changes))
        assertEquals("Life\n  Health\n    Sleep\n    House\n  House", drawn(next))
        assertEquals(listOf("# Life", "# Sleep", "# Health", "# House"), next.mdElements.map { it.text })
        val back = org.example.project.scheduler.persistence.SchedulerStateCodec.decode(org.example.project.scheduler.persistence.SchedulerStateCodec.encode(next))!!
        val undone = SchedulerReducer.reduce(back, SchedulerIntent.Undo)
        assertEquals(s.mdElements to s.elementLinks, undone.mdElements to undone.elementLinks)
        assertEquals(next.elementLinks, SchedulerReducer.reduce(undone, SchedulerIntent.Redo).elementLinks)
        // The lists of a file that is there stay the app's.
        val edited = MdDomain.folderFiles(next).getValue("sleep.md").replace("health.md", "life.md").replace("# Sleep", "# Sleep\nmore")
        val after = SchedulerReducer.reduce(next, SchedulerIntent.ApplyMdFolderChanges(listOf(MdDomain.FolderChange("sleep.md", edited))))
        assertEquals(next.elementLinks, after.elementLinks)
        assertTrue(after.mdElements.any { it.text == "# Sleep\nmore" })
    }

    @Test
    fun a_note_with_two_direct_parents_is_right_under_each() {
        val s = notes(listOf("A", "B", "X", "Y"), listOf("X" to "A", "X" to "B", "Y" to "X"))
        assertEquals("A\n  X\n    Y\nB\n  X\n    Y", drawn(s))
        assertEquals(listOf("A", "B"), MdDomain.relations(s).getValue("X").parents)
    }

    /** The parent is where the category is too, with only what needs both there. */
    @Test
    fun a_category_its_parent_has_not_is_above_both() {
        val s = notes(listOf("Sport", "Shopping", "Milk", "Shoes"), listOf("Milk" to "Shopping", "Shoes" to "Shopping"), listOf("Shoes" to "Sport"))
        assertEquals("Shopping\n  Milk\nSport\n  Shopping\n    Shoes", drawn(s))
        // With nothing else in it, the parent is there alone.
        assertEquals("Sport\n  Shopping\n    Shoes", drawn(notes(listOf("Sport", "Shopping", "Shoes"), listOf("Shoes" to "Shopping"), listOf("Shoes" to "Sport"))))
        // A category that is in the parent itself: the parent is above it, and right above the note.
        assertEquals("A\n  B\n    A\n      X", drawn(notes(listOf("A", "B", "X"), listOf("X" to "A"), listOf("X" to "B", "B" to "A"))))
        // What is above the parent already is not asked again.
        val above = s.copy(elementLinks = s.elementLinks + links(listOf("Shopping" to "Sport")))
        assertEquals("Sport\n  Shopping\n    Milk\n    Shoes", drawn(above))
    }

    @Test
    fun what_has_a_note_as_its_category_follows_it_under_its_parent() =
        assertEquals("A\n  X\n    Y", drawn(notes(listOf("A", "X", "Y"), listOf("X" to "A"), listOf("Y" to "X"))))

    @Test
    fun parents_in_a_circle_are_all_drawn() {
        val s = notes(listOf("A", "B", "C"), listOf("A" to "B", "B" to "A"))
        assertEquals("A\n  B\nC", drawn(s))
    }

    @Test
    fun an_anti_category_list_refuses_a_direct_parent_too() {
        val s = SchedulerReducer.reduce(notes(listOf("A", "B", "X"), listOf("B" to "A")), SchedulerIntent.SetGraphRules(md("X"), GraphRule.Kind.AntiCategory, listOf(md("A"))))
        val refused = SchedulerReducer.reduce(s, SchedulerIntent.SetElementLinks(s.elementLinks + links(listOf("X" to "B"))))
        assertEquals(s.elementLinks, refused.elementLinks)
    }

    /** With category sub-lists too, circles included: every note is drawn, right under each of its direct parents but in a circle, no two rows under one key. */
    @Test
    fun with_sub_lists_nothing_is_lost() {
        val r = Random(23)
        var checked = 0
        repeat(1000) { round ->
            val names = (0..6).map { "n$it" }
            val circles = round % 3 == 2
            fun some(one: Int) = names.flatMapIndexed { i, child -> names.filterIndexed { j, p -> p != child && (circles || j < i) && r.nextInt(one) == 0 }.map { child to it } }
            val parents = some(6)
            val categories = some(9)
            val s = notes(names, parents, categories).copy(categorySubLists = names.filter { r.nextInt(3) == 0 }.map { CategorySubListMember(md(it), "l" + r.nextInt(2)) })
            val tree = treeOf(s)
            val why = "round $round parents $parents categories ${s.elementCategories.map { it.id }} lists ${s.categorySubLists}\n"
            val rows = tree.rowsOf.values.flatten() + tree.roots
            assertEquals(emptySet(), names.toSet() - rows.map { it.name }.toSet(), why)
            // A sub-list is as one element: one of it over another of it is a circle too.
            val inOne = s.categorySubLists.associate { it.element.substringAfter('/') to it.list }
            val up = (parents + categories).groupBy({ inOne[it.first] ?: it.first }, { inOne[it.second] ?: it.second })
            fun circular(at: String, met: Set<String>): Boolean = at in met || up[at].orEmpty().any { circular(it, met + at) }
            if (names.none { circular(inOne[it] ?: it, emptySet()) }) {
                checked++
                // (a member of a sub-list is under its parent through the node of the sub-list)
                fun under(node: String): List<String> = tree.rowsOf[node].orEmpty().flatMap { row ->
                    if (row.kind == SearchDomain.Kind.Type) under(SearchDomain.nodeKeyOf(row)) else listOf(row.name)
                }
                val inList = s.categorySubLists.mapTo(HashSet()) { it.element }
                for ((child, parent) in parents) if (md(parent) !in inList) {
                    assertTrue(rows.any { it.name == parent && child in under(SearchDomain.nodeKeyOf(it)) }, why + "$child is not right under $parent\n" + drawn(s))
                }
            }
            val open = HashSet<String>()
            repeat(5) { shownRowOrder(s, tree.roots, open, typeRows = tree.rowsOf).forEach { open += it.child?.rowKey ?: ("result/" + SearchDomain.keyOf(tree.roots[it.index])) } }
            val keys = shownRowOrder(s, tree.roots, open, typeRows = tree.rowsOf).mapNotNull { it.child?.rowKey }
            assertEquals(keys.size, keys.toSet().size, why)
        }
        assertTrue(checked > 200, "$checked")
    }

    /** Whatever the account: every note drawn, right under each of its direct parents and under no other, in all its categories, no two rows under one key. */
    @Test
    fun every_note_is_right_under_its_direct_parents_whatever_the_account() {
        val r = Random(11)
        repeat(1500) { round ->
            val names = (0..6).map { "n$it" }
            // In circles in a third of the rounds.
            val circles = round % 3 == 2
            fun some(one: Int) = names.flatMapIndexed { i, child -> names.filterIndexed { j, p -> p != child && (circles || j < i) && r.nextInt(one) == 0 }.map { child to it } }
            val parents = some(6)
            val categories = some(if (round % 2 == 0) 8 else 1000)
            val s = notes(names, parents, categories)
            val tree = treeOf(s)
            val why = "round $round parents $parents categories $categories\n"
            val rows = tree.rowsOf.values.flatten() + tree.roots
            assertEquals(names.toSet(), rows.mapTo(HashSet()) { it.name }, why)
            val owner = rows.associate { SearchDomain.nodeKeyOf(it) to it.name }
            val placed = tree.rowsOf.flatMap { (node, of) -> of.map { it.name to owner[node] } }.toSet()
            if (!circles) {
                for (name in names) {
                    val wanted = parents.filter { it.first == name }.mapTo(HashSet()) { it.second }
                    if (wanted.isEmpty()) continue
                    assertEquals<Set<String?>>(wanted, placed.filter { it.first == name }.mapTo(HashSet()) { it.second }, why + drawn(s))
                    assertTrue(tree.roots.none { it.name == name }, why + drawn(s))
                }
                val above = ElementTree.ascendants(s)
                val met = HashMap<String, MutableSet<String>>()
                fun walk(row: SearchDomain.Result, path: List<String>) {
                    met.getOrPut(SearchDomain.nodeKeyOf(row) + "#" + row.name, ::HashSet) += path
                    tree.rowsOf[SearchDomain.nodeKeyOf(row)].orEmpty().forEach { walk(it, path + row.name) }
                }
                tree.roots.forEach { walk(it, emptyList()) }
                for ((at, path) in met) at.substringAfterLast('#').let { name ->
                    for ((_, c) in categories.filter { it.first == name }) assertTrue(c in path, why + "$name is not in $c\n" + drawn(s))
                    assertTrue(path.all { md(it) in above(md(name)) || categories.isNotEmpty() }, why + drawn(s))
                }
            }
            val open = HashSet<String>()
            repeat(5) { shownRowOrder(s, tree.roots, open, typeRows = tree.rowsOf).forEach { open += it.child?.rowKey ?: ("result/" + SearchDomain.keyOf(tree.roots[it.index])) } }
            val keys = shownRowOrder(s, tree.roots, open, typeRows = tree.rowsOf).mapNotNull { it.child?.rowKey }
            assertEquals(keys.size, keys.toSet().size, why)
            MdDomain.relations(s)
        }
    }
}
