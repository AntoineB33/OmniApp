package org.example.project

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.ElementCategories
import org.example.project.scheduler.domain.ElementTree
import org.example.project.scheduler.domain.GraphFormula
import org.example.project.scheduler.domain.GraphFormula.Where
import org.example.project.scheduler.domain.GraphFormulaText
import org.example.project.scheduler.domain.GraphFormulas
import org.example.project.scheduler.domain.GraphRule
import org.example.project.scheduler.domain.MdElement
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.TaskDag
import org.example.project.scheduler.domain.TaskLanes
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/** `docs/general/directed graph.md` § *Definition*: *"Any element can have formulas to define how to be placed in the graph."* */
class GraphFormulasTest {
    private fun SchedulerState.then(vararg intents: SchedulerIntent) = intents.fold(this) { s, i -> SchedulerReducer.reduce(s, i) }
    private fun SchedulerState.id(title: String): TaskId = tasks.values.first { it.title == title }.id
    private fun SchedulerState.key(title: String) = SearchDomain.taskKey(id(title))
    private fun SchedulerState.of(title: String) = SchedulerDomain.absoluteTaskPriorities(this)[id(title)] ?: 0.0
    private fun SchedulerState.under(parent: String, vararg kids: String) = kids.fold(this) { s, k -> s.then(SchedulerIntent.AddTaskPath(s.id(k), s.id(parent))) }
    private fun SchedulerState.read(text: String): GraphFormula = GraphFormulas.Names(this).read(text).let { assertNotNull(it.formula, it.error) }
    private fun SchedulerState.write(key: String, text: String) = then(SchedulerIntent.SetElementFormula(key, GraphFormulaText.encode(read(text))))
    private fun SchedulerState.formula(title: String, text: String) = write(key(title), text)
    private fun SchedulerState.accepted(title: String, text: String) = formula(title, text).also { assertNull(it.editRefusal, "$title: $text: ${it.editRefusal}") }
    private fun SchedulerState.text(title: String) = GraphFormulas.Names(this).write(GraphFormulas.of(this, key(title)))
    private fun SchedulerState.places(title: String) = GraphFormulas.graphOf(this)?.placesOf(key(title)).orEmpty().map { tasks.getValue(TaskId(it.substringAfter('/'))).title }.toSet()
    private fun error(text: String) = assertNotNull(GraphFormulaText.read(text) { Result.success(it) }.error, text)

    private fun created(vararg titles: String): SchedulerState {
        val s = SchedulerState.empty().then(*(listOf("main") + titles).map { SchedulerIntent.CreateTask(it) }.toTypedArray())
        return s.then(SchedulerIntent.SetPriorityWeight(s.cells.values.first { it.taskId == s.id("main") }.id, 0, 1.0))
    }

    // ----- The text -----------------------------------------------------------------------------------

    @Test
    fun it_reads_as_the_document_says_it() {
        fun has(where: Where, key: String) = GraphFormula.Has(where, key)
        fun read(text: String) = assertNotNull(GraphFormulaText.decode(text), text)
        // "no > and/& > or", and each name is of the last place said.
        assertEquals(
            GraphFormula.Or(listOf(has(Where.Ascendant, "A"), GraphFormula.And(listOf(has(Where.Ascendant, "B"), GraphFormula.Not(has(Where.Ascendant, "C")))))),
            read("ascendants A or B & no C"),
        )
        val document = read("(its descendants must have (A and B and C and not D) or E) and its ascendants must have F")
        assertEquals(
            GraphFormula.And(listOf(
                GraphFormula.Or(listOf(GraphFormula.And(listOf("A", "B", "C").map { has(Where.Descendant, it) } + GraphFormula.Not(has(Where.Descendant, "D"))), has(Where.Descendant, "E"))),
                has(Where.Ascendant, "F"),
            )),
            document,
        )
        // A "no" before parentheses is a "no" on each thing in them.
        assertEquals(read("no ascendants A and no ascendants B"), read("no ascendants (A or B)"))
        assertEquals(GraphFormula.NOTHING, read("  "))
        assertEquals("direct parent (\"P\" or \"Q\") and no ascendants (\"E\" or \"G\")", GraphFormulaText.encode(read("direct parent (P or Q) and no ascendants E and no G")))
    }

    @Test
    fun what_cannot_be_read_says_why() {
        assertTrue("where" in error("A and B"))
        for (wrong in listOf("ascendants (A or B", "ascendants A)", "ascendants A B", "ascendants A and", "or ascendants A", "ascendants \"A", "direct A", "siblings only (A or B)", "ascendants any A")) error(wrong)
    }

    @Test
    fun any_formula_written_is_read_back_the_same() {
        val r = Random(7)
        fun make(depth: Int): GraphFormula = when (if (depth == 0) 0 else r.nextInt(6)) {
            0, 1 -> GraphFormula.Has(Where.entries.random(r), listOf("A", "B c", "D \"e\"", "no", "F\\g").random(r))
            2 -> GraphFormula.Not(make(depth - 1))
            3 -> GraphFormula.HasAny(Where.entries.random(r), make(depth - 1))
            4 -> GraphFormula.And(List(1 + r.nextInt(3)) { make(depth - 1) })
            else -> GraphFormula.Or(List(1 + r.nextInt(3)) { make(depth - 1) })
        }
        fun same(f: GraphFormula): Any = when (f) {
            is GraphFormula.And -> "and" to f.of.map(::same).toSet()
            is GraphFormula.Or -> "or" to f.of.map(::same).toSet()
            is GraphFormula.Not -> "no" to same(f.of)
            is GraphFormula.HasAny -> f.where to same(f.that)
            else -> f
        }
        repeat(3000) {
            val formula = GraphFormula.plain(make(4))
            val text = GraphFormulaText.encode(formula)
            assertEquals(same(formula), same(assertNotNull(GraphFormulaText.decode(text), text)), text)
        }
    }

    // ----- What the lists hold ------------------------------------------------------------------------

    /** An account written before has its formulas already, and writing one back as it reads changes nothing. */
    @Test
    fun the_lists_of_an_element_are_its_formula() {
        var s = created("P", "Q", "X", "Y", "Z", "W").under("main", "P", "Q").under("P", "X").under("Q", "X")
        s = s.then(
            SchedulerIntent.SetElementCategories(s.key("Y"), listOf(s.key("P"))),
            SchedulerIntent.SetGraphRules(s.key("Y"), GraphRule.Kind.AntiCategory, listOf(s.key("Z"))),
            SchedulerIntent.SetGraphRules(s.key("Y"), GraphRule.Kind.AntiSub, listOf(s.key("W"))),
            SchedulerIntent.SetCategorySubList(listOf(s.key("Y")), listOf(s.key("Y"), s.key("Z"))),
        )
        assertEquals("direct parent (\"P\" or \"Q\")", s.text("X"))
        assertEquals("ascendants \"P\" and no ascendants \"Z\" and no descendants \"W\" and siblings only \"Z\"", s.text("Y"))
        assertNull(GraphFormulas.graphOf(s))
        for (t in listOf("P", "Q", "X", "Y", "Z", "W")) {
            val again = s.formula(t, s.text(t))
            assertNull(again.editRefusal, t)
            assertEquals(listOf(s.cells, s.elementCategories, s.graphRules, s.categorySubLists), listOf(again.cells, again.elementCategories, again.graphRules, again.categorySubLists), t)
        }
    }

    /** The lists say the same whether they are written one by one or as a formula. */
    @Test
    fun a_formula_writes_each_part_where_it_was_always_kept() {
        val s = created("A", "B", "C", "D", "F").under("main", "A", "B").accepted("F", "ascendants \"A\" and no ascendants (\"B\" or \"C\") and no descendants \"D\"")
        assertEquals(listOf(s.key("A")), ElementCategories.of(s, s.key("F")))
        assertEquals(setOf(s.key("B"), s.key("C")), rulesOf(s, "F", GraphRule.Kind.AntiCategory))
        assertEquals(setOf(s.key("D")), rulesOf(s, "F", GraphRule.Kind.AntiSub))
        assertTrue(s.graphRules.none { it.kind == GraphRule.Kind.Formula })
        // Emptied, nothing is left; and the edit is one unit, whatever it wrote.
        val none = s.accepted("F", "")
        assertEquals("", none.text("F"))
        assertEquals(s.text("F"), none.then(SchedulerIntent.Undo).text("F"))
        assertEquals("", none.then(SchedulerIntent.Undo, SchedulerIntent.Redo).text("F"))
        assertEquals("", none.then(SchedulerIntent.Undo, SchedulerIntent.Undo).text("F"))
    }

    private fun rulesOf(s: SchedulerState, title: String, kind: GraphRule.Kind) = org.example.project.scheduler.domain.GraphRules.of(s, s.key(title), kind).toSet()

    /** User 2027-01-02: *"my direct parent is P"*, then *"my direct parent is P or Q"*. */
    @Test
    fun the_direct_parents_of_a_task_are_its_places_in_the_tree() {
        val s = created("P", "Q", "C").under("main", "P", "Q")
        val one = s.accepted("C", "direct parent \"P\"")
        assertEquals(listOf(s.key("P")), GraphFormulas.parentsOf(one, s.key("C")))
        val two = one.accepted("C", "direct parent (\"P\" or \"Q\")")
        assertEquals(setOf(s.key("P"), s.key("Q")), GraphFormulas.parentsOf(two, s.key("C")).toSet())
        assertEquals(listOf(s.key("P")), GraphFormulas.parentsOf(two.then(SchedulerIntent.Undo), s.key("C")))
        assertEquals(listOf(s.key("Q")), GraphFormulas.parentsOf(two.accepted("C", "direct parent \"Q\""), s.key("C")))
        // Under nothing any more, it is still a task of the account.
        val out = two.accepted("C", "")
        assertEquals(emptyList(), GraphFormulas.parentsOf(out, s.key("C")))
        assertTrue(s.id("C") in out.tasks)
        assertEquals(two.text("C"), out.then(SchedulerIntent.Undo).text("C"))
        // "And" cannot be: a place has one direct parent.
        assertNotNull(s.formula("C", "direct parent (\"P\" and \"Q\")").editRefusal)
        assertNotNull(s.formula("C", "ascendants \"C\"").editRefusal)
    }

    // ----- Where a formula with an "or" puts a task ---------------------------------------------------

    @Test
    fun a_task_is_under_each_thing_that_makes_its_formula_true() {
        val s = created("A", "B", "C", "F").under("main", "A", "B", "C").accepted("F", "ascendants (\"A\" or \"B\")")
        assertEquals(setOf("A", "B"), s.places("F"))
        assertEquals("ascendants (\"A\" or \"B\")", s.text("F"))
        assertTrue(s.of("F") > 0.0)
        // Half of it in each, and nothing of it in the third.
        val priorities = SchedulerDomain.absoluteTaskPriorities(s)
        fun within(to: String) = TaskLanes.relativePriority(s, priorities, s.id("F"), s.id(to)) * s.of(to)
        assertEquals(s.of("F"), within("A") + within("B"), 1e-9)
        assertEquals(within("A"), within("B"), 1e-9)
        assertEquals(0.0, within("C"), 1e-9)
        // Drawn under both, in the tree of the tasks and in the one of the categories.
        val tree = SearchDomain.categoryTreeOf(s, SearchDomain.resolve(s, listOf("main", "A", "B", "C", "F").map { s.key(it) }))
        fun lines(row: SearchDomain.Result, on: String): List<String> = (on + "/" + row.name).let { at -> listOf(at) + tree.rowsOf[SearchDomain.nodeKeyOf(row)].orEmpty().flatMap { lines(it, at) } }
        assertEquals(setOf("/Task trees/main/A/F", "/Task trees/main/B/F"), tree.roots.flatMap { lines(it, "") }.filter { it.endsWith("/F") }.toSet())
        for ((parent, there) in listOf("A" to true, "B" to true, "C" to false)) {
            val rows = org.example.project.scheduler.domain.ElementGraph.rows(s, s.key(parent), listOf(s.key("main"), s.key(parent)))
            assertEquals(there, rows.any { it.name == "F" }, parent)
        }
    }

    /** *"D → (A or B or C) and no E"* of the document, with an "and" in the "or". */
    @Test
    fun and_in_or_and_no() {
        val s = created("A", "B", "D", "E", "F").under("main", "A", "B", "E").under("A", "D")
        // Under A, where D is: under D. Under E alone.
        val f = s.accepted("F", "(ascendants \"A\" and \"D\") or ascendants \"E\"")
        assertEquals(setOf("D", "E"), f.places("F"))
        // The highest place alone: under A, so not again under D.
        assertEquals(setOf("A"), s.accepted("F", "ascendants (\"A\" or \"D\")").places("F"))
        // What a "no" refuses there is no place.
        assertEquals(setOf("B"), s.accepted("F", "ascendants (\"D\" or \"B\") and no ascendants \"A\"").places("F"))
        // True nowhere: refused, and the account as it was.
        val no = s.formula("F", "ascendants \"E\" and (ascendants \"A\" or ascendants \"B\")")
        assertNotNull(no.editRefusal)
        assertEquals(s.graphRules, no.graphRules)
        assertEquals(s.elementCategories, no.elementCategories)
    }

    @Test
    fun an_edit_that_would_make_a_formula_false_is_refused() {
        val s = created("A", "B", "C", "X").under("main", "A", "B", "C").accepted("X", "no ascendants (\"A\" and \"B\")")
        val one = s.then(SchedulerIntent.SetElementCategories(s.key("X"), listOf(s.key("A"))))
        assertNull(one.editRefusal)
        val both = one.then(SchedulerIntent.SetElementCategories(s.key("X"), listOf(s.key("A"), s.key("B"))))
        assertNotNull(both.editRefusal)
        assertEquals(one.elementCategories, both.elementCategories)
        // What must be below is asked too.
        assertNotNull(s.formula("A", "direct parent \"main\" and descendants \"C\"").editRefusal)
        val under = s.then(SchedulerIntent.SetElementCategories(s.key("X"), listOf(s.key("A"))))
        val asked = under.accepted("A", "direct parent \"main\" and descendants (\"X\" or \"C\")")
        assertNotNull(asked.then(SchedulerIntent.SetElementCategories(s.key("X"), emptyList())).editRefusal)
    }

    /** What is below an element says where it can be, as what is above it does. */
    @Test
    fun a_part_about_what_is_below_chooses_the_place() {
        val s = created("A", "B", "C", "F", "X", "Y").under("main", "A", "B", "C").then()
            .let { it.then(SchedulerIntent.SetElementCategories(it.key("X"), listOf(it.key("F")))) }
        assertEquals(setOf("A", "B"), s.accepted("F", "ascendants (\"A\" or \"B\") and (descendants \"X\" or children \"Y\")").places("F"))
        assertEquals(setOf("A"), s.accepted("F", "ascendants \"A\" and descendants \"X\" or ascendants \"B\" and descendants \"Y\"").places("F"))
        assertEquals(setOf("B"), s.accepted("F", "ascendants \"A\" and no descendants \"X\" or ascendants \"B\"").places("F"))
        // What one of them never has below it is no place either.
        val never = s.then(SchedulerIntent.SetGraphRules(s.key("A"), GraphRule.Kind.AntiSub, listOf(s.key("F"))))
        assertEquals(setOf("B"), never.accepted("F", "ascendants (\"A\" or \"B\")").places("F"))
    }

    @Test
    fun nothing_is_under_itself_by_two_formulas() {
        val s = created("A", "B", "X", "Y").under("main", "X", "Y").accepted("A", "ascendants (\"B\" or \"X\")").accepted("B", "ascendants (\"A\" or \"Y\")")
        val graph = GraphFormulas.graphOf(s)!!
        assertTrue(("B" in s.places("A")) != ("A" in s.places("B")) || ("B" !in s.places("A") && "A" !in s.places("B")))
        assertTrue(graph.broken().isEmpty())
        assertTrue(s.of("A") > 0.0 && s.of("B") > 0.0)
    }

    /** User 2027-01-02: *"If formulas say E1 must be under E2 and E2 must be under E1, it is impossible … it isn't applied and an error message appears."* */
    @Test
    fun two_elements_that_must_each_be_under_the_other_are_refused() {
        fun refusedAs(before: SchedulerState, after: SchedulerState, what: String) {
            assertTrue("impossible" in assertNotNull(after.editRefusal, what).why, what + ": " + after.editRefusal)
            assertEquals(listOf(before.graphRules, before.elementCategories, before.cells), listOf(after.graphRules, after.elementCategories, after.cells), what)
        }
        val s = created("A", "B", "C", "X").under("main", "X")
        val one = s.accepted("A", "ascendants \"B\"")
        refusedAs(one, one.formula("B", "ascendants \"A\""), "right away")
        refusedAs(one, one.formula("B", "direct parent \"A\""), "by the tree")
        refusedAs(one, one.formula("B", "ascendants (\"A\" or \"C\") and ascendants \"A\""), "in an or")
        refusedAs(one, one.then(SchedulerIntent.SetElementCategories(one.key("B"), listOf(one.key("A")))), "by the list of categories")
        // By a third, and by every side of an "or".
        val two = one.accepted("B", "ascendants \"C\"")
        refusedAs(two, two.formula("C", "ascendants (\"A\" or \"B\")"), "by a third")
        val tree = s.accepted("A", "direct parent \"B\"")
        refusedAs(tree, tree.formula("B", "direct parent \"A\""), "both in the tree")
        // With a way out it is possible, whatever the order of the names: each stands where it can.
        val out = two.accepted("C", "ascendants (\"A\" or \"X\")")
        assertEquals(setOf("X"), out.places("C"))
        val first = s.accepted("A", "ascendants (\"B\" or \"X\")").accepted("B", "ascendants \"A\"")
        assertEquals(setOf("X"), first.places("A"))
        assertTrue(GraphFormulas.broken(first).isEmpty())
    }

    /** Two devices can each have accepted one half: what they made together is kept, and what comes after is not refused for it. */
    @Test
    fun what_two_devices_made_impossible_does_not_stop_the_rest() {
        val s = created("A", "B", "C")
        val merged = s.copy(elementCategories = s.accepted("A", "ascendants \"B\"").elementCategories + s.accepted("B", "ascendants \"A\"").elementCategories)
        assertEquals(listOf(s.key("C")), ElementCategories.of(merged.accepted("A", "ascendants \"B\" and \"C\""), s.key("A")).filter { it == s.key("C") })
        assertNull(merged.accepted("A", "").editRefusal)
    }

    // ----- Of any element -----------------------------------------------------------------------------

    /** User 2027-01-02: *"A task's direct parent must be a task"* — *"No"*. */
    @Test
    fun a_task_can_be_right_under_any_element() {
        val s0 = created("P", "T").under("main", "P").then(SchedulerIntent.CreateCategory("Home"))
        val s = s0.copy(mdElements = listOf(MdElement("N", "# Note")))
        fun drawn(of: SchedulerState): Set<String> {
            val tree = SearchDomain.categoryTreeOf(of, SearchDomain.resolve(of, of.tasks.values.filter { it.title.isNotBlank() }.map { SearchDomain.taskKey(it.id) } + of.mdElements.map { "Md/" + it.id } + of.categories.map { ElementTree.categoryKey(it.id) }))
            fun lines(row: SearchDomain.Result, on: String): List<String> = (on + "/" + row.name).let { at -> listOf(at) + tree.rowsOf[SearchDomain.nodeKeyOf(row)].orEmpty().flatMap { lines(it, at) } }
            return tree.roots.flatMap { lines(it, "") }.filterTo(HashSet()) { it.endsWith("/T") }
        }
        val note = s.accepted("T", "direct parent \"Note\"")
        assertEquals("direct parent \"Note\"", note.text("T"))
        assertEquals(setOf("/Note/T"), drawn(note))
        val home = s.accepted("T", "direct parent \"Home\"")
        assertEquals("direct parent \"Home\"", home.text("T"))
        assertEquals(setOf("/Home/T"), drawn(home))
        // Out of the tree for it, back in it, and under all three at once; each one Ctrl+Z.
        val task = note.accepted("T", "direct parent \"P\"")
        assertEquals(listOf(s.key("P")), GraphFormulas.parentsOf(task, s.key("T")))
        val again = task.accepted("T", "direct parent \"Note\"")
        assertEquals(listOf("Md/N"), GraphFormulas.parentsOf(again, s.key("T")))
        assertEquals(task.text("T"), again.then(SchedulerIntent.Undo).text("T"))
        val all = task.accepted("T", "direct parent (\"P\" or \"Note\" or \"Home\")")
        assertEquals(setOf("/Task trees/main/P/T", "/Note/T", "/Home/T"), drawn(all))
        assertTrue(all.of("T") > 0.0)
        val back = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(all)))
        assertEquals(drawn(all), drawn(back))
        // An element deleted, whatever it is, is no longer in a formula.
        val gone = all.copy(mdElements = emptyList(), categories = emptyList())
        assertEquals("direct parent \"P\"", gone.text("T"))
    }


    @Test
    fun a_note_stands_under_each_note_its_formula_names() {
        val names = listOf("Life", "Health", "Work", "Sport")
        fun md(name: String) = "Md/$name"
        val s = SchedulerState.empty().copy(mdElements = names.map { MdElement(it, "# $it") }).write(md("Sport"), "ascendants (\"Health\" or \"Work\")")
        assertNull(s.editRefusal)
        fun drawn(of: SchedulerState): Set<String> {
            val tree = SearchDomain.categoryTreeOf(of, SearchDomain.resolve(of, of.mdElements.map { md(it.id) }))
            fun lines(row: SearchDomain.Result, on: String): List<String> = (on + "/" + row.name).let { at -> listOf(at) + tree.rowsOf[SearchDomain.nodeKeyOf(row)].orEmpty().flatMap { lines(it, at) } }
            return tree.roots.flatMap { lines(it, "") }.toSet()
        }
        assertEquals(setOf("/Life", "/Health", "/Health/Sport", "/Work", "/Work/Sport"), drawn(s))
        assertEquals(setOf(md("Health"), md("Work")), ElementTree.ascendants(s)(md("Sport")))
        // Of a category too, and a direct parent is a link as "Parents" makes it.
        val linked = s.write(md("Sport"), "direct parent \"Life\"")
        assertEquals(setOf("/Life", "/Life/Sport", "/Health", "/Work"), drawn(linked))
        assertEquals(1, linked.elementLinks.size)
        assertEquals(drawn(s), drawn(linked.then(SchedulerIntent.Undo)))
        assertEquals(drawn(linked), drawn(linked.then(SchedulerIntent.Undo, SchedulerIntent.Redo)))
    }

    // ----- Quick add ----------------------------------------------------------------------------------

    private fun SchedulerState.add(child: String, parent: String, withSiblings: Boolean = true) =
        then(SchedulerIntent.QuickAddChild(child, parent, withSiblings)).also { assertNull(it.editRefusal, "$child to $parent: ${it.editRefusal}") }

    /** User 2027-01-02: quick add says *"my direct parent is P"*, and a second one *"my direct parent is P or Q"*. */
    @Test
    fun a_child_quickly_added_has_the_formula_of_its_direct_parent() {
        val s = created("P", "Q", "C").under("main", "P", "Q").then(SchedulerIntent.CreateCategory("Home")).copy(mdElements = listOf("N", "M").map { MdElement(it, "# Note $it") })
        val home = ElementTree.categoryKey(s.categories.first { it.title == "Home" }.id)
        val one = s.add(s.key("C"), s.key("P"))
        assertEquals("direct parent \"P\"", one.text("C"))
        val two = one.add(s.key("C"), s.key("Q"))
        assertEquals("direct parent (\"P\" or \"Q\")", two.text("C"))
        assertEquals(listOf(s.key("C")), GraphFormulas.directChildren(two, s.key("Q")))
        // One Ctrl+Z each; added once more, nothing changes.
        assertEquals(one.text("C"), two.then(SchedulerIntent.Undo).text("C"))
        assertEquals(two.text("C"), two.then(SchedulerIntent.Undo, SchedulerIntent.Redo).text("C"))
        assertEquals(two.cells, two.add(s.key("C"), s.key("P")).cells)
        // Any element under any other, and each opens on it.
        for ((child, parent) in listOf("Md/N" to "Md/M", "Md/N" to s.key("P"), s.key("C") to "Md/M", s.key("C") to home, "Md/N" to home)) {
            val to = s.add(child, parent)
            assertEquals(listOf(parent), GraphFormulas.parentsOf(to, child), "$child to $parent")
            assertEquals(listOf(child), GraphFormulas.directChildren(to, parent), "$child to $parent")
            assertEquals(listOf(child), org.example.project.scheduler.domain.ElementGraph.rows(to, parent, listOf(parent)).map(SearchDomain::keyOf), "$child to $parent")
            assertEquals(emptyList(), GraphFormulas.parentsOf(to.then(SchedulerIntent.Undo), child), "$child to $parent")
        }
        // The rest of its formula stays, and is listened to.
        val never = s.accepted("C", "no ascendants \"P\"")
        assertEquals("direct parent \"Q\" and no ascendants \"P\"", never.add(s.key("C"), s.key("Q")).text("C"))
        assertNotNull(never.then(SchedulerIntent.QuickAddChild(s.key("C"), s.key("P"))).editRefusal)
        // Under all P is under, wherever P goes, with no error.
        val moved = one.then(SchedulerIntent.AddTaskPath(s.id("P"), s.id("Q")))
        assertNull(moved.editRefusal)
        assertEquals("direct parent \"P\"", moved.text("C"))
    }

    /** User 2027-01-02: where the children of P are in a sibling formula, one quickly added is put in it by default, and need not be. */
    @Test
    fun a_child_quickly_added_joins_its_siblings_unless_told_not_to() {
        fun list(s: SchedulerState, key: String) = ElementCategories.subListIndex(s)[key]
        // Tasks of the tree, whose siblings make a sub-list of themselves, and a sub-list the user made.
        val tree = created("P", "A", "B", "C", "D").under("main", "P").under("P", "A", "B")
        val made = tree.then(SchedulerIntent.SetCategorySubList(listOf(tree.key("A")), listOf(tree.key("A"), tree.key("B"))))
        for (s in listOf(tree, made)) {
            val a = assertNotNull(list(s, s.key("A")))
            assertEquals(a, GraphFormulas.siblingsList(s, s.key("P")))
            assertEquals(a, list(s.add(s.key("C"), s.key("P")), s.key("C")))
            val apart = s.add(s.key("C"), s.key("P"), withSiblings = false)
            assertEquals(listOf(s.key("P")), GraphFormulas.parentsOf(apart, s.key("C")))
            assertTrue(list(apart, s.key("C")) != a)
            assertEquals(listOf(a, a), listOf("A", "B").map { list(apart, s.key(it)) })
            // Kept so by what comes after, and by what is stored.
            val later = apart.add(s.key("D"), s.key("P"))
            val stored = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(later)))
            for (of in listOf(later, stored)) assertTrue(list(of, s.key("C")).let { it == null || it != list(of, s.key("A")) })
        }
        // Notes.
        val notes = SchedulerState.empty().copy(mdElements = listOf("P", "A", "B", "C").map { MdElement(it, "# $it") }).add("Md/A", "Md/P").add("Md/B", "Md/P")
        assertNull(GraphFormulas.siblingsList(notes, "Md/P"))
        val s = notes.then(SchedulerIntent.SetCategorySubList(listOf("Md/A"), listOf("Md/A", "Md/B")))
        assertEquals(list(s, "Md/A"), list(s.add("Md/C", "Md/P"), "Md/C"))
        assertEquals(null, list(s.add("Md/C", "Md/P").then(SchedulerIntent.Undo), "Md/C"))
        assertEquals(null, list(s.add("Md/C", "Md/P", withSiblings = false), "Md/C"))
    }

    // ----- Stored -------------------------------------------------------------------------------------

    @Test
    fun it_is_stored_merged_and_outlives_what_it_names() {
        val none = created("A", "B", "C", "F").under("main", "A", "B", "C")
        val s = none.accepted("F", "ascendants (\"A\" or \"B\" or \"C\")")
        val written = SchedulerStateCodec.encode(s)
        val read = assertNotNull(SchedulerStateCodec.decode(written))
        assertEquals(s.graphRules, read.graphRules)
        assertEquals(SchedulerDomain.absoluteTaskPriorities(s), SchedulerDomain.absoluteTaskPriorities(read))
        assertEquals(none.graphRules, read.then(SchedulerIntent.Undo).graphRules)
        assertEquals(s.graphRules, read.then(SchedulerIntent.Undo, SchedulerIntent.Redo).graphRules)
        // A payload written before formulas: none, and the rest as it was.
        val before = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(none)))
        assertEquals(emptyList(), before.graphRules)
        assertEquals(none.cells, before.cells)
        // A name changed, the formula follows it; an element deleted, nothing is said of it.
        val gone = s.then(SchedulerIntent.WipeTasks(listOf(s.id("A"))))
        assertEquals("ascendants (\"B\" or \"C\")", gone.text("F"))
        assertEquals(setOf("B", "C"), gone.places("F"))
        assertEquals(s.graphRules, gone.then(SchedulerIntent.Undo).graphRules)
    }

    @Test
    fun two_elements_of_one_name_are_told_apart() {
        val s = created("A", "A", "B")
        val names = GraphFormulas.Names(s)
        val keys = s.tasks.values.filter { it.title == "A" }.map { SearchDomain.taskKey(it.id) }
        assertEquals(2, keys.size)
        assertEquals(keys.toSet(), keys.map { names.key(names.of(it)).getOrThrow() }.toSet())
        assertTrue("Several" in assertNotNull(names.read("ascendants A").error))
        assertTrue("No element" in assertNotNull(names.read("ascendants Nobody").error))
    }

    /** Whatever the formulas: what is accepted is true everywhere, has no loop, and the priorities stay between 0 and 1. */
    @Test
    fun whatever_the_formulas() {
        val titles = ('A'..'H').map { it.toString() }
        val r = Random(3)
        var held = 0
        repeat(150) { round ->
            var s = created(*titles.toTypedArray()).under("main", "A", "B", "C").under("A", "D")
            repeat(6) {
                val of = titles.random(r)
                fun atom() = listOf("", "", "no ").random(r) + listOf("ascendants", "ascendants", "descendants", "siblings").random(r) + " \"" + (titles - of).random(r) + "\""
                s = s.formula(of, List(1 + r.nextInt(2)) { "(" + List(1 + r.nextInt(3)) { atom() }.joinToString(listOf(" or ", " and ").random(r)) + ")" }.joinToString(" and "))
                assertEquals(emptySet(), GraphFormulas.broken(s), "round $round")
            }
            held += s.graphRules.count { it.kind == GraphRule.Kind.Formula }
            val above = ElementTree.ascendants(s)
            for (t in GraphFormulas.graphOf(s)?.placed.orEmpty()) assertTrue(t.key !in above(t.key), "round $round: ${t.key} is above itself")
            for ((t, p) in SchedulerDomain.absoluteTaskPriorities(s)) assertTrue(p in -1e-9..1.0 + 1e-6, "round $round: $t $p")
            TaskLanes.of(s)
            TaskDag.takenIn(s)
        }
        assertTrue(held > 50, "$held formulas")
    }
}
