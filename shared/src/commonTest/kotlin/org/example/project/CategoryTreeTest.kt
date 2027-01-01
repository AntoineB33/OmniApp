package org.example.project

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.ElementLink
import org.example.project.scheduler.domain.ElementTree
import org.example.project.scheduler.domain.MdDomain
import org.example.project.scheduler.domain.MdElement
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.model.Category
import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.shownRowOrder

/**
 * User 2026-12-22: *"Add the search configuration that for the tree system replaces parent-children with a minimum-node DAG,
 * based on the categories associated with the elements."* ([SearchDomain.Config.categoryTree]).
 */
class CategoryTreeTest {
    private fun category(id: String) = ElementTree.categoryKey(CategoryId(id))

    /** [of]: each element's categories (a category's key: the ones it is put in). */
    private fun account(mds: Int, categories: List<String>, of: List<Pair<String, String>>) = SchedulerState.empty().copy(
        mdElements = (1..mds).map { MdElement("md-$it", "# Note $it") },
        categories = categories.map { Category(CategoryId(it), it) },
        elementLinks = of.map { (child, parent) -> ElementLink(ElementTree.linkId(parent, child), parent, child) },
    )

    private fun rows(state: SchedulerState, vararg kinds: SearchDomain.Kind) =
        SearchDomain.results(state, kinds.toSet(), "").filter { it.kind != SearchDomain.Kind.Creation }

    /** Everything the tree draws when every row is open, a line each: its depth, its name, its detail for a category. */
    private fun drawn(state: SchedulerState, tree: SearchDomain.NavigationTree): List<String> {
        fun under(node: String, depth: Int): List<String> = tree.rowsOf.getValue(node).flatMap { row -> line(row, depth) + under(SearchDomain.nodeKeyOf(row), depth + 1) }
        return tree.roots.flatMap { line(it, 0) + under(SearchDomain.nodeKeyOf(it), 1) }
    }

    private fun line(row: SearchDomain.Result, depth: Int) =
        listOf("  ".repeat(depth) + row.name + if (row is SearchDomain.ItemResult && row.node != null) " (${row.detail})" else "")

    @Test
    fun the_rows_are_laid_out_by_category_and_by_direct_parent() {
        val (h, w, s) = listOf("Health", "Work", "Sport").map(::category)
        val state = account(
            6, listOf("Health", "Work", "Sport"),
            listOf("Md/md-1" to h, "Md/md-2" to w, "Md/md-3" to h, "Md/md-3" to s, "Md/md-4" to w, "Md/md-4" to s, "Md/md-5" to h, "Md/md-5" to w) +
                // A child of note 1 by hand: right under it (`directed graph.md`: its direct parent).
                ("Md/md-6" to "Md/md-1"),
        )
        val tree = SearchDomain.categoryTreeOf(state, rows(state, SearchDomain.Kind.Md))
        assertEquals(
            """
            Health (3)
              Note 1 (associated with nothing)
                Note 6
              Sport (1)
                Note 3
              Work (1)
                Note 5
            Work (2)
              Sport (1)
                Note 4
              Note 2
            """.trimIndent(),
            drawn(state, tree).joinToString("\n"),
        )
        assertEquals(listOf("Health", "Work"), tree.roots.map { it.name })
        assertEquals(listOf("Md/md-1"), MdDomain.relations(state).getValue("md-6").parents.map { "Md/$it" })
        val sport = tree.rowsOf.values.flatten().filter { it.name == "Sport" }
        assertEquals(2, sport.map(SearchDomain::nodeKeyOf).toSet().size, "one category, two places")
        assertEquals(setOf(s), sport.map(SearchDomain::keyOf).toSet(), "each of them the category's own row")
        // Typed into: every row flat, none opening on its children.
        val flat = SearchDomain.categoryTreeOf(state, rows(state, SearchDomain.Kind.Md), flat = true)
        assertEquals(6, flat.roots.size)
        assertTrue(flat.rowsOf.values.all { it.isEmpty() })
    }

    /** Whatever the categories, put in each other in circles too: each element once in the DAG, in its categories, each row drawn under one key. */
    @Test
    fun every_element_stands_in_its_categories_and_no_two_rows_share_a_key() {
        val r = Random(3)
        repeat(400) { round ->
            val names = (0..4).map { "c$it" }
            val keys = names.map(::category)
            val of = (1..7).flatMap { md -> keys.filter { r.nextInt(3) == 0 }.map { "Md/md-$md" to it } } +
                keys.flatMap { c -> keys.filter { it != c && r.nextInt(7) == 0 }.map { c to it } }
            val state = account(7, names, of)
            for (kinds in listOf(arrayOf(SearchDomain.Kind.Md), arrayOf(SearchDomain.Kind.Category), arrayOf(SearchDomain.Kind.Md, SearchDomain.Kind.Category))) {
                val listed = rows(state, *kinds)
                val tree = SearchDomain.categoryTreeOf(state, listed)
                val above = ElementTree.categoriesAbove(state)
                val seen = HashSet<String>()
                val places = HashMap<String, MutableSet<String>>()
                val reached = HashMap<String, MutableSet<String>>()
                val open = HashSet<String>()
                val nodes = HashMap<String, Pair<String, MutableSet<String>>>()
                fun walk(row: SearchDomain.Result, path: List<String>, holder: String) {
                    val key = SearchDomain.keyOf(row)
                    seen += key
                    (row as? SearchDomain.ItemResult)?.node?.let { nodes.getOrPut(it) { key to HashSet() }.second += path }
                    if ((row as? SearchDomain.ItemResult)?.node == null) {
                        // (a node under several is reached by several ways: together they are its categories)
                        reached.getOrPut(key, ::HashSet) += path
                        places.getOrPut(key, ::HashSet) += holder
                    }
                    val node = SearchDomain.nodeKeyOf(row)
                    tree.rowsOf.getValue(node).forEach { walk(it, path + key, node) }
                }
                tree.roots.forEach { walk(it, emptyList(), "") }
                for ((key, categories) in reached) assertEquals(above(key) - key, categories.toSet(), "round $round $key")
                // `DAG.md`: every element, a category's row too: each of its places is under all it is in (but for what is in it, in a circle).
                for ((key, up) in nodes.values) assertEquals(emptySet(), above(key).filter { it != key && key !in above(it) }.toSet() - up, "round $round $key")
                assertEquals(emptySet(), listed.map(SearchDomain::keyOf).toSet() - seen, "round $round: a listed row is not drawn")
                assertTrue(places.values.all { it.size == 1 }, "round $round: an element in two nodes")
                assertEquals(tree.roots.size, tree.roots.map(SearchDomain::keyOf).toSet().size, "round $round")
                // The rows as the window draws them, everything opened: no two under one key.
                repeat(8) { shownRowOrder(state, tree.roots, open, typeRows = tree.rowsOf).forEach { shown -> open += shown.child?.rowKey ?: ("result/" + SearchDomain.keyOf(tree.roots[shown.index])) } }
                val drawn = shownRowOrder(state, tree.roots, open, typeRows = tree.rowsOf).mapNotNull { it.child?.rowKey }
                assertEquals(drawn.size, drawn.toSet().size, "round $round")
            }
        }
    }

    @Test
    fun the_configuration_is_kept_and_off_where_nothing_was_stored() {
        assertTrue(SearchDomain.Config.decode(SearchDomain.Config(categoryTree = true).encode())!!.categoryTree)
        assertFalse(SearchDomain.Config.decode("""{"kinds":["Md"]}""")!!.categoryTree)
        assertFalse(SearchDomain.Config().categoryTree)
    }

    /** `docs/general/window_row.md` § Caller and `DAG.md`: the order of the categories and where a row expands are the configuration's. */
    @Test
    fun the_order_and_the_pop_up_expansion_are_stored_and_absent_in_what_was_written_before() {
        val config = SearchDomain.Config(categoryOrder = listOf("Category/a", "Category/b"), expandInPopup = true)
        val back = SearchDomain.Config.decode(config.encode())!!
        assertEquals(config.categoryOrder to true, back.categoryOrder to back.expandInPopup)
        assertEquals(null, SearchDomain.Config.decode(config.copy(treeRoot = "Category/a").encode())!!.treeRoot, "a pop-up's own, never stored")
        val before = SearchDomain.Config.decode(config.encode().replace(Regex(""","(categoryOrder|expandInPopup)":(\[[^]]*]|true)"""), ""))!!
        assertEquals(emptyList<String>() to false, before.categoryOrder to before.expandInPopup)
    }

    /** User 2026-12-28: the Life context window's "Currently on" says where children are shown and that the tree is the DAG. */
    @Test
    fun life_context_says_how_its_rows_expand_and_what_its_tree_is() {
        val config = SearchDomain.lifeContextConfig()
        val on = SearchDomain.configurationTree(config).filterIsInstance<SearchDomain.ConfigurationCategory>().single { it.label == "Currently on" }
            .children.filterIsInstance<SearchDomain.ConfigurationLeaf>().map { it.setting.label }
        assertTrue(on.containsAll(listOf("Children under the row, shifted right", "Minimum-node category DAG")), on.toString())
        // In a pop-up instead, it no longer says "under them".
        val popup = SearchDomain.activeSettings(config.copy(expandInPopup = true))
        assertTrue(SearchDomain.Setting.ExpandInPopup in popup && SearchDomain.Setting.ShowExpandedChildren !in popup)
    }

    /** What the pop-up of a task's row lists: its children, whose own rows open the same way. */
    @Test
    fun a_row_expanded_in_a_pop_up_lists_what_is_under_it() {
        val config = SearchDomain.Config(expandInPopup = true, query = "x")
        val popup = SearchDomain.expandedPopupConfig(org.example.project.scheduler.state.SchedulerState.empty(), config, "Task/t", "Task/t", inTree = false)
        assertEquals(setOf("Task/t"), popup.filters.childrenOf)
        assertEquals("", popup.query)
        assertEquals(true, popup.expandInPopup)
        assertEquals("CategoryNode/c", SearchDomain.expandedPopupConfig(org.example.project.scheduler.state.SchedulerState.empty(), config, "Category/c", "CategoryNode/c", inTree = true).treeRoot)
        // `window_row.md` § Caller: "Currently on" says the rows are the children of the element according to the current DAG.
        val inDag = SearchDomain.expandedPopupConfig(org.example.project.scheduler.state.SchedulerState.empty(), config, "Category/c", "CategoryNode/c", inTree = true)
        assertTrue(SearchDomain.Setting.ChildrenInDag in SearchDomain.activeSettings(inDag))
        assertTrue(SearchDomain.Setting.ChildrenOf in SearchDomain.activeSettings(popup))
        assertFalse(SearchDomain.Setting.ChildrenInDag in SearchDomain.activeSettings(config))
    }
}
