package org.example.project

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.CategorySubListMember
import org.example.project.scheduler.domain.ElementCategories
import org.example.project.scheduler.domain.GraphRule
import org.example.project.scheduler.domain.GraphRules
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SiblingsAsSubLists
import org.example.project.scheduler.domain.TaskDag
import org.example.project.scheduler.domain.TaskLanes
import org.example.project.scheduler.domain.TreeConstraints
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/** `docs/general/directed graph.md` (user 2026-12-29): the minimum-node DAG gives the tasks their priorities. */
class TaskDagTest {
    private fun SchedulerState.then(vararg intents: SchedulerIntent) = intents.fold(this) { s, i -> SchedulerReducer.reduce(s, i) }
    private fun SchedulerState.id(title: String): TaskId = tasks.values.first { it.title == title }.id
    private fun SchedulerState.key(title: String) = SearchDomain.taskKey(id(title))
    private fun SchedulerState.categories(title: String, vararg of: String) = then(SchedulerIntent.SetElementCategories(key(title), of.map { key(it) }))
    private fun SchedulerState.subList(vararg of: String) = then(SchedulerIntent.SetCategorySubList(listOf(key(of.first())), of.map { key(it) }))
    private fun SchedulerState.pin(title: String, share: Double) = then(SchedulerIntent.SetRelativePriority(id(title), id("main"), share))
    private fun SchedulerState.under(parent: String, vararg kids: String) = kids.fold(this) { s, k -> s.then(SchedulerIntent.AddTaskPath(s.id(k), s.id(parent))) }
    private fun SchedulerState.of(title: String) = SchedulerDomain.absoluteTaskPriorities(this)[id(title)] ?: 0.0
    private fun SchedulerState.hosts(): Map<Set<String>, Set<String>> {
        val under = assertNotNull(TaskLanes.underOf(this))
        fun name(t: TaskId) = tasks.getValue(t).title
        return under.placement.hosts.entries.associate { (g, on) -> under.directOf(g.parent).filter { under.group[it] == g.list }.map(::name).toSet() to on.map(::name).toSet() }
    }

    private fun created(vararg titles: String): SchedulerState {
        val s = SchedulerState.empty().then(*(listOf("main") + titles).map { SchedulerIntent.CreateTask(it) }.toTypedArray())
        return s.then(SchedulerIntent.SetPriorityWeight(s.cells.values.first { it.taskId == s.id("main") }.id, 0, 1.0))
    }

    private fun SchedulerState.listId(title: String) = ElementCategories.subListIndex(this).getValue(key(title))
    private fun SchedulerState.node(title: String, vararg of: String) = then(SchedulerIntent.SetSubListNodes(listId(title), of.map { key(it) }))
    private fun SchedulerState.never(element: String, kind: GraphRule.Kind, vararg of: String) = then(SchedulerIntent.SetGraphRules(element, kind, of.map { key(it) }))

    /** As the document has the user do it: the sub-lists associated to the root of the main tree. */
    private fun asWritten() = created("A", "B", "C", "D", "E", "F").categories("F", "A", "D").subList("A", "B", "C").subList("E", "D")
        .node("A", "main").node("E", "main").pin("A", 0.4).pin("B", 0.3).pin("C", 0.3).pin("D", 0.5).pin("F", 0.1)

    /** With what puts D and E under the others, as "D → (A or B or C)" asks: one row more. */
    private fun example() = asWritten().let { it.never(it.listId("A"), GraphRule.Kind.MidNode, "D", "E") }

    @Test
    fun a_sub_list_is_on_every_branch_and_the_fewest_rows_win() {
        val s = asWritten()
        assertEquals(mapOf(setOf("A", "B", "C") to setOf("D", "E")), s.hosts())
        assertEquals(mapOf(setOf("D", "E") to setOf("A", "B", "C")), example().hosts())
        for ((t, share) in listOf("A" to 0.4, "B" to 0.3, "C" to 0.3, "D" to 0.5, "E" to 0.5, "F" to 0.1)) assertEquals(share, s.of(t), 1e-9, t)
        // The same said by the lists of the elements, either way round.
        assertEquals(example().hosts(), s.never(s.key("A"), GraphRule.Kind.AntiCategory, "D").hosts())
        assertEquals(example().hosts(), s.never(s.key("E"), GraphRule.Kind.AntiSub, "B").hosts())
    }

    /** What `P1` and `P2` each have under them, `P3` not. */
    private fun severalNodes() = created("P1", "P2", "P3", "X", "Y").subList("P1", "P2", "P3").node("P1", "main").subList("X", "Y").node("X", "P1", "P2")
    private fun SchedulerState.keys(vararg of: String) = of.map { key(it) }.toSet()

    /** *"A "sub-list" associated to nodes P means that any branch from a node P has at one point this exact sub-list"*, of several. */
    @Test
    fun a_sub_list_of_several_nodes_is_under_each_of_them() {
        val s = severalNodes()
        assertEquals(s.keys("P1", "P2"), ElementCategories.associatedTo(s, s.listId("X")).toSet())
        for (t in listOf("P1", "P2", "P3", "X", "Y")) assertEquals(1.0 / 3, s.of(t), 1e-9, t)
        // Half of X is in P1, half in P2.
        val p = SchedulerDomain.absoluteTaskPriorities(s)
        assertEquals(0.5, TaskLanes.relativePriority(s, p, s.id("X"), s.id("P1")), 1e-9)
        assertEquals(1.0 / 3, TaskLanes.relativePriority(s, p, s.id("X"), s.id("main")), 1e-9)
        // It is there with either, never with P3; the two nodes, whose time it takes whole, are not planned beside it.
        assertTrue(TreeConstraints.apart(s, s.id("X"), s.id("P3")))
        for (n in listOf("P1", "P2")) assertTrue(!TreeConstraints.apart(s, s.id("X"), s.id(n)))
        assertEquals(setOf(s.id("P1"), s.id("P2")), TaskLanes.of(s)!!.groupings - s.id("main"))
        // The same two given as categories are both above it at once, which their sub-list keeps from being.
        val both = created("P1", "P2", "P3", "X", "Y").subList("P1", "P2", "P3").node("P1", "main").subList("X", "Y").categories("X", "P1", "P2").categories("Y", "P1", "P2")
        assertEquals(emptyList(), both.graphRules)
        assertTrue(both.of("X") < 0.2, "" + both.of("X"))
        assertEquals(1.0 / 3, both.node("X", "P1", "P2").of("X"), 1e-9)
        // Drawn under each.
        val tree = SearchDomain.categoryTreeOf(s, SearchDomain.resolve(s, listOf("main", "P1", "P2", "P3", "X", "Y").map { s.key(it) }))
        fun lines(row: SearchDomain.Result, on: String): List<String> = (on + "/" + row.name).let { at -> listOf(at) + tree.rowsOf[SearchDomain.nodeKeyOf(row)].orEmpty().flatMap { lines(it, at) } }
        val drawn = tree.roots.flatMap { lines(it, "") }
        for (n in listOf("P1", "P2")) for (t in listOf("X", "Y")) assertTrue(drawn.any { it.contains("/" + n + "/") && it.endsWith("/" + t) }, "$t under $n in $drawn")
        assertTrue(drawn.none { it.contains("/P3/") }, drawn.toString())
    }

    @Test
    fun a_priority_pinned_under_several_nodes_is_shared_between_them() {
        val s = severalNodes().pin("X", 0.2)
        assertEquals(0.2, s.of("X"), 1e-9)
        // (each node is given the half it must hold, and its part of what is left: Y has all the nodes have but X)
        assertEquals(2 * 0.8 / 3, s.of("Y"), 1e-9)
        assertEquals(s.of("P1") + s.of("P2"), s.of("X") + s.of("Y"), 1e-9)
        // All pinned, below what the nodes have: these are planned themselves, and each of the two is over one of them.
        val less = s.pin("Y", 0.1)
        val lanes = TaskLanes.of(less)!!
        assertTrue(less.id("P1") !in lanes.groupings)
        assertEquals(emptySet(), lanes.needs[less.id("X")])
        assertEquals(setOf(setOf(less.id("P1")), setOf(less.id("P2"))), lanes.needsOneOf[less.id("X")]!!.toSet())
    }

    /** A node under another: its branch has the sub-list by it, the others by the one above. */
    @Test
    fun a_node_under_another_has_it_once_on_each_branch() {
        val s = created("A", "B", "X", "Y").subList("A", "B").node("A", "main").subList("X", "Y").node("X", "main", "A")
        val under = TaskLanes.underOf(s)!!
        assertEquals(listOf(s.id("B")), under.placement.hosts[TaskDag.Group(s.id("main"), s.listId("X"))])
        for (t in listOf("A", "B", "X", "Y")) assertEquals(0.5, s.of(t), 1e-9, t)
    }

    @Test
    fun the_nodes_are_stored_joined_undone_and_taken_out() {
        val s = severalNodes()
        val read = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(s)))
        assertEquals(s.graphRules, read.graphRules)
        assertEquals(SchedulerDomain.absoluteTaskPriorities(s), SchedulerDomain.absoluteTaskPriorities(read))
        val before = s.then(SchedulerIntent.Undo)
        assertEquals(emptyList(), before.graphRules)
        assertEquals(emptyList(), ElementCategories.associatedTo(before, before.listId("X")))
        assertEquals(s.graphRules.toSet(), before.then(SchedulerIntent.Redo).graphRules.toSet())
        // What joins it is under each too; one node left is a category and no more; a sub-list gone leaves nothing behind.
        val joined = s.then(SchedulerIntent.CreateTask("Z")).let { it.then(SchedulerIntent.SetCategorySubList(listOf(it.key("X")), listOf("X", "Y", "Z").map { t -> it.key(t) })) }
        assertEquals(2.0 / 9, joined.of("Z"), 1e-9)
        val one = s.node("X", "P1")
        assertEquals(emptyList(), one.graphRules)
        assertEquals(1.0 / 6, one.of("X"), 1e-9)
        assertEquals(emptyList(), s.then(SchedulerIntent.SetCategorySubList(listOf(s.key("X")), listOf(s.key("X")))).graphRules)
    }

    @Test
    fun several_nodes_whatever_the_account() {
        val names = ('A'..'J').map { it.toString() }
        var each = 0
        repeat(60) { seed ->
            val r = Random(seed)
            var s = created(*names.toTypedArray())
            for ((i, t) in names.withIndex()) s = s.categories(t, *(names.take(i).filter { r.nextInt(5) == 0 }.take(2).ifEmpty { listOf("main") }).toTypedArray())
            names.shuffled(r).chunked(3).take(2).forEach { of ->
                s = s.subList(*of.toTypedArray())
                s = s.node(of.first(), *(names + "main").filter { it !in of && r.nextInt(3) == 0 }.toTypedArray())
            }
            for (t in names) if (r.nextInt(6) == 0) s = s.pin(t, r.nextInt(1, 4) / 10.0)
            val under = assertNotNull(TaskLanes.underOf(s))
            each += under.reached.count { under.eachOf(it).size > 1 }
            val hosts = under.placement.hosts
            fun loops(t: TaskId, path: Set<TaskId>): Boolean = t in path || under.homesOf(t).flatMap { hosts[TaskDag.Group(it, under.group[t])] ?: listOf(it) }.any { loops(it, path + t) }
            for (t in under.reached) assertTrue(!loops(t, emptySet()), "seed $seed: $t in $hosts")
            val p = SchedulerDomain.absoluteTaskPriorities(s)
            assertTrue(p.values.all { it.isFinite() && it >= 0.0 && it <= 1.0 + 1e-9 }, "seed $seed: $p")
            assertNotNull(TaskLanes.of(s))
            assertEquals(p, SchedulerDomain.absoluteTaskPriorities(assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(s)))), "seed $seed")
        }
        assertTrue(each > 30, "$each under several")
    }

    @Test
    fun what_joins_a_sub_list_is_associated_to_its_node() {
        val s = created("A", "B", "C").subList("A", "B").node("A", "main")
        assertEquals(listOf(s.key("main")), ElementCategories.of(s, s.key("A")))
        val three = s.then(SchedulerIntent.SetCategorySubList(listOf(s.key("A")), listOf("A", "B", "C").map { s.key(it) }))
        assertEquals(listOf(s.key("main")), ElementCategories.associatedTo(three, three.listId("C")))
        assertEquals(emptyList(), ElementCategories.of(three.node("A"), s.key("C")))
        assertEquals(s.elementCategories.toSet(), three.then(SchedulerIntent.Undo).elementCategories.toSet())
    }

    private fun SchedulerState.open(vararg of: String) = of.fold(this) { s, t -> s.then(SchedulerIntent.SetGraphRules(s.key(t), GraphRule.Kind.AllowsOthers, listOf(GraphRule.ANY))) }
    private fun SchedulerState.below(title: String) = TaskDag.takenIn(this, key(title)).map { k -> tasks.getValue(TaskId(k.substringAfter('/'))).title }.toSet()

    /** *"it has an option checked by default saying that the element allows no other descendants than its "sub" list and those that need to be"*. */
    @Test
    fun a_task_that_allows_others_takes_in_those_that_can_stand_there() {
        // P, Q and R under main in no sub-list, K under Q.
        val closed = listOf("P", "Q", "R").fold(created("P", "Q", "R", "K")) { s, t -> s.categories(t, "main") }.categories("K", "Q")
        assertEquals(emptySet(), closed.below("P"))
        for (t in listOf("P", "Q", "R", "K")) assertEquals(1.0 / 3, closed.of(t), 1e-9, t)
        val s = closed.open("P")
        // K comes with Q, where its category is.
        assertEquals(setOf("Q", "R"), s.below("P"))
        for ((t, share) in listOf("P" to 1.0 / 3, "Q" to 0.5, "R" to 0.5, "K" to 0.5)) assertEquals(share, s.of(t), 1e-9, t)
        // Relative to P: what it has there.
        val priorities = SchedulerDomain.absoluteTaskPriorities(s)
        assertEquals(0.5, TaskLanes.relativePriority(s, priorities, s.id("Q"), s.id("P")), 1e-9)
        assertEquals(0.5, TaskLanes.relativePriority(s, priorities, s.id("K"), s.id("P")), 1e-9)
        assertEquals(0.5, TaskLanes.relativePriority(s, priorities, s.id("Q"), s.id("main")), 1e-9)
        // Drawn there, and still where it was.
        val tree = SearchDomain.categoryTreeOf(s, SearchDomain.resolve(s, listOf("main", "P", "Q", "R", "K").map { s.key(it) }))
        fun lines(row: SearchDomain.Result, depth: Int): List<String> =
            listOf("  ".repeat(depth) + row.name) + tree.rowsOf[SearchDomain.nodeKeyOf(row)].orEmpty().flatMap { lines(it, depth + 1) }
        assertEquals(listOf("Task trees", "  main", "    P", "      Q", "        K", "      R", "    Q", "      K", "    R").sorted(), tree.roots.flatMap { lines(it, 0) }.sorted())
        // What a list refuses stays out; one that is pinned keeps its priority; checked again, all is as it was.
        assertEquals(setOf("R"), s.never(s.key("P"), GraphRule.Kind.AntiSub, "Q").below("P"))
        assertEquals(setOf("R"), s.never(s.key("P"), GraphRule.Kind.AntiSub, "K").below("P"))
        val pinned = s.pin("Q", 0.2)
        assertEquals(0.2, pinned.of("Q"), 1e-9)
        assertEquals(0.4 + 0.4, pinned.of("R"), 1e-9)
        assertEquals(SchedulerDomain.absoluteTaskPriorities(closed), SchedulerDomain.absoluteTaskPriorities(s.never(s.key("P"), GraphRule.Kind.AllowsOthers)))
        assertEquals(SchedulerDomain.absoluteTaskPriorities(closed), SchedulerDomain.absoluteTaskPriorities(s.then(SchedulerIntent.Undo)))
        assertEquals(s.graphRules, assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(s))).graphRules)
        assertTrue(SchedulerDomain.schedulingSignature(s) != SchedulerDomain.schedulingSignature(closed))
    }

    /** *"or if the only other elements allowed are elements that match characteristics"*. */
    @Test
    fun only_those_that_match_are_taken_in() {
        val K = GraphRule.Kind.entries.associateBy { it.name }
        val base = listOf("P", "Q", "R", "S").fold(created("P", "Q", "R", "S", "K", "X")) { s, t -> s.categories(t, "main") }.categories("K", "Q").categories("X", "K").open("P")
        assertEquals(setOf("Q", "R", "S"), base.below("P"))
        // By what is below them, at any height, and what is not.
        assertEquals(setOf("Q"), base.never(base.key("P"), K.getValue("OnlyOver"), "X").below("P"))
        assertEquals(setOf("R", "S"), base.never(base.key("P"), K.getValue("OnlyNotOver"), "X").below("P"))
        // By what is above them.
        assertEquals(setOf("Q", "R", "S"), base.never(base.key("P"), K.getValue("OnlyUnder"), "main").below("P"))
        assertEquals(emptySet(), base.never(base.key("P"), K.getValue("OnlyNotUnder"), "main").below("P"))
        // A category that is no task.
        val named = base.then(SchedulerIntent.CreateCategory("Sport"))
        val sport = org.example.project.scheduler.domain.ElementTree.categoryKey(named.categories.single { it.title == "Sport" }.id)
        val s = named.then(SchedulerIntent.SetElementCategories(named.key("R"), ElementCategories.of(named, named.key("R")) + sport))
        fun asked(of: SchedulerState, kind: String) = of.then(SchedulerIntent.SetGraphRules(of.key("P"), K.getValue(kind), listOf(sport)))
        assertEquals(setOf("R"), asked(s, "OnlyUnder").below("P"))
        assertEquals(setOf("Q", "S"), asked(s, "OnlyNotUnder").below("P"))
        // All of what is asked holds; its part is theirs alone.
        assertEquals(emptySet(), asked(s, "OnlyUnder").let { it.never(it.key("P"), K.getValue("OnlyOver"), "X") }.below("P"))
        assertEquals(0.25 + 0.25, asked(s, "OnlyUnder").of("R"), 1e-9)
        // A task that gets the category is taken in from then on, and the plan is another.
        val more = asked(s, "OnlyUnder").let { it.then(SchedulerIntent.SetElementCategories(it.key("S"), ElementCategories.of(it, it.key("S")) + sport)) }
        assertEquals(setOf("R", "S"), more.below("P"))
        assertTrue(SchedulerDomain.schedulingSignature(more) != SchedulerDomain.schedulingSignature(asked(s, "OnlyUnder")))
        // Kept, and undone; without the option, they say nothing.
        assertEquals(setOf("R", "S"), assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(more))).below("P"))
        assertEquals(setOf("Q", "R", "S"), asked(s, "OnlyUnder").then(SchedulerIntent.Undo).below("P"))
        val closed = more.never(more.key("P"), GraphRule.Kind.AllowsOthers)
        assertEquals(emptySet(), closed.below("P"))
        assertEquals(0.25, closed.of("R"), 1e-9)
    }

    @Test
    fun a_sub_list_lets_no_other_in() {
        // Kept apart from P by their sub-list, or beside the sub-list P holds.
        val tree = created("P", "Q", "X", "Y", "L").under("main", "P", "Q").under("P", "X", "Y").categories("L", "main")
        assertEquals(emptySet(), tree.open("P").below("P"))
        val leaf = tree.open("X")
        assertTrue("Y" !in leaf.below("X") && "Q" !in leaf.below("X"), leaf.below("X").toString())
    }

    /** Two that would each take the other: one does, and no priority is counted round the loop. */
    @Test
    fun whatever_allows_others_no_task_is_above_itself() {
        val two = listOf("P", "Q").fold(created("P", "Q")) { s, t -> s.categories(t, "main") }.open("P", "Q")
        assertEquals(listOf(emptySet(), setOf("Q")), listOf(two.below("P"), two.below("Q")).let { (p, q) -> if (p.isEmpty()) listOf(p, q.map { "Q" }.toSet()) else listOf(q, p) })
        val names = ('A'..'J').map { it.toString() }
        var taken = 0
        repeat(60) { seed ->
            val r = Random(seed)
            var s = created(*names.toTypedArray())
            for ((i, t) in names.withIndex()) s = s.categories(t, *(names.take(i).filter { r.nextInt(5) == 0 }.take(2).ifEmpty { listOf("main") }).toTypedArray())
            if (r.nextBoolean()) names.shuffled(r).chunked(3).take(1).forEach { s = s.subList(*it.toTypedArray()) }
            for (t in names) if (r.nextInt(6) == 0) s = s.pin(t, r.nextInt(1, 4) / 10.0)
            s = s.open(*names.filter { r.nextInt(3) == 0 }.toTypedArray())
            if (r.nextInt(3) == 0) s = s.never(s.key(names.random(r)), GraphRules.CHARACTERISTICS.random(r), names.random(r))
            if (r.nextInt(3) == 0) s = s.describe(GraphRules.DESCRIBABLE.take(2).random(r), s.key(names.random(r)), GraphRules.CHARACTERISTICS.random(r), s.key(names.random(r)))
            val under = assertNotNull(TaskLanes.underOf(s))
            val guests = under.guestsFor(under.placement.hosts)
            taken += guests.values.sumOf { it.size }
            fun loops(t: TaskId, path: Set<TaskId>): Boolean =
                t in path || ((under.above(t).flatMap { under.placement.hosts[TaskDag.Group(it, under.group[t])] ?: listOf(it) } + guests.filterValues { t in it }.keys).any { loops(it, path + t) })
            for (t in guests.values.flatten()) assertTrue(!loops(t, emptySet()), "seed $seed: $t in $guests")
            for ((p, of) in guests) for (t in of) assertTrue(!TreeConstraints.apart(s, p, t), "seed $seed: $p and $t")
            val p = SchedulerDomain.absoluteTaskPriorities(s)
            assertTrue(p.values.all { it.isFinite() && it >= 0.0 && it <= 1.0 + 1e-9 }, "seed $seed: $p")
            assertEquals(p, SchedulerDomain.absoluteTaskPriorities(assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(s)))), "seed $seed")
        }
        assertTrue(taken > 30, "$taken taken in")
    }

    @Test
    fun what_a_list_forbids_is_refused() {
        val s = created("A", "B", "C").let { it.never(it.key("C"), GraphRule.Kind.AntiCategory, "A") }
        val refused = s.categories("C", "A")
        assertNotNull(refused.editRefusal)
        assertEquals(s.elementCategories, refused.elementCategories)
        // At any height, in the task tree too, and by the other list.
        assertNotNull(s.categories("B", "A").categories("C", "B").editRefusal)
        assertNotNull(s.under("A", "B").under("B", "C").editRefusal)
        assertNotNull(s.never(s.key("A"), GraphRule.Kind.AntiSub, "B").categories("B", "A").editRefusal)
        // A list that says so of what is there already is refused too; what it does not name goes in.
        assertNotNull(s.categories("B", "A").let { it.never(it.key("A"), GraphRule.Kind.AntiSub, "B") }.editRefusal)
        assertEquals(null, s.categories("C", "B").editRefusal)
        assertEquals(null, s.never(s.key("C"), GraphRule.Kind.AntiCategory).categories("C", "A").editRefusal)
    }

    private fun SchedulerState.sport(vararg of: String): SchedulerState {
        val s = if (categories.any { it.title == "Sport" }) this else then(SchedulerIntent.CreateCategory("Sport"))
        return of.fold(s) { at, t -> at.then(SchedulerIntent.SetElementCategories(at.key(t), ElementCategories.of(at, at.key(t)) + at.sportKey())) }
    }
    private fun SchedulerState.sportKey() = org.example.project.scheduler.domain.ElementTree.categoryKey(categories.single { it.title == "Sport" }.id)
    private fun SchedulerState.describe(kind: GraphRule.Kind, element: String, what: GraphRule.Kind, vararg of: String) =
        then(SchedulerIntent.SetGraphRules(GraphRules.described(kind, element), what, of.toList()))

    /** *"a node can be referenced by elements, but can also have lists for ascendants or descendant it must or must not have"*. */
    @Test
    fun a_list_refuses_what_it_describes() {
        val s = created("A", "B", "C", "X").sport("A").let { it.describe(GraphRule.Kind.AntiCategory, it.key("C"), GraphRule.Kind.OnlyUnder, it.sportKey()) }
        assertEquals(1, s.graphRules.size)
        assertNotNull(s.categories("C", "A").editRefusal)
        assertNotNull(s.categories("B", "A").categories("C", "B").editRefusal)
        val under = s.categories("C", "B")
        assertEquals(null, under.editRefusal)
        // What gets the category is refused above C from then on, by the edit that gives it.
        assertNotNull(under.sport("B").editRefusal)
        // All of it holds: with X below it too.
        val both = s.describe(GraphRule.Kind.AntiCategory, s.key("C"), GraphRule.Kind.OnlyOver, s.key("X"))
        assertEquals(null, both.categories("C", "A").editRefusal)
        assertNotNull(both.categories("X", "A").categories("C", "A").editRefusal)
        assertNotNull(both.categories("C", "A").categories("X", "A").editRefusal)
        // By the other list.
        val below = created("A", "B", "C").sport("B").let { it.describe(GraphRule.Kind.AntiSub, it.key("A"), GraphRule.Kind.OnlyUnder, it.sportKey()) }
        assertNotNull(below.then(SchedulerIntent.SetElementCategories(below.key("B"), listOf(below.key("A"), below.sportKey()))).editRefusal)
        assertNotNull(below.categories("B", "A").sport("B").editRefusal)
        assertEquals(null, below.categories("C", "A").editRefusal)
        // Without a characteristic it describes nothing.
        assertEquals(null, below.describe(GraphRule.Kind.AntiSub, below.key("A"), GraphRule.Kind.OnlyUnder).categories("B", "A").editRefusal)
    }

    /** Written one list at a time: what is there already is said, not refused, and no other edit is for it. */
    @Test
    fun a_description_is_written_whatever_is_there() {
        val there = created("A", "B", "C").sport("A").categories("C", "A")
        val s = there.describe(GraphRule.Kind.AntiCategory, there.key("C"), GraphRule.Kind.OnlyUnder, there.sportKey())
        assertEquals(null, s.editRefusal)
        assertEquals(1, s.graphRules.size)
        assertEquals(listOf(s.key("A")), GraphRules.brokenOf(s, GraphRule.Kind.AntiCategory, s.key("C")))
        assertEquals(null, s.categories("B", "A").editRefusal)
        // Every characteristic can be given, in any order, and taken out.
        for (what in GraphRules.CHARACTERISTICS) {
            val one = there.describe(GraphRule.Kind.AntiCategory, there.key("C"), what, there.key("B"))
            assertEquals(null, one.editRefusal, what.name)
            assertEquals(1, one.graphRules.size, what.name)
            assertEquals(emptyList(), one.describe(GraphRule.Kind.AntiCategory, one.key("C"), what).graphRules)
        }
    }

    @Test
    fun a_sub_list_has_none_of_those_it_describes_in_between() {
        val named = asWritten().sport()
        val list = named.listId("A")
        val s = named.describe(GraphRule.Kind.MidNode, list, GraphRule.Kind.OnlyUnder, named.sportKey())
        assertEquals(asWritten().hosts(), s.hosts())
        // D and E get the category: they no longer stand between, and the plan is another.
        val after = s.sport("D", "E")
        assertEquals(example().hosts(), after.hosts())
        assertTrue(SchedulerDomain.schedulingSignature(after) != SchedulerDomain.schedulingSignature(named.sport("D", "E")))
        assertEquals(example().hosts(), named.sport("D").let { it.describe(GraphRule.Kind.AntiCategory, it.key("A"), GraphRule.Kind.OnlyUnder, it.sportKey()) }.hosts())
        // Stored, and undone.
        val read = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(after)))
        assertEquals(after.graphRules, read.graphRules)
        assertEquals(after.hosts(), read.hosts())
        assertEquals(emptyList(), s.then(SchedulerIntent.Undo).graphRules)
        assertEquals(s.graphRules, s.then(SchedulerIntent.Undo, SchedulerIntent.Redo).graphRules)
    }

    @Test
    fun the_lists_are_stored_undone_merged_and_absent_in_what_was_written_before() {
        val none = asWritten()
        val s = example().let { it.never(it.key("A"), GraphRule.Kind.AntiCategory, "B", "C") }
        val written = SchedulerStateCodec.encode(s)
        assertEquals(s.graphRules, assertNotNull(SchedulerStateCodec.decode(written)).graphRules)
        assertEquals(emptyList(), assertNotNull(SchedulerStateCodec.decode(written.replace(Regex(""","graphRules":\[[^]]*]"""), "").also { assertTrue(it != written) })).graphRules)
        assertEquals(none.graphRules, s.then(SchedulerIntent.Undo, SchedulerIntent.Undo).graphRules)
        assertEquals(s.graphRules.toSet(), s.then(SchedulerIntent.Undo, SchedulerIntent.Undo, SchedulerIntent.Redo, SchedulerIntent.Redo).graphRules.toSet())
        val (one, two) = none.never(none.key("A"), GraphRule.Kind.AntiCategory, "B") to none.never(none.key("A"), GraphRule.Kind.AntiCategory, "C")
        val merged = org.example.project.scheduler.sync.SnapshotMerge.merge(SchedulerStateCodec.encodeSnapshot(none), SchedulerStateCodec.encodeSnapshot(one), SchedulerStateCodec.encodeSnapshot(two))!!
        assertEquals(setOf(none.key("B"), none.key("C")), assertNotNull(SchedulerStateCodec.decodeSnapshot(merged)).graphRules.map { it.other }.toSet())
    }

    @Test
    fun the_example() {
        val s = example()
        assertEquals(mapOf(setOf("D", "E") to setOf("A", "B", "C")), s.hosts())
        for ((t, share) in listOf("A" to 0.4, "B" to 0.3, "C" to 0.3, "D" to 0.5, "E" to 0.5, "F" to 0.1)) assertEquals(share, s.of(t), 1e-9, t)
        // F with no priority of its own: what D has under A.
        val free = s.then(SchedulerIntent.ClearCategoryPriority(s.id("F"), s.id("main")))
        assertEquals(0.5 * 0.4, free.of("F"), 1e-9)
        // D and E may still be there during C.
        for (t in listOf("D", "E")) assertTrue(!TreeConstraints.apart(s, s.id(t), s.id("C")))
    }

    @Test
    fun the_category_tree_shows_it() {
        val s = example()
        val tree = SearchDomain.categoryTreeOf(s, SearchDomain.resolve(s, listOf("main", "A", "B", "C", "D", "E", "F").map { s.key(it) }))
        fun lines(row: SearchDomain.Result, depth: Int): List<String> =
            listOf("  ".repeat(depth) + row.name) + tree.rowsOf[SearchDomain.nodeKeyOf(row)].orEmpty().flatMap { lines(it, depth + 1) }
        assertEquals(
            listOf("Task trees", "  main", "    A", "      D", "        F", "      E", "    B", "      D", "      E", "    C", "      D", "      E"),
            tree.roots.flatMap { lines(it, 0) },
        )
    }

    /** Relative to one of the places its category stands in: what it has there, over what that one has. */
    @Test
    fun a_priority_relative_to_an_ascendant_is_read_on_the_paths_from_it() {
        val s = created("X", "Y", "P", "Q", "T").under("main", "X", "Y").under("X", "P", "Q").under("Y", "P").categories("T", "P")
        val priorities = SchedulerDomain.absoluteTaskPriorities(s)
        fun of(to: String) = TaskLanes.relativePriority(s, priorities, s.id("T"), s.id(to))
        assertEquals(listOf(0.75, 1.0, 0.5, 1.0, 0.0), listOf("main", "P", "X", "Y", "Q").map { kotlin.math.round(of(it) * 1e9) / 1e9 })
    }

    /** No DAG has two tasks each above the other: refused (user 2027-01-02); where two devices made it, the link that closes the loop counts for nothing. */
    @Test
    fun two_tasks_that_are_each_a_category_of_the_other() {
        val (a, b) = created("A", "B").let { it.categories("A", "main", "B") to it.categories("B", "A") }
        for (refused in listOf(a.categories("B", "A"), b.categories("A", "main", "B"))) assertTrue("impossible" in refused.editRefusal!!.why)
        for (s in listOf(a.copy(elementCategories = a.elementCategories + b.elementCategories), a.copy(elementCategories = b.elementCategories + a.elementCategories))) {
            assertEquals(1.0, s.of("A"), 1e-9)
            assertEquals(1.0, s.of("B"), 1e-9)
            assertEquals(setOf(s.id("B")), SchedulerDomain.schedulableLeaves(s).toSet())
        }
    }

    /** Where a pinned task is under one that is not, that one has what it takes of their parent. */
    @Test
    fun what_is_pinned_below_is_taken_first() {
        val s = listOf("X", "Y").fold(created("X", "Y", "Z")) { s, t -> s.categories(t, "main") }.categories("Z", "X").pin("Z", 0.6).subList("X", "Y")
        assertEquals(0.8, s.of("X"), 1e-9)
        assertEquals(0.2, s.of("Y"), 1e-9)
        assertEquals(0.6, s.of("Z"), 1e-9)
    }

    /** Two groups, one on every branch of the other: the fewest rows, then the highest priorities, the lowest first. */
    @Test
    fun against_every_dag_of_two_groups() {
        val r = Random(5)
        var several = 0
        repeat(120) { round ->
            val (n, m) = r.nextInt(2, 5) to r.nextInt(2, 4)
            val (first, second) = (0 until n).map { "a$it" } to (0 until m).map { "b$it" }
            var s = (first + second).fold(created(*(first + second).toTypedArray())) { s, t -> s.categories(t, "main") }
            for (g in listOf(first, second)) {
                var left = 10
                for (t in g) if (r.nextInt(3) > 0 && left > 1) { val p = r.nextInt(1, left); left -= p; s = s.pin(t, p / 10.0) }
            }
            s = s.subList(*first.toTypedArray()).subList(*second.toTypedArray())
            val pins = s.categoryPriorities.associate { s.tasks.getValue(it.task).title to it.share }
            fun shared(g: List<String>, room: Double): Map<String, Double>? {
                val need = g.sumOf { pins[it] ?: 0.0 }
                val free = g.filter { it !in pins }
                if (if (free.isEmpty()) need > room + 1e-9 else need >= room - 1e-9) return null
                return g.associateWith { pins[it] ?: ((room - need) / free.size) }
            }
            class Dag(val rows: Int, val low: List<Double>)
            val all = listOf(first to second, second to first).flatMap { (top, low) ->
                val of = shared(top, 1.0) ?: return@flatMap emptyList()
                listOfNotNull(shared(low, of.values.sum())?.let { Dag(top.size + low.size * top.size, (of.values + it.values).sorted()) })
            }
            if (all.isEmpty()) return@repeat assertEquals(emptyMap(), s.hosts(), "round $round")
            val rows = all.minOf { it.rows }
            val best = all.filter { it.rows == rows }.map { it.low }.reduce { a, b -> a.zip(b).firstOrNull { (x, y) -> abs(x - y) > 1e-9 }.let { if (it == null || it.first > it.second) a else b } }
            val found = (first + second).map { s.of(it) }.sorted()
            val on = s.hosts().entries.single()
            assertEquals(rows, n + m - on.key.size + on.key.size * on.value.size, "round $round: ${s.hosts()} $pins")
            for ((a, b) in found.zip(best)) assertEquals(b, a, 1e-9, "round $round: $found, not $best ($pins)")
            if (on.value.size > 1) several++
        }
        assertTrue(several > 5, "$several rounds under several hosts")
    }

    /** Whatever the account: the same DAG each time, no parent given more than it has, and the light search kept to its steps. */
    @Test
    fun whatever_the_account() {
        val names = ('A'..'L').map { it.toString() }
        repeat(40) { seed ->
            val r = Random(seed)
            var s = created(*names.toTypedArray())
            for ((i, t) in names.withIndex()) s = s.categories(t, *(names.take(i).filter { r.nextInt(5) == 0 }.take(2).ifEmpty { listOf("main") }).toTypedArray())
            names.shuffled(r).chunked(3).take(3).forEach { s = s.subList(*it.toTypedArray()) }
            for (t in names) if (r.nextInt(5) == 0) s = s.pin(t, r.nextInt(1, 4) / 10.0)
            val p = SchedulerDomain.absoluteTaskPriorities(s)
            assertTrue(p.values.all { it.isFinite() && it >= 0.0 && it <= 1.0 + 1e-9 }, "seed $seed: $p")
            val under = assertNotNull(TaskLanes.underOf(s))
            for ((g, on) in under.placement.hosts) {
                val given = under.directOf(g.parent).filter { under.group[it] == g.list }.sumOf { p[it] ?: 0.0 }
                assertTrue(on.isNotEmpty() && given <= on.sumOf { p.getValue(it) } + 1e-6, "seed $seed: $g on $on given $given")
                assertTrue(on.none { it in under.groupOf(g.parent, g.list) }, "seed $seed: $g on $on")
            }
            val again = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(s)))
            assertEquals(under.placement.hosts, TaskLanes.underOf(again)!!.placement.hosts, "seed $seed")
        }
    }

    @Test
    fun one_more_round_is_asked_only_where_it_can_find_another() {
        val s = example()
        assertTrue(!TaskDag.canGoOn(s))
        assertEquals(s, s.then(SchedulerIntent.AnotherDagRound))
        // Eight pairs, on a slow device's few steps.
        val names = (0 until 16).map { "t$it" }
        var many = names.fold(created(*names.toTypedArray())) { a, t -> a.categories(t, "main") }
        names.chunked(2).forEach { many = many.subList(*it.toTypedArray()) }
        many = many.copy(planResources = 0.0001)
        assertTrue(TaskDag.canGoOn(many))
        val next = many.then(SchedulerIntent.AnotherDagRound)
        assertEquals(1, TaskDag.roundOf(next))
        assertEquals(0, TaskDag.roundOf(next.then(SchedulerIntent.Undo)))
        assertEquals(1, TaskDag.roundOf(assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(next)))))
        assertEquals(ElementCategories.inCategoryTree(many), ElementCategories.inCategoryTree(next) - TaskDag.ROUND)
        fun lowest(s: SchedulerState) = names.minOf { s.of(it) }
        assertTrue(lowest(next) >= lowest(many) - 1e-9)
    }

    // ----- A task that arrives in the tree -----

    private fun SchedulerState.subListOf(title: String) = ElementCategories.subListIndex(this)[key(title)]
    private fun SchedulerState.cell(title: String, parent: String): CellId =
        cells.values.first { it.taskId == id(title) && SchedulerDomain.parentTaskIdOfList(this, it.parentListId) == id(parent) }.id

    @Test
    fun a_task_that_arrives_beside_others_joins_their_sub_list() {
        val s = created("A", "B", "P", "Q", "X", "Y").under("main", "P", "Q").under("P", "A", "B").under("Q", "X")
        assertTrue(s.subListOf("A") != null && s.subListOf("A") == s.subListOf("B"))
        assertTrue(s.subListOf("X") != null && s.subListOf("X") != s.subListOf("A"), "alone, one of its own")
        assertEquals(0.25, s.of("A"), 1e-9)
        assertTrue(TreeConstraints.apart(s, s.id("A"), s.id("B")))
        // It moves with the task, and back.
        val moved = s.copy(selection = s.cell("B", "P").let { org.example.project.scheduler.state.SchedulerSelection(main = it, selected = setOf(it)) }).then(SchedulerIntent.MoveSelectedCells(s.cell("X", "Q"), insertBefore = false))
        assertEquals(moved.subListOf("X"), moved.subListOf("B"))
        val undone = moved.then(SchedulerIntent.Undo)
        assertEquals(s.subListOf("A"), undone.subListOf("B"))
        assertEquals(moved.subListOf("X"), undone.then(SchedulerIntent.Redo).subListOf("B"))
        // One the user took out leaves the next one out too, and one in a sub-list of theirs stays in it.
        val out = s.then(SchedulerIntent.SetCategorySubList(listOf(s.key("A")), listOf(s.key("A")))).under("P", "Y")
        assertEquals(null, out.subListOf("Y"))
        val theirs = s.subList("A", "X").under("Q", "Y")
        assertEquals(s.key("A"), theirs.subListOf("A"))
        assertEquals(theirs.subListOf("X"), theirs.subListOf("Y"))
    }

    @Test
    fun a_task_added_under_a_second_parent_is_with_the_siblings_of_both() {
        val s = created("A", "B", "P", "Q", "X").under("main", "P", "Q").under("P", "A", "B").under("Q", "X").under("Q", "A")
        assertEquals(1, listOf("A", "B", "X").map { s.subListOf(it) }.distinct().size)
    }

    @Test
    fun the_parent_is_a_category() {
        val s = created("P", "Q", "A", "K").under("main", "P", "Q").under("P", "A").categories("K", "A")
        assertEquals(listOf(s.key("P")), ElementCategories.of(s, s.key("A")))
        val out = s.then(SchedulerIntent.SetElementCategories(s.key("A"), emptyList()))
        assertEquals(emptyList(), ElementCategories.of(out, s.key("A")))
        assertTrue(out.cells.values.none { it.taskId == s.id("A") && it.parentListId != s.rootListId })
        assertEquals(listOf(s.key("P")), ElementCategories.of(out.then(SchedulerIntent.Undo), s.key("A")))
        // Under several, it needs one of them: none is its category until the user says so.
        val two = s.under("Q", "A")
        assertEquals(emptyList(), ElementCategories.of(two, s.key("A")))
        // Nothing of it is stored.
        assertEquals(s.elementCategories.size, 1)
    }

    /** What the siblings make of themselves is read off the tree: a new task writes nothing of it, and what the user took out stays out. */
    @Test
    fun only_what_the_user_says_is_stored() {
        val s = created("A", "B", "P", "Q", "X", "Y").under("main", "P", "Q").under("P", "A", "B").under("Q", "X").under("Q", "A")
        assertEquals(emptyList(), SiblingsAsSubLists.stored(s))
        fun back(of: SchedulerState) = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(of)))
        assertEquals(s.categorySubLists.toSet(), back(s).categorySubLists.toSet())
        val out = s.then(SchedulerIntent.SetCategorySubList(listOf(s.key("P")), listOf(s.key("P")))).under("main", "Y")
        assertTrue(SiblingsAsSubLists.stored(out).isNotEmpty())
        assertEquals(out.categorySubLists.toSet(), back(out).categorySubLists.toSet())
        assertEquals(null, back(out).subListOf("Y"))
        val theirs = s.subList("P", "Q")
        assertEquals(theirs.categorySubLists.toSet(), back(theirs).categorySubLists.toSet())
        // Of tasks that have a parent as a category alone, nothing is said: they are in none.
        val loose = created("K", "L", "M")
        assertEquals(1, listOf("main", "K", "L", "M").map { loose.subListOf(it) }.distinct().size, "no one's children are kept apart from the trees")
        val put = loose.categories("K", "main").categories("L", "main")
        assertEquals(listOf(null, null), listOf("K", "L").map { put.subListOf(it) })
        assertEquals(emptyList(), SiblingsAsSubLists.stored(put))
        assertEquals(put.subListOf("M"), put.categories("K").subListOf("K"))
    }

    /** An account of one group under each parent, as every account written before is: the priorities it had. */
    @Test
    fun an_account_of_single_groups_is_not_touched() {
        val s = created("P", "Q", "A", "B", "X").under("main", "P", "Q").under("P", "A", "B").under("Q", "X")
        val plain = s.copy(categorySubLists = emptyList())
        assertEquals(SchedulerDomain.absoluteTaskPriorities(plain), SchedulerDomain.absoluteTaskPriorities(s))
        assertEquals(emptyMap(), s.hosts())
        val converted = SiblingsAsSubLists.of(plain)
        fun parts(of: SchedulerState) = of.categorySubLists.groupBy(CategorySubListMember::list) { it.element }.values.map { it.toSet() }.toSet()
        assertEquals(parts(s), parts(converted))
    }
}
