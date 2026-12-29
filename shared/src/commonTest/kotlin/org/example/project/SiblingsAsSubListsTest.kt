package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.CategorySubListMember
import org.example.project.scheduler.domain.ContextDomain
import org.example.project.scheduler.domain.ElementCategories
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SiblingsAsSubLists
import org.example.project.scheduler.domain.TreeConstraints
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.SnapshotMerge

private const val NOW = 1_800_000_000_000L
private const val HOUR = 3_600_000L

/** User 2026-12-28: only a category sub-list keeps tasks apart, and the siblings an account had until then are made one. */
class SiblingsAsSubListsTest {
    private fun SchedulerState.then(vararg intents: SchedulerIntent) = intents.fold(this) { s, i -> SchedulerReducer.reduce(s, i) }
    private fun SchedulerState.id(title: String): TaskId = tasks.values.first { it.title == title }.id
    private fun SchedulerState.key(title: String) = SearchDomain.taskKey(id(title))
    private fun SchedulerState.cell(title: String): CellId = cells.values.first { it.taskId == id(title) && it.parentListId != rootListId }.id
    private fun SchedulerState.apart(a: String, b: String) = TreeConstraints.apart(this, id(a), id(b))
    private fun SchedulerState.under(parent: String, vararg kids: String) = kids.fold(this) { s, k -> s.then(SchedulerIntent.AddTaskPath(s.id(k), s.id(parent))) }

    /** main{Work{Read, Write}, Home{Cook, Clean}, Rest}, in no sub-list. */
    private fun account(): SchedulerState {
        val s = listOf("main", "Work", "Home", "Rest", "Read", "Write", "Cook", "Clean").fold(SchedulerState.empty()) { s, t -> s.then(SchedulerIntent.CreateTask(t)) }
        val main = s.cells.values.first { it.taskId == s.id("main") }
        return s.then(SchedulerIntent.SetPriorityWeight(main.id, 0, 1.0)).under("main", "Work", "Home", "Rest").under("Work", "Read", "Write").under("Home", "Cook", "Clean").copy(categorySubLists = emptyList())
    }

    /** What a build before 2026-12-29 wrote of it: nothing of the tasks in no sub-list. */
    private fun before(s: SchedulerState): String {
        val encoded = SchedulerStateCodec.encode(s)
        val row = Regex("""\{"element":"[^"]*","list":"out/[^"]*"},?""")
        assertTrue(row.containsMatchIn(encoded), "they are written")
        return encoded.replace(row, "").replace("},]", "}]")
    }
    private fun loaded(s: SchedulerState): SchedulerState = assertNotNull(SchedulerStateCodec.decode(before(s)))

    private fun fill(s: SchedulerState) = SchedulerDomain.fillSchedule(s, NOW, TimeZone.UTC, horizonMillis = NOW + 48 * HOUR)
    private fun List<TaskPanel>.lines() = filter { it.taskId != null }.map { Triple(it.taskId, it.startEpochMillis, it.endEpochMillis) }

    @Test
    fun siblings_in_no_sub_list_can_overlap() {
        val s = account()
        for ((a, b) in listOf("Read" to "Write", "Work" to "Rest", "Read" to "Cook")) assertTrue(!s.apart(a, b) && !s.apart(b, a), "$a $b")
        // A sub-list keeps apart its own, and what is under them.
        val listed = s.then(SchedulerIntent.SetCategorySubList(listOf(s.key("Work")), listOf(s.key("Work"), s.key("Home"))))
        for ((a, b) in listOf("Work" to "Home", "Read" to "Cook", "Work" to "Clean")) assertTrue(listed.apart(a, b) && listed.apart(b, a), "$a $b")
        for ((a, b) in listOf("Read" to "Write", "Cook" to "Clean", "Rest" to "Read", "Work" to "Read")) assertTrue(!listed.apart(a, b) && !listed.apart(b, a), "$a $b")
    }

    @Test
    fun an_account_written_before_keeps_its_siblings_apart_and_its_calendar() {
        val s = account()
        val back = loaded(s)
        for ((a, b) in listOf("Read" to "Write", "Work" to "Rest", "Read" to "Cook", "Rest" to "Clean")) assertTrue(back.apart(a, b) && back.apart(b, a), "$a $b")
        assertTrue(!back.apart("Work", "Read"))
        assertEquals(setOf(s.key("Read"), s.key("Write")), back.categorySubLists.filter { it.list == ElementCategories.subListIndex(back)[s.key("Read")] }.map { it.element }.toSet())
        assertEquals(SchedulerDomain.absoluteTaskPriorities(s), SchedulerDomain.absoluteTaskPriorities(back))
        assertEquals(fill(s).lines(), fill(back).lines())
        // Nothing of it in the category tree.
        assertEquals(emptyMap(), ElementCategories.inCategoryTree(back))
    }

    /** The rows in any order: every task that has a sibling is in a sub-list, with all of its own. */
    @Test
    fun whatever_the_order_of_the_rows() {
        val names = ('A'..'N').map { it.toString() }
        repeat(20) { seed ->
            val r = kotlin.random.Random(seed)
            var s = (listOf("main") + names).fold(SchedulerState.empty()) { s, t -> s.then(SchedulerIntent.CreateTask(t)) }
            val parentOf = names.withIndex().associate { (i, t) -> t to if (i < 2 || r.nextInt(3) == 0) "main" else names[r.nextInt(i)] }
            for (t in names.shuffled(r)) s = s.under(parentOf.getValue(t), t)
            val index = ElementCategories.subListIndex(SiblingsAsSubLists.of(s.copy(categorySubLists = emptyList())))
            for (a in names) for (b in names) if (a != b) {
                assertEquals(parentOf[a] == parentOf[b], index[s.key(a)] != null && index[s.key(a)] == index[s.key(b)], "seed $seed: $a $b")
            }
            assertTrue(names.all { s.key(it) in index })
        }
    }

    @Test
    fun it_is_done_once() {
        val back = loaded(account())
        val taken = back.then(SchedulerIntent.SetCategorySubList(listOf(back.key("Read")), listOf(back.key("Read"))))
        assertTrue(!taken.apart("Read", "Write"))
        val again = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(taken)))
        assertEquals(taken.categorySubLists.toSet(), again.categorySubLists.toSet())
        // Nor for an account made since.
        assertEquals(emptyList(), SchedulerStateCodec.decode(SchedulerStateCodec.encode(account()))!!.categorySubLists)
        // A sub-list the user had is left as it is.
        val s = account()
        val had = s.then(SchedulerIntent.SetCategorySubList(listOf(s.key("Work")), listOf(s.key("Work"), s.key("Home"))))
        val kept = loaded(had)
        assertTrue(kept.categorySubLists.containsAll(had.categorySubLists))
        assertTrue(kept.key("Rest") !in ElementCategories.subListIndex(kept))
    }

    @Test
    fun a_task_under_two_parents_is_with_the_siblings_of_both() {
        val s = account().under("Home", "Read").copy(categorySubLists = emptyList())
        val back = loaded(s)
        for ((a, b) in listOf("Read" to "Write", "Read" to "Cook", "Write" to "Clean")) assertTrue(back.apart(a, b), "$a $b")
        assertEquals(mapOf(s.id("Read") to setOf(s.id("Work"), s.id("Home"))), SiblingsAsSubLists.underSeveral(back))
        assertEquals(fill(s).lines(), fill(back).lines())
    }

    /** A task beside its parent's own parent's children, by a second place: the two levels are one sub-list, and all are kept apart as before. */
    @Test
    fun levels_joined_by_a_task_under_both_are_kept_apart_as_before() {
        val s = account().under("main", "Read").copy(categorySubLists = emptyList())
        val back = loaded(s)
        val index = ElementCategories.subListIndex(back)
        assertEquals(index[s.key("Write")], index[s.key("Work")])
        for ((a, b) in listOf("Write" to "Rest", "Write" to "Cook", "Read" to "Write", "Read" to "Home", "Work" to "Home")) assertTrue(back.apart(a, b) && back.apart(b, a), "$a $b")
        assertTrue(!back.apart("Work", "Write") && !back.apart("Work", "Read"))
    }

    /** Another device that has it already, where the user has taken a task out: read off what both had, that alone is a change. */
    @Test
    fun what_the_user_took_out_elsewhere_is_not_put_back_by_a_device_that_comes_to_it() {
        val base = loaded(account())
        val there = base.then(SchedulerIntent.SetCategorySubList(listOf(base.key("Read")), listOf(base.key("Read"))))
        val old = SchedulerStateCodec.encodeSnapshot(account()).let { it.copy(statePayload = before(account())) }
        val merged = assertNotNull(SnapshotMerge.merge(old, old, SchedulerStateCodec.encodeSnapshot(there)))
        val state = assertNotNull(SchedulerStateCodec.decodeSnapshot(merged))
        assertTrue(!state.apart("Read", "Write"))
        assertTrue(state.apart("Cook", "Clean"))
    }

    @Test
    fun tasks_in_no_sub_list_are_there_together_where_their_parts_do_not_fit() {
        fun planned(b: Double, c: Double): Pair<SchedulerState, List<TaskPanel>> {
            var s = listOf("main", "B", "C").fold(SchedulerState.empty()) { s, t -> s.then(SchedulerIntent.CreateTask(t)) }
            s = s.then(SchedulerIntent.SetPriorityWeight(s.cells.values.first { it.taskId == s.id("main") }.id, 0, 1.0))
            for ((t, share) in listOf("B" to b, "C" to c)) {
                s = s.then(SchedulerIntent.SetElementCategories(s.key(t), listOf(s.key("main"))), SchedulerIntent.SetRelativePriority(s.id(t), s.id("main"), share))
            }
            return s to fill(s)
        }
        fun both(s: SchedulerState, panels: List<TaskPanel>): Long {
            val (b, c) = listOf("B", "C").map { t -> panels.filter { it.taskId == s.id(t) } }
            return b.sumOf { x -> c.sumOf { y -> (minOf(x.endEpochMillis, y.endEpochMillis) - maxOf(x.startEpochMillis, y.startEpochMillis)).coerceAtLeast(0L) } }
        }
        val (fits, one) = planned(0.5, 0.5)
        assertEquals(0L, both(fits, one))
        val (more, two) = planned(0.8, 0.7)
        assertTrue(both(more, two) > 5 * HOUR)
        val listed = more.then(SchedulerIntent.SetCategorySubList(listOf(more.key("B")), listOf(more.key("B"), more.key("C"))))
        assertEquals(0L, both(listed, fill(listed)))
    }

    @Test
    fun the_row_menu_puts_tasks_one_at_a_time() {
        val s = account()
        val beside = assertNotNull(ElementCategories.oneAtATime(s, listOf(s.cell("Work"))))
        val all = s.then(beside)
        assertTrue(all.apart("Work", "Rest") && all.apart("Home", "Rest"))
        assertNull(ElementCategories.oneAtATime(all, listOf(s.cell("Work"))), "nothing is left to do")
        assertEquals(s.categorySubLists, all.then(SchedulerIntent.Undo).categorySubLists)
        // Two selected: these alone. A third joins them.
        val two = s.then(assertNotNull(ElementCategories.oneAtATime(s, listOf(s.cell("Work"), s.cell("Home")))))
        assertTrue(two.apart("Work", "Home") && !two.apart("Work", "Rest"))
        assertTrue(two.then(assertNotNull(ElementCategories.oneAtATime(two, listOf(s.cell("Rest"))))).apart("Work", "Rest"))
        // Of two sub-lists: neither is taken apart.
        val lists = listOf("Read", "Write").map { CategorySubListMember(s.key(it), "a") } + listOf("Cook", "Clean").map { CategorySubListMember(s.key(it), "b") }
        assertNull(ElementCategories.oneAtATime(s.copy(categorySubLists = lists), listOf(s.cell("Read"), s.cell("Cook"))))
    }

    @Test
    fun a_row_menu_kept_by_an_older_build_has_the_new_entry() {
        val now = ContextDomain.ROW_MENU_ENTRIES
        val before = now - setOf(ContextDomain.HIDE_ROW_ENTRY, ContextDomain.MOVE_UP_ENTRY, ContextDomain.MOVE_DOWN_ENTRY, ContextDomain.SHOW_ROWS_ENTRY)
        for (older in listOf(before, before - ContextDomain.DAG_ROUND_ENTRY, before - setOf(ContextDomain.ONE_AT_A_TIME_ENTRY, ContextDomain.DAG_ROUND_ENTRY))) {
            assertEquals(now, ContextDomain.healedMenuEntries("task cell menu", older))
        }
        assertEquals(now.size, now.distinct().size)
    }
}
