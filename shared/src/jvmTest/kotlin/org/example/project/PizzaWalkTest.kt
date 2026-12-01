package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.ContextDomain
import org.example.project.scheduler.domain.ElementTree
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.domain.SearchDomain.Setting
import org.example.project.scheduler.model.AlarmEntry
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * User 2026-12-01, walked as a new user would (`docs/new-user-walks.md` § *Pizza*): *"Create a category 'pizza', associate
 * it to every context that matches this: the context is associated to window B, which opens from the down arrow of window
 * A, and A would show between 3 and 54 rows if it was open right now. Then, the second row of the list that has a 'pizza'
 * context as the down arrow must have a text on the left side saying 'hello world'."* And the model under it: a ▾ has a
 * context per list it opens from; a category sets search configurations in the contexts it is given ("check box list").
 */
class PizzaWalkTest {
    private val zone = TimeZone.UTC
    private val now = 0L

    private fun search(state: SchedulerState, config: SearchDomain.Config) =
        SearchDomain.results(state, config.searchedKinds, config.query, filters = config.filters, sorts = config.sorts, timeZone = zone, nowMillis = now)

    private fun ids(rows: List<SearchDomain.Result>) = rows.map { (it as SearchDomain.ItemResult).id }

    /** Five alarms: a Search window of the alarms lists 5 rows; one of the tasks and alarms more. */
    private val state = SchedulerState.empty().copy(alarms = (1..5).map { AlarmEntry(id = "a$it", label = "Alarm $it") })

    private fun run(state: SchedulerState, added: List<SearchDomain.Result>, command: SearchDomain.AddedCommand): SchedulerState =
        SearchDomain.addedIntents(state, added, command, now).fold(state) { s, intent -> SchedulerReducer.reduce(s, intent) }

    @Test
    fun each_list_has_its_own_down_arrow_context_opening_from_it() {
        val arrow = ContextDomain.arrowContextId(ContextDomain.SEARCH_WINDOW)
        assertEquals("arrow:search-window", arrow)
        assertEquals(ContextDomain.SEARCH_WINDOW, ContextDomain.openerOf(arrow))
        // The ▾ of the ▾ is a context of its own (window C of the user's words), the one of B's ▾.
        assertEquals("arrow:arrow:search-window", ContextDomain.arrowContextId(arrow))
        // Too deep, or in no context: the configurations tree's own.
        assertEquals(SearchDomain.CONFIGURATION_TREE_CONTEXT, ContextDomain.arrowContextId(null))
        assertEquals(SearchDomain.CONFIGURATION_TREE_CONTEXT, ContextDomain.arrowContextId("arrow:arrow:arrow:search-window"))
        // "Opens from" is the element tree's parent and child: Children of, Parents of read it.
        assertEquals(listOf(ContextDomain.keyOf(ContextDomain.SEARCH_WINDOW)), ElementTree.parentsOf(state, ContextDomain.keyOf(arrow)))
        assertTrue(ContextDomain.keyOf(arrow) in ElementTree.childrenOf(state, ContextDomain.keyOf(ContextDomain.SEARCH_WINDOW)))
        assertEquals(setOf(ContextDomain.keyOf(ContextDomain.SEARCH_WINDOW)), ElementTree.parentIndex(state)[ContextDomain.keyOf(arrow)])
        // A ▾ opens with the configurations tree's default, in its own context.
        val opened = SearchDomain.arrowSearchOf(ContextDomain.SEARCH_WINDOW)
        assertEquals(arrow, opened.context)
        assertEquals(SearchDomain.CONFIGURATION_SEARCH.copy(context = arrow), ContextDomain.configOf(state, arrow))
    }

    @Test
    fun a_down_arrow_context_inherits_the_configurations_tree_as_the_account_has_it() {
        val tree = SearchDomain.CONFIGURATION_TREE_CONTEXT
        val changed = ContextDomain.written(emptyList(), tree, ContextDomain.configOf(emptyList(), tree).copy(separators = true))
        assertTrue(ContextDomain.configOf(changed, "arrow:search-window").separators)
        // Its own change is kept over it.
        val own = ContextDomain.written(changed, "arrow:search-window", ContextDomain.configOf(changed, "arrow:search-window").copy(dropButtons = true))
        assertTrue(ContextDomain.configOf(own, "arrow:search-window").let { it.separators && it.dropButtons })
        assertTrue(!ContextDomain.configOf(own, "arrow:history").dropButtons)
    }

    /** Step 1: the ▾ contexts of the lists that show 3 to 54 rows now, found by "Rows it lists" of the list it opens from. */
    @Test
    fun step_1_the_down_arrows_of_the_lists_holding_3_to_54_rows() {
        val config = SearchDomain.Config(
            kinds = setOf(Kind.Context),
            filters = SearchDomain.Filters(rowsListedFrom = 3, rowsListedUntil = 54, rowsListedOf = SearchDomain.ROWS_LISTED_OPENER),
        )
        val found = ids(search(state, config))
        val expected = ContextDomain.CONTEXTS.map { it.id }.filter { id ->
            val opener = ContextDomain.openerOf(id) ?: return@filter false
            SearchDomain.contextRows(state, opener, now, zone).size in 3..54
        }
        assertEquals(expected.toSet(), found.toSet())
        assertTrue(found.isNotEmpty())
        assertTrue(found.all { it.startsWith(ContextDomain.ARROW_PREFIX) }, "only a ▾ has a list it opens from")
        // The Alarms window lists the five alarms (and its creation rows): its ▾ is among them.
        assertTrue(SearchDomain.contextRows(state, SearchDomain.ALARMS_CONTEXT, now, zone).size in 5..54)
        assertTrue("arrow:" + SearchDomain.ALARMS_CONTEXT in found)
        // Of the context itself: its own list counted.
        val itself = ids(search(state, config.copy(filters = config.filters.copy(rowsListedOf = SearchDomain.ROWS_LISTED_ITSELF))))
        assertTrue(SearchDomain.ALARMS_CONTEXT in itself)
    }

    /** Step 1, then: Ctrl+A, actions › Categories, parents & notes › Add a category › create "pizza". */
    @Test
    fun step_1_creates_pizza_and_gives_it_to_them() {
        val config = SearchDomain.Config(
            kinds = setOf(Kind.Context),
            filters = SearchDomain.Filters(rowsListedFrom = 3, rowsListedUntil = 54, rowsListedOf = SearchDomain.ROWS_LISTED_OPENER),
        )
        val bs = search(state, config)
        val after = run(state, bs, SearchDomain.AddedCommand.NewCategory("pizza"))
        val pizza = after.categories.single { it.title == "pizza" }
        val given = ElementTree.childrenOf(after, ElementTree.categoryKey(pizza.id))
        assertEquals(bs.map(SearchDomain::keyOf).toSet(), given.toSet())
        // "Children of › pizza": the same contexts, listed.
        val children = search(after, SearchDomain.Config(kinds = setOf(Kind.Context), filters = SearchDomain.Filters(childrenOf = setOf(ElementTree.categoryKey(pizza.id)))))
        assertEquals(bs.map(SearchDomain::keyOf).toSet(), children.map(SearchDomain::keyOf).toSet())
        // A second "create pizza" gives the one there is, never a second one.
        val again = run(after, search(after, SearchDomain.Config(kinds = setOf(Kind.Context))).take(1), SearchDomain.AddedCommand.NewCategory("Pizza"))
        assertEquals(1, again.categories.count { it.title.equals("pizza", ignoreCase = true) })
    }

    /** Step 2: the lists whose ▾ is a pizza context ("Its ▾ has the category"), row 2 given "hello world". */
    @Test
    fun step_2_hello_world_at_the_left_of_the_second_row() {
        val bs = search(state, SearchDomain.Config(
            kinds = setOf(Kind.Context),
            filters = SearchDomain.Filters(rowsListedFrom = 3, rowsListedUntil = 54, rowsListedOf = SearchDomain.ROWS_LISTED_OPENER),
        ))
        val after = run(state, bs, SearchDomain.AddedCommand.NewCategory("pizza"))
        val pizza = ElementTree.categoryKey(after.categories.single { it.title == "pizza" }.id)
        val aConfig = SearchDomain.Config(kinds = setOf(Kind.Context), filters = SearchDomain.Filters(arrowCategories = setOf(pizza)))
        val As = ids(search(after, aConfig))
        assertEquals(ids(bs).mapNotNull(ContextDomain::openerOf).toSet(), As.toSet())
        // Ctrl+A, actions › "Their search configurations" › Display › Text at the left of a row: 2, "hello world".
        val shown = ContextDomain.configOf(ContextDomain.effectiveDefaults(after), As.first())
        val next = shown.copy(rowText = SearchDomain.RowText(2, "hello world"))
        val defaults = As.fold(after.contextDefaults) { acc, id -> ContextDomain.written(acc, id, ContextDomain.withChange(ContextDomain.configOf(acc, id), shown, next)) }
        val written = after.copy(contextDefaults = defaults)
        for (id in As) assertEquals(SearchDomain.RowText(2, "hello world"), ContextDomain.configOf(written, id).rowText, id)
        // Nothing else of theirs moved; no other context has it.
        assertEquals(ContextDomain.configOf(after, SearchDomain.ALARMS_CONTEXT).copy(rowText = SearchDomain.RowText(2, "hello world")), ContextDomain.configOf(written, SearchDomain.ALARMS_CONTEXT))
        assertNull(ContextDomain.configOf(written, SearchDomain.HISTORY_CONTEXT).rowText.takeIf { SearchDomain.HISTORY_CONTEXT !in As })
        // It is on there: "Currently on" says it.
        assertTrue(Setting.RowText in SearchDomain.activeSettings(ContextDomain.configOf(written, As.first())))
    }

    @Test
    fun the_new_configurations_are_stored_and_an_older_shape_reads_as_none() {
        val config = SearchDomain.Config(
            kinds = setOf(Kind.Context),
            filters = SearchDomain.Filters(rowsListedFrom = 3, rowsListedUntil = 54, rowsListedOf = SearchDomain.ROWS_LISTED_OPENER, arrowCategories = setOf("Category/x")),
            rowText = SearchDomain.RowText(2, "hello world"),
        )
        assertEquals(config, SearchDomain.Config.decode(config.encode()))
        val old = SearchDomain.Config.decode(SearchDomain.Config(kinds = setOf(Kind.Context)).encode())!!
        assertEquals(null to null, old.filters.rowsListedFrom to old.filters.rowsListedUntil)
        assertEquals(SearchDomain.ROWS_LISTED_ITSELF, old.filters.rowsListedOf)
        assertTrue(old.filters.arrowCategories.isEmpty())
        assertNull(old.rowText)
        // A text with no place, or a place under 1, is none.
        val noPlace = SearchDomain.Config.decode(config.encode().replace(Regex(""""rowTextAt":\d+,?"""), ""))!!
        assertNull(noPlace.rowText)
    }

    /** "By default, there is a category called something like check box list … right-click checks it alone." */
    @Test
    fun the_check_box_list_category_turns_right_click_checks_alone_on_in_its_contexts() {
        val seeded = ContextDomain.withAppCategories(state)
        val category = seeded.categories.single { it.id.value == ContextDomain.CHECK_BOX_LIST_CATEGORY }
        assertEquals("check box list", category.title)
        val types = "drop-down:" + Setting.Types.name
        assertTrue(ContextDomain.keyOf(types) in ElementTree.childrenOf(seeded, ElementTree.categoryKey(category.id)))
        assertTrue(ContextDomain.configOf(seeded, types).rightClickChecksAlone)
        assertTrue(SearchDomain.activeSettings(ContextDomain.configOf(seeded, types)).contains(Setting.RightClickChecksAlone))
        // A drop-down it is not given stays off; "State in each context" reads it on where the category is given.
        assertTrue(!ContextDomain.configOf(seeded, "drop-down:AlertSoundDropdown").rightClickChecksAlone)
        val on = ContextDomain.groups(ContextDomain.effectiveDefaults(seeded), Setting.RightClickChecksAlone).filter { it.on }.flatMap { it.contexts }.map { it.id }
        assertTrue(types in on)
        // Put in once: a second load changes nothing; the user's deletion is kept.
        assertTrue(ContextDomain.withAppCategories(seeded) === seeded)
        val deleted = seeded.copy(categories = seeded.categories.filterNot { it.id == category.id })
        assertTrue(ContextDomain.withAppCategories(deleted) === deleted)
        // The user's own change of a context stands over what the category sets.
        val own = seeded.copy(contextDefaults = ContextDomain.written(seeded.contextDefaults, types, ContextDomain.configOf(seeded.contextDefaults, types)))
        assertTrue(ContextDomain.configOf(own, types).rightClickChecksAlone)
        // Taken off the context, the category sets nothing there.
        val unlinked = seeded.copy(elementLinks = seeded.elementLinks.filterNot { it.child == ContextDomain.keyOf(types) })
        assertTrue(!ContextDomain.configOf(unlinked, types).rightClickChecksAlone)
    }

    @Test
    fun a_category_of_the_user_sets_what_it_holds_in_its_contexts() {
        val after = run(state, search(state, SearchDomain.Config(kinds = setOf(Kind.Context), query = "History window")).take(1), SearchDomain.AddedCommand.NewCategory("pizza"))
        val pizza = after.categories.single { it.title == "pizza" }
        val context = ElementTree.childrenOf(after, ElementTree.categoryKey(pizza.id)).single().substringAfter('/')
        val set = after.copy(contextDefaults = ContextDomain.withCategorySettings(after.contextDefaults, pizza.id.value, SearchDomain.Config(separators = true)))
        assertTrue(ContextDomain.configOf(set, context).separators)
        assertNotNull(ContextDomain.categorySettingsOf(set.contextDefaults, pizza.id.value))
    }

    @Test
    fun the_arrow_finds_the_new_configurations_by_the_words_of_the_request() {
        val tree = SearchDomain.configurationTree(SearchDomain.Config(kinds = Kind.entries.toSet()))
        val rows = SearchDomain.ConfigurationTreeRows(tree)
        fun typed(q: String) = SearchDomain.shownConfigurationNodes(SchedulerState.empty(), tree, root = true, rows, SearchDomain.CONFIGURATION_SEARCH.copy(query = q))
            .filterIsInstance<SearchDomain.ConfigurationLeaf>().map { it.setting }.toSet()
        assertTrue(Setting.RowsListed in typed("rows"), typed("rows").toString())
        assertTrue(Setting.RowsListed in typed("down arrow"), typed("down arrow").toString())
        assertTrue(Setting.ArrowCategory in typed("down arrow category"), typed("down arrow category").toString())
        assertTrue(Setting.RowText in typed("text left"), typed("text left").toString())
    }
}
