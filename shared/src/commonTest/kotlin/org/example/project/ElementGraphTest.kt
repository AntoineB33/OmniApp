package org.example.project

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.ElementCategories
import org.example.project.scheduler.domain.ElementGraph
import org.example.project.scheduler.domain.ElementLink
import org.example.project.scheduler.domain.ElementTree
import org.example.project.scheduler.domain.GraphRule
import org.example.project.scheduler.domain.MdElement
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.WellKnownIds
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.state.projectSearchSubtree
import org.example.project.ui.elementChildRows

/** `docs/general/directed graph.md`: *"The children and parents of an element are given by this graph"*, whatever arrow shows them. */
class ElementGraphTest {
    private fun SchedulerState.then(vararg intents: SchedulerIntent) = intents.fold(this) { s, i -> SchedulerReducer.reduce(s, i) }
    private fun SchedulerState.id(title: String) = tasks.values.first { it.title == title }.id
    private fun SchedulerState.key(title: String) = SearchDomain.taskKey(id(title))
    private fun SchedulerState.categories(title: String, vararg of: String) = then(SchedulerIntent.SetElementCategories(key(title), of.map { key(it) }))
    private fun SchedulerState.subList(vararg of: String) = then(SchedulerIntent.SetCategorySubList(listOf(key(of.first())), of.map { key(it) }))
    private fun SchedulerState.node(title: String, of: String) = then(SchedulerIntent.SetSubListNodes(listId(title), listOf(key(of))))
    private fun SchedulerState.pin(title: String, share: Double) = then(SchedulerIntent.SetRelativePriority(id(title), id("main"), share))
    private fun SchedulerState.listId(title: String) = ElementCategories.subListIndex(this).getValue(key(title))
    private fun SchedulerState.titleOf(cell: CellId) = cells[cell]?.taskId?.let { tasks[it]?.title }.orEmpty()

    private fun created(vararg titles: String): SchedulerState {
        val s = SchedulerState.empty().then(*(listOf("main") + titles).map { SchedulerIntent.CreateTask(it) }.toTypedArray())
        return s.then(SchedulerIntent.SetPriorityWeight(s.cells.values.first { it.taskId == s.id("main") }.id, 0, 1.0))
    }

    /** The document's own example, D and E under the others. */
    private fun example() = created("A", "B", "C", "D", "E", "F").categories("F", "A", "D").subList("A", "B", "C").subList("E", "D")
        .node("A", "main").node("E", "main").pin("A", 0.4).pin("B", 0.3).pin("C", 0.3).pin("D", 0.5).pin("F", 0.1)
        .let { it.then(SchedulerIntent.SetGraphRules(it.listId("A"), GraphRule.Kind.MidNode, listOf(it.key("D"), it.key("E")))) }

    private fun lines(depth: Int, name: String, under: List<String>) = listOf("  ".repeat(depth) + name) + under

    /** The task tree with every row open. */
    private fun tree(s: SchedulerState): String {
        val open = s.copy(expanded = s.cells.keys)
        return SchedulerDomain.visibleRows(open).filter { s.titleOf(it.occurrence.cellId).isNotEmpty() && it.depth > 0 }.joinToString("\n") { "  ".repeat(it.depth - 1) + s.titleOf(it.occurrence.cellId) }
    }

    /** What stands under [key]'s row, every arrow of it opened in place. */
    private fun rows(s: SchedulerState, key: String, above: List<String> = emptyList(), node: String = key, depth: Int = 0): List<String> =
        elementChildRows(s, node, "", LinkedHashSet(above + key), emptyList(), emptyList(), org.example.project.claudelogs.ClaudeLogCatalog.EMPTY)
            .flatMap { lines(depth, it.row!!.name, rows(s, it.key, above + key, it.node, depth + 1)) }

    /** The same through the pop-up windows, each opened from the one before. */
    private fun popups(s: SchedulerState, key: String, from: SearchDomain.Config = SearchDomain.Config(expandInPopup = true), node: String = key, depth: Int = 0): List<String> {
        val config = SearchDomain.expandedPopupConfig(s, from, key, node, inTree = false)
        val listed = SearchDomain.results(s, config.kinds, "", filters = config.filters).filter { it.kind != SearchDomain.Kind.Creation }
        val shown = config.treeRoot?.let { SearchDomain.underTreeRoot(s, null, listed, it, typed = false) } ?: listed
        return shown.flatMap { lines(depth, it.name, popups(s, SearchDomain.keyOf(it), config, SearchDomain.nodeKeyOf(it), depth + 1)) }
    }

    @Test
    fun every_arrow_opens_on_the_document_s_example() {
        val s = example()
        val under = "A\n  D\n    F\n  E\nB\n  D\n  E\nC\n  D\n  E"
        assertEquals("main\n" + under.prependIndent("  "), tree(s))
        assertEquals(under, rows(s, s.key("main")).joinToString("\n"))
        assertEquals(under, popups(s, s.key("main")).joinToString("\n"))
        // A task's row in a Search window: its own sub-tree, whose first rows hang under what the list does not say.
        fun subTree(title: String): List<String> = s.projectSearchSubtree(s.tasks.getValue(s.id(title)).childListId!!).let { p ->
            SchedulerDomain.visibleRows(p.copy(expanded = p.cells.keys)).map { "  ".repeat(it.depth) + s.titleOf(it.occurrence.cellId) }.filter { it.isNotBlank() }
        }
        assertEquals(listOf("D", "  F", "E"), subTree("A"))
        assertEquals(listOf("D", "E"), subTree("B"), "F needs A above it")
        assertEquals(listOf("F"), subTree("D"))
    }

    @Test
    fun a_note_is_under_its_categories_at_their_lowest() {
        val s = SchedulerState.empty().copy(mdElements = listOf("Health", "Sleep", "Nap", "Alone").map { MdElement(it, "# $it") })
            .then(SchedulerIntent.SetElementCategories("Md/Sleep", listOf("Md/Health")), SchedulerIntent.SetElementCategories("Md/Nap", listOf("Md/Health", "Md/Sleep")))
        assertEquals(listOf("Sleep", "  Nap"), rows(s, "Md/Health"))
        assertEquals(listOf("Sleep", "  Nap"), popups(s, "Md/Health"))
        assertEquals(emptyList(), rows(s, "Md/Alone"))
        // Its cross takes the category off.
        val out = assertNotNull(ElementGraph.takenOut(s, "Md/Sleep", "Md/Nap")).fold(s) { acc, i -> SchedulerReducer.reduce(acc, i) }
        assertEquals(listOf("Md/Health"), ElementCategories.of(out, "Md/Nap"))
    }

    @Test
    fun what_is_no_task_stands_under_a_task_too() {
        val s = created("A").let { it.copy(mdElements = listOf(MdElement("note", "# Note"), MdElement("linked", "# Linked")), elementLinks = listOf(ElementLink(ElementTree.linkId(it.key("A"), "Md/linked"), it.key("A"), "Md/linked"))) }
            .let { it.then(SchedulerIntent.SetElementCategories("Md/note", listOf(it.key("A")))) }
        assertEquals(listOf("Md/linked", "Md/note"), ElementGraph.othersUnder(s, s.key("A")))
        assertEquals(setOf("Linked", "Note"), rows(s, s.key("A")).toSet())
        assertEquals(setOf("Linked", "Note"), popups(s, s.key("A")).toSet())
    }

    @Test
    fun an_account_whose_tasks_are_only_in_its_trees_is_drawn_as_it_was() {
        var s = created("P", "Q", "X", "Y")
        for ((child, parent) in listOf("P" to "main", "Q" to "main", "X" to "P", "Y" to "P", "X" to "Q")) s = s.then(SchedulerIntent.AddTaskPath(s.id(child), s.id(parent)))
        for (list in s.lists.values) assertSame(list.cellIds, ElementGraph.drawnCells(s, list.id, listOf(WellKnownIds.ROOT_CELL)))
        assertEquals(listOf("P", "  X", "  Y", "Q", "  X"), rows(s, s.key("main")))
        assertEquals(rows(s, s.key("main")), popups(s, s.key("main")))
    }

    @Test
    fun a_row_the_graph_puts_there_is_taken_out_by_what_put_it_there() {
        val s = example()
        fun under(title: String) = s.cells.values.first { it.taskId == s.id(title) }.id
        val gone = s.then(SchedulerIntent.EmptyCells(setOf(under("F")), under("D")))
        assertEquals(listOf(s.key("A")), ElementCategories.of(gone, s.key("F")))
        assertEquals(s.cells, gone.cells, "its own row stays")
        assertEquals(s.elementCategories.toSet(), gone.then(SchedulerIntent.Undo).elementCategories.toSet())
        val selected = s.copy(selection = org.example.project.scheduler.state.SchedulerSelection(main = under("F"), renderVia = under("D")))
        assertEquals(gone.elementCategories, selected.then(SchedulerIntent.EmptySelectedCells).elementCategories)
        // In a task's row of a Search window too.
        val inRow = s.then(SchedulerIntent.InSearchSubtree(SchedulerIntent.EmptyCells(setOf(under("F")), under("D")), s.tasks.getValue(s.id("A")).childListId!!, readOnly = false))
        assertEquals(gone.elementCategories, inRow.elementCategories)
        assertEquals(s.elementCategories.toSet(), inRow.then(SchedulerIntent.Undo).elementCategories.toSet())
        // By a sub-list: not one row's to undo.
        val refused = s.then(SchedulerIntent.EmptyCells(setOf(under("D")), under("B")))
        assertNotNull(refused.editRefusal)
        assertEquals(s.cells to s.elementCategories, refused.cells to refused.elementCategories)
    }

    /** Whatever the account: the tree, the rows opened in place and the pop-ups say the same, and no task of a tree is lost. */
    @Test
    fun the_arrows_agree_whatever_the_account() {
        for (seed in 0 until 150) {
            val random = Random(seed)
            val names = (1..7).map { "t$it" }
            var s = created(*names.toTypedArray())
            for (name in names) {
                val over = listOf("main") + names.takeWhile { it != name }
                if (random.nextInt(3) == 0) s = s.then(SchedulerIntent.AddTaskPath(s.id(name), s.id(over.random(random))))
                else s = s.categories(name, *over.shuffled(random).take(1 + random.nextInt(2)).toTypedArray())
            }
            if (random.nextBoolean()) s = s.subList(*names.shuffled(random).take(2 + random.nextInt(2)).toTypedArray())
            val from = s.key("main")
            val inPlace = rows(s, from)
            assertEquals(inPlace, popups(s, from), "seed $seed")
            val main = s.cells.values.first { it.taskId == s.id("main") }.id
            val drawn = SchedulerDomain.visibleRows(s.copy(expanded = s.cells.keys)).filter { main in it.path && it.occurrence.cellId != main && s.titleOf(it.occurrence.cellId).isNotEmpty() }
                .map { "  ".repeat(it.depth - 2) + s.titleOf(it.occurrence.cellId) }
            assertEquals(inPlace, drawn, "seed $seed")
            val everywhere = tree(s).lines().map { it.trim() }.toSet()
            assertTrue(everywhere.containsAll(names), "seed $seed: ${names - everywhere} nowhere in\n${tree(s)}")
        }
    }
}
