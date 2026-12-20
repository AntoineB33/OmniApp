package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.ContextDefault
import org.example.project.scheduler.domain.ContextDomain
import org.example.project.scheduler.domain.ElementTree
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.ConfigurationCategory
import org.example.project.scheduler.domain.SearchDomain.ConfigurationLeaf
import org.example.project.scheduler.domain.SearchDomain.Setting
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerState

/**
 * User 2026-12-18 (docs/general/window_row.md: *"the state of the search configuration rows defines the search configuration of A"*,
 * *"The caller defines the search configuration of the window it summons. The user can change it."*, *"the user can get
 * any row they want, displayed the way they want"*):
 *
 * 1. the ▾'s rows are its own configuration's answer — "Children of" the tree's root, said in its own ▾'s "Currently on";
 * 2. a category's arrow opens its pop-up on "Children of" that category: the caller sets it, the user changes it;
 * 3. the tree is the user's to reshape: a configuration taken off a category, put under another, through the parents any
 *    element is given ([ElementTree.parentIntents]).
 */
class ConfigurationTreeIsConfigurationTest {
    private val arrow = SearchDomain.CONFIGURATION_SEARCH

    private fun nodeIds(nodes: List<SearchDomain.ConfigurationNode>) = nodes.map(SearchDomain::configurationRowId)

    @Test
    fun the_arrow_lists_the_children_of_the_root_and_says_so() {
        assertEquals(setOf(SearchDomain.CONFIGURATION_ROOT_KEY), arrow.filters.childrenOf)
        // Said in the "Currently on" of the ▾'s own ▾ (SS): a configuration of it like any.
        val ss = SearchDomain.configurationTree(arrow, arrow)
        val on = ss.filterIsInstance<ConfigurationCategory>().single { it.id == SearchDomain.ON_NODE }
        assertTrue(on.children.any { (it as ConfigurationLeaf).setting == Setting.ChildrenOf }, on.children.map { it.label }.toString())
        // What it lists: the root's categories, as the tree lays them.
        val tree = SearchDomain.configurationTree(SearchDomain.Config())
        val shown = SearchDomain.shownConfigurationNodes(SchedulerState.empty(), SearchDomain.ConfigurationTreeRows(tree), arrow)
        assertEquals(nodeIds(tree.filterNot(SearchDomain::isFlatEntry)), nodeIds(shown))
    }

    @Test
    fun a_category_arrow_opens_on_the_children_of_its_category_which_the_user_can_change() {
        val tree = SearchDomain.configurationTree(SearchDomain.Config())
        val rows = SearchDomain.ConfigurationTreeRows(tree)
        for (category in tree.filterIsInstance<ConfigurationCategory>().filterNot(SearchDomain::isFlatEntry)) {
            val key = SearchDomain.keyOf(SearchDomain.configurationElementOf(category))
            val popup = SearchDomain.underTreeNode(arrow, key)
            assertTrue(Setting.ChildrenOf in SearchDomain.activeSettings(popup), "its ▾ says it")
            val shown = SearchDomain.shownConfigurationNodes(SchedulerState.empty(), rows, popup)
            assertEquals(nodeIds(category.children), nodeIds(shown), category.label)
        }
        // The user clears it: no category narrows the list any more — the whole tree, every configuration in it.
        val cleared = arrow.copy(filters = arrow.filters.copy(childrenOf = emptySet()))
        val all = SearchDomain.shownConfigurationNodes(SchedulerState.empty(), rows, cleared)
        assertTrue(Setting.entries.all { s -> all.any { it is ConfigurationLeaf && it.setting == s } })
    }

    /** [state] with [intents] applied as the reducer applies these two ([SchedulerIntent.SetContextDefaults], [SchedulerIntent.SetElementLinks]). */
    private fun applied(state: SchedulerState, intents: List<SchedulerIntent>): SchedulerState =
        intents.fold(state) { s, intent ->
            when (intent) {
                is SchedulerIntent.SetContextDefaults -> s.copy(contextDefaults = intent.entries)
                is SchedulerIntent.SetElementLinks -> s.copy(elementLinks = intent.entries)
                else -> error("unexpected $intent")
            }
        }

    private fun categoryHolding(tree: List<SearchDomain.ConfigurationNode>, id: String): ConfigurationCategory? {
        for (node in tree.filterIsInstance<ConfigurationCategory>().filterNot(SearchDomain::isFlatEntry)) {
            if (node.id == id) return node
            categoryHolding(node.children, id)?.let { return it }
        }
        return null
    }

    @Test
    fun the_user_moves_a_configuration_to_another_category() {
        val empty = SchedulerState.empty()
        val matchCase = SearchDomain.configurationKey(Setting.MatchCase)
        val from = ElementTree.parentsOf(empty, matchCase).first()
        // A top category it does not stand in, at any depth.
        val to = SearchDomain.layoutChildKeys(SearchDomain.CONFIGURATION_ROOT_KEY)!!.first { matchCase !in ElementTree.descendantsOf(empty, it) }
        assertTrue(ElementTree.canUnlink(empty, from, matchCase), "the code's child can be taken off")
        assertTrue(ElementTree.canLink(empty, to, matchCase))
        val off = applied(empty, ElementTree.parentIntents(empty, listOf(matchCase), from, on = false))
        val moved = applied(off, ElementTree.parentIntents(off, listOf(matchCase), to, on = true))
        // The account says it — one row of what was taken off, one link — and every reading of the tree follows.
        assertEquals(listOf(to), ElementTree.parentsOf(moved, matchCase).filter { it == to || it == from })
        assertTrue(matchCase in ElementTree.childrenOf(moved, to) && matchCase !in ElementTree.childrenOf(moved, from))
        val tree = SearchDomain.configurationTree(SearchDomain.Config(), shape = SearchDomain.configurationShapeOf(moved))
        val idOf = { key: String -> key.substringAfter(SearchDomain.CONFIGURATION_NODE_PREFIX) }
        assertTrue(categoryHolding(tree, idOf(to))!!.children.any { it is ConfigurationLeaf && it.setting == Setting.MatchCase })
        assertFalse(categoryHolding(tree, idOf(from))!!.children.any { it is ConfigurationLeaf && it.setting == Setting.MatchCase })
        // Where it stands away from its place ("Currently on"), it says its new way.
        if ((ElementTree.parentsOf(moved, matchCase) - to).isEmpty()) {
            val on = SearchDomain.configurationTree(
                SearchDomain.Config(filters = SearchDomain.Filters(matchCase = true)), shape = SearchDomain.configurationShapeOf(moved),
            ).filterIsInstance<ConfigurationCategory>().single { it.id == SearchDomain.ON_NODE }
            val leaf = on.children.filterIsInstance<ConfigurationLeaf>().single { it.setting == Setting.MatchCase }
            assertEquals(listOf(categoryHolding(tree, idOf(to))!!.label), leaf.path)
        }
        // ...and the pop-up of the category it left lists it no more.
        val rows = SearchDomain.ConfigurationTreeRows(tree)
        val popup = SearchDomain.shownConfigurationNodes(moved, rows, SearchDomain.underTreeNode(arrow, from))
        assertFalse(popup.any { it is ConfigurationLeaf && it.setting == Setting.MatchCase })
        // Put back: the row of what was taken off goes.
        val back = applied(moved, ElementTree.parentIntents(moved, listOf(matchCase), from, on = true))
        assertTrue(back.contextDefaults.none { it.id == SearchDomain.UNLINKED_CONFIGURATIONS_ROW })
        assertTrue(matchCase in ElementTree.childrenOf(back, from))
    }

    @Test
    fun what_a_window_computes_is_not_reshaped() {
        val empty = SchedulerState.empty()
        val currentlyOn = SearchDomain.configurationNodeKey(SearchDomain.ON_NODE)
        assertFalse(ElementTree.canLink(empty, currentlyOn, SearchDomain.configurationKey(Setting.MatchCase)))
        // Nor a configuration under a configuration.
        assertFalse(ElementTree.canLink(empty, SearchDomain.configurationKey(Setting.Types), SearchDomain.configurationKey(Setting.MatchCase)))
    }

    /** Persisted-DB compatibility: a ▾ window and a ▾ context default stored before "Children of" was theirs. */
    @Test
    fun a_stored_arrow_configuration_of_before_takes_the_children_of_its_caller() {
        val older = SearchDomain.Config(kinds = setOf(SearchDomain.Kind.SearchConfiguration), query = "sort").encode()
        val registry = org.example.project.ui.ArrowSearches(read = { mapOf("▾" to older, "▾/node:find" to older) }, write = { _, _ -> })
        assertEquals(setOf(SearchDomain.CONFIGURATION_ROOT_KEY), registry.of("Search", "▾").filters.childrenOf)
        val find = SearchDomain.configurationNodeKey("find")
        assertEquals(setOf(find), registry.of("Search", "▾/node:find", SearchDomain.underTreeNode(arrow, find)).filters.childrenOf)
        assertEquals("sort", registry.of("Search", "▾").query, "the rest as stored")
        // One the user cleared stays cleared.
        val cleared = SearchDomain.Config(
            kinds = setOf(SearchDomain.Kind.SearchConfiguration), settingsChangedAt = mapOf(Setting.ChildrenOf to 5L),
        ).encode()
        val kept = org.example.project.ui.ArrowSearches(read = { mapOf("▾" to cleared) }, write = { _, _ -> })
        assertEquals(emptySet(), kept.of("Search", "▾").filters.childrenOf)
        // A ▾ context's default the account saved before.
        val row = ContextDefault(SearchDomain.CONFIGURATION_TREE_CONTEXT, SearchDomain.Config(query = "x").encode())
        assertEquals(setOf(SearchDomain.CONFIGURATION_ROOT_KEY), ContextDomain.configOf(listOf(row), SearchDomain.CONFIGURATION_TREE_CONTEXT).filters.childrenOf)
    }
}
