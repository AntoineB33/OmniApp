package org.example.project

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.RuleProgram
import org.example.project.scheduler.domain.ElementCategories
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.TaskLanes
import org.example.project.scheduler.domain.TreeConstraints
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

private const val NOW = 1_800_000_000_000L
private const val HOUR = 3_600_000L

/** `docs/general/directed graph.md`: the tasks on the line at the same time, from their categories and sub-lists alone. */
class TaskLanesTest {
    private fun SchedulerState.then(vararg intents: SchedulerIntent) = intents.fold(this) { s, i -> SchedulerReducer.reduce(s, i) }
    private fun SchedulerState.id(title: String): TaskId = tasks.values.first { it.title == title }.id
    private fun SchedulerState.key(title: String) = SearchDomain.taskKey(id(title))

    private fun created(vararg titles: String): SchedulerState {
        val s = SchedulerState.empty().then(*titles.map { SchedulerIntent.CreateTask(it) }.toTypedArray())
        val main = s.cells.values.first { it.taskId == s.id("main tree") }
        return s.then(SchedulerIntent.SetPriorityWeight(main.id, 0, 1.0))
    }

    private fun SchedulerState.categories(title: String, vararg of: String) = then(SchedulerIntent.SetElementCategories(key(title), of.map { key(it) }))
    private fun SchedulerState.subList(vararg of: String) = then(SchedulerIntent.SetCategorySubList(listOf(key(of.first())), of.map { key(it) }))
    private fun SchedulerState.priority(title: String, share: Double, to: String = "main tree") = then(SchedulerIntent.SetRelativePriority(id(title), id(to), share))

    /** The document's example, in its own order: the tasks, five priorities, the categories, the two sub-lists. */
    private fun example(): SchedulerState =
        created("main tree", "A", "B", "C", "D", "E", "F")
            .priority("A", 0.4).priority("B", 0.3).priority("C", 0.3).priority("D", 0.5).priority("F", 0.1)
            .categories("A", "main tree").categories("B", "main tree").categories("C", "main tree").categories("D", "main tree").categories("E", "main tree")
            .categories("F", "A", "D")
            .subList("A", "B", "C").subList("E", "D")

    private fun fill(s: SchedulerState, hours: Long = 96, now: Long = NOW, keep: Long? = null) =
        SchedulerDomain.fillSchedule(s, now, TimeZone.UTC, horizonMillis = now + hours * HOUR, keepExistingUntilMillis = keep)

    private fun where(panels: List<TaskPanel>, id: TaskId) =
        SchedulerDomain.mergeOccupied(panels.filter { it.taskId == id && !it.isRestrictivePeriod }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) })

    private fun List<TaskTimeRange>.length() = sumOf { it.endEpochMillis - it.startEpochMillis }

    private fun assertInside(s: SchedulerState, panels: List<TaskPanel>, a: String, vararg of: String) {
        val outside = SchedulerDomain.subtractRegions(where(panels, s.id(a)), SchedulerDomain.mergeOccupied(of.flatMap { where(panels, s.id(it)) }))
        assertEquals(emptyList(), outside, "$a -> ${of.joinToString(" or ")}")
    }

    private fun assertApart(s: SchedulerState, panels: List<TaskPanel>, a: String, b: String) =
        assertEquals(emptyList(), SchedulerDomain.intersectRegions(where(panels, s.id(a)), where(panels, s.id(b))), "$a -> no $b")

    private fun assertExampleHolds(s: SchedulerState, panels: List<TaskPanel>) {
        assertInside(s, panels, "D", "A", "B", "C")
        assertInside(s, panels, "E", "A", "B", "C")
        for ((a, b) in listOf("D" to "E", "A" to "B", "A" to "C", "B" to "C")) assertApart(s, panels, a, b)
        assertInside(s, panels, "F", "A")
        assertInside(s, panels, "F", "D")
    }

    @Test
    fun the_priorities_of_the_example() {
        val s = example()
        val p = SchedulerDomain.absoluteTaskPriorities(s)
        for ((t, share) in listOf("main tree" to 1.0, "A" to 0.4, "B" to 0.3, "C" to 0.3, "D" to 0.5, "E" to 0.5, "F" to 0.1)) assertEquals(share, p[s.id(t)] ?: 0.0, 1e-9, t)
    }

    @Test
    fun the_schedule_of_the_example() {
        val s = example()
        val panels = fill(s)
        assertExampleHolds(s, panels)
        val main = listOf("A", "B", "C").sumOf { where(panels, s.id(it)).length() }.toDouble()
        assertTrue(main > 40 * HOUR)
        val shares = listOf("A" to 0.4, "B" to 0.3, "C" to 0.3, "D" to 0.5, "E" to 0.5, "F" to 0.1).map { (t, share) -> Triple(t, share, where(panels, s.id(t)).length() / main) }
        println(shares)
        for ((t, share, got) in shares) assertTrue(abs(got - share) < 0.06, "$t: $got of the time, not $share ($shares)")
        // The main tree is on the line by its tasks: it has none of its own.
        assertEquals(emptyList(), where(panels, s.id("main tree")))
        assertTrue(panels.map { it.id }.let { it.size == it.toSet().size })
    }

    @Test
    fun it_goes_on_as_the_plan_does() {
        var s = example()
        s = s.copy(panels = fill(s, 24))
        // An extension keeps what was laid over the plan.
        val longer = s.copy(panels = fill(s, 48, keep = NOW + 24 * HOUR))
        assertExampleHolds(s, longer.panels)
        fun laid(p: List<TaskPanel>, until: Long) = listOf("A", "D", "E", "F").map { t -> SchedulerDomain.intersectRegions(where(p, s.id(t)), listOf(TaskTimeRange(NOW, until))) }
        assertEquals(laid(s.panels, NOW + 20 * HOUR), laid(longer.panels, NOW + 20 * HOUR))
        // What went by is recorded, of each that was there.
        val later = NOW + 10 * HOUR
        val gone = s.then(SchedulerIntent.AdvanceSchedule(later))
        for (t in listOf("A", "B", "C", "D", "E")) {
            val lived = SchedulerDomain.mergeOccupied(SchedulerDomain.pastPeriodsForTask(gone, s.id(t), later))
            assertEquals(SchedulerDomain.intersectRegions(where(s.panels, s.id(t)), listOf(TaskTimeRange(NOW, later))).length(), lived.length(), t)
        }
        // Planned again from there, what is under way included.
        assertExampleHolds(gone, fill(gone, 24, now = later).filter { it.startEpochMillis >= later })
        // The task to do now is the plan's own, and the plan handed on is it alone.
        for (at in 0 until 24) assertTrue(SchedulerDomain.taskAtNowLine(s, NOW + at * HOUR).let { it == null || it in listOf("A", "B", "C").map { s.id(it) } })
        assertTrue(SchedulerDomain.planInForce(s, NOW).all { it.taskId in listOf("A", "B", "C").map { s.id(it) } })
        assertTrue(RuleProgram.compile(s.panels).segments.mapNotNull { it.panel?.taskId }.all { it in listOf("A", "B", "C").map { s.id(it) } })
    }

    @Test
    fun what_was_under_way_is_kept_when_its_categories_go() {
        var s = example()
        s = s.copy(panels = fill(s, 24))
        val d = where(s.panels, s.id("D")).first()
        val at = d.startEpochMillis + 10 * 60_000L
        val without = s.copy(elementCategories = emptyList(), categorySubLists = emptyList())
        val panels = fill(without, 24, now = at)
        assertTrue(where(panels, s.id("D")).any { it.startEpochMillis == d.startEpochMillis && it.endEpochMillis == at })
    }

    @Test
    fun a_block_of_the_users_leaves_the_others_their_place() {
        val s = example()
        val pin = TaskPanel("pin/0", s.id("F"), "F", NOW + 2 * HOUR, NOW + 4 * HOUR, pinned = true, auto = false)
        val panels = fill(s.copy(panels = listOf(pin)), 24)
        assertExampleHolds(s, panels)
        val block = listOf(TaskTimeRange(NOW + 2 * HOUR, NOW + 4 * HOUR))
        for (t in listOf("A", "D")) assertTrue(SchedulerDomain.intersectRegions(where(panels, s.id(t)), block).length() > HOUR, t)
    }

    @Test
    fun asked_to_start_now_it_starts_with_what_it_needs() {
        val s = example()
        for (t in listOf("D", "E", "F", "C")) {
            val panels = fill(s.copy(forcedStart = org.example.project.scheduler.model.ForcedTaskStart(s.id(t), NOW)), 12)
            assertExampleHolds(s, panels)
            assertEquals(NOW, where(panels, s.id(t)).firstOrNull()?.startEpochMillis, t)
        }
    }

    @Test
    fun a_rule_of_the_users_on_one_of_them_holds() {
        for (rule in listOf("- \"A\" → no \"D\"", "- \"D\" → no \"B\"", "- \"A\" → no \"D\" on [r, r + 30min]", "- \"D\" → no \"B\" on [r, r + 30min]")) {
            val s = example().then(SchedulerIntent.SetUserRules(rule))
            assertTrue(s.userRules.isNotBlank(), rule)
            val panels = fill(s, 48)
            assertExampleHolds(s, panels)
            val (a, b) = if ("B" in rule) "D" to "B" else "A" to "D"
            // (`r` is the end of a run)
            val barred = where(panels, s.id(a)).map { if ("on [r" in rule) TaskTimeRange(it.endEpochMillis, it.endEpochMillis + HOUR / 2) else it }
            val met = SchedulerDomain.intersectRegions(where(panels, s.id(b)), SchedulerDomain.mergeOccupied(barred))
            assertEquals(emptyList(), met, rule)
            println(rule + ": " + listOf("A", "B", "C", "D", "E", "F").map { it to where(panels, s.id(it)).length() / 60_000 })
            assertTrue(where(panels, s.id("D")).length() > HOUR, rule)
        }
    }

    /** A sub-list of several nodes is laid over any of them, not only where they all are: these two never are together. */
    @Test
    fun a_sub_list_of_several_nodes_is_laid_over_either() {
        var s = created("main tree", "P", "Q", "R", "X", "Y")
        for (t in listOf("P", "Q", "R")) s = s.categories(t, "main tree")
        s = s.subList("P", "Q", "R").subList("X", "Y")
        s = s.then(SchedulerIntent.SetSubListNodes(ElementCategories.subListIndex(s).getValue(s.key("X")), listOf(s.key("P"), s.key("Q")))).priority("X", 0.2).priority("Y", 0.2)
        val panels = fill(s)
        val nodes = SchedulerDomain.mergeOccupied(where(panels, s.id("P")) + where(panels, s.id("Q")))
        for (t in listOf("X", "Y")) {
            val at = where(panels, s.id(t))
            assertTrue(at.length() > 8 * HOUR, "$t: " + at.length() / HOUR + " h of 96")
            assertEquals(0L, SchedulerDomain.subtractRegions(at, nodes).length(), t)
        }
        // Each node has the sub-list; which of its tasks is the plan's to choose.
        val list = SchedulerDomain.mergeOccupied(where(panels, s.id("X")) + where(panels, s.id("Y")))
        for (n in listOf("P", "Q")) assertTrue(SchedulerDomain.intersectRegions(list, where(panels, s.id(n))).length() > 4 * HOUR, n)
        assertApart(s, panels, "X", "Y")
        assertApart(s, panels, "X", "R")
    }

    /** So is a task whose formula says "or" ([org.example.project.scheduler.domain.GraphFormulas]): during either, never during the third. */
    @Test
    fun a_task_with_an_or_in_its_formula_is_laid_over_either() {
        var s = created("main tree", "P", "Q", "R", "X")
        for (t in listOf("P", "Q", "R")) s = s.categories(t, "main tree")
        s = s.subList("P", "Q", "R")
        s = s.then(SchedulerIntent.SetElementFormula(s.key("X"), "ascendants (\"" + s.key("P") + "\" or \"" + s.key("Q") + "\")"))
        assertEquals(null, s.editRefusal)
        s = s.priority("X", 0.2)
        val panels = fill(s)
        val at = where(panels, s.id("X"))
        assertTrue(at.length() > 8 * HOUR, "X: " + at.length() / HOUR + " h of 96")
        assertEquals(0L, SchedulerDomain.subtractRegions(at, SchedulerDomain.mergeOccupied(where(panels, s.id("P")) + where(panels, s.id("Q")))).length())
        for (n in listOf("P", "Q")) assertTrue(SchedulerDomain.intersectRegions(at, where(panels, s.id(n))).length() > HOUR, n)
        assertApart(s, panels, "X", "R")
    }

    @Test
    fun who_keeps_whom_out() {
        val s = example()
        fun apart(a: String, b: String) = TreeConstraints.apart(s, s.id(a), s.id(b))
        for ((a, b) in listOf("A" to "B", "D" to "E", "F" to "B", "F" to "E")) assertTrue(apart(a, b) && apart(b, a), "$a $b")
        for ((a, b) in listOf("A" to "D", "F" to "A", "F" to "D", "main tree" to "D", "E" to "C")) assertTrue(!apart(a, b) && !apart(b, a), "$a $b")
    }

    @Test
    fun a_task_is_hidden_under_the_one_it_is_a_category_of() {
        val s = example()
        val f = TaskPanel("f", s.id("F"), "F", NOW + HOUR, NOW + 2 * HOUR, auto = true)
        val a = TaskPanel("a", s.id("A"), "A", NOW, NOW + 3 * HOUR, auto = true)
        val b = a.copy(id = "b", taskId = s.id("B"))
        fun drawn(vararg panels: TaskPanel) = SchedulerDomain.withoutCategoriesUnder(panels.toList(), SchedulerDomain.underItsCategorized(s, panels.toList(), NOW, NOW + 9 * HOUR))
        assertEquals(listOf(TaskTimeRange(NOW, NOW + HOUR), TaskTimeRange(NOW + 2 * HOUR, NOW + 3 * HOUR)), where(drawn(a, f), s.id("A")))
        assertEquals(listOf(a), drawn(a, f.copy(presence = 0.5)).filter { it.taskId == a.taskId })
        assertEquals(listOf(b, f), drawn(b, f))
    }

    @Test
    fun the_priorities_are_stored_undone_and_absent_in_what_was_written_before() {
        val s = example()
        val encoded = SchedulerStateCodec.encode(s)
        assertEquals(s.categoryPriorities.toSet(), SchedulerStateCodec.decode(encoded)!!.categoryPriorities.toSet())
        val before = encoded.replace(Regex(""","categoryPriorities":\[[^]]*]"""), "")
        assertTrue(before != encoded)
        assertEquals(emptyList(), SchedulerStateCodec.decode(before)!!.categoryPriorities)
        val moved = s.priority("D", 0.7)
        assertEquals(0.3, SchedulerDomain.absoluteTaskPriorities(moved)[s.id("E")]!!, 1e-9)
        assertEquals(0.5, SchedulerDomain.absoluteTaskPriorities(moved.then(SchedulerIntent.Undo))[s.id("E")]!!, 1e-9)
        assertTrue(SchedulerDomain.schedulingSignature(moved) != SchedulerDomain.schedulingSignature(s))
    }

    /** With sub-lists among the sub-tasks of a tree: one stands under every task of the other ([org.example.project.scheduler.domain.TaskDag]), so each shares the whole of the parent. */
    @Test
    fun sub_lists_in_the_task_tree() {
        var s = created("main tree", "A", "B", "D", "E")
        for (t in listOf("A", "B", "D", "E")) s = s.then(SchedulerIntent.AddTaskPath(s.id(t), s.id("main tree")))
        s = s.subList("A", "B").subList("D", "E")
        val p = SchedulerDomain.absoluteTaskPriorities(s)
        assertEquals(listOf(0.5, 0.5, 0.5, 0.5), listOf("A", "B", "D", "E").map { p[s.id(it)]!! }.sorted())
        val panels = fill(s, 48)
        assertInside(s, panels, "D", "A", "B")
        assertApart(s, panels, "A", "B")
        assertApart(s, panels, "D", "E")
        assertTrue(where(panels, s.id("D")).length() > 5 * HOUR && where(panels, s.id("A")).length() > 5 * HOUR)
    }

    /** Whatever the categories and sub-lists: a task has all it needs with it, and those of a lane are apart. */
    @Test
    fun whatever_the_account() {
        val r = Random(11)
        val names = ('A'..'H').map { it.toString() }
        repeat(40) { round ->
            var s = created("main tree", *names.toTypedArray())
            for ((i, t) in names.withIndex()) {
                val of = names.filterIndexed { j, _ -> j != i && (round % 4 == 3 || j < i) && r.nextInt(6) == 0 }
                if (of.isEmpty() && r.nextInt(6) == 0) continue
                s = s.categories(t, *of.ifEmpty { listOf("main tree") }.toTypedArray())
                if (r.nextInt(3) == 0) s = s.priority(t, r.nextInt(1, 6) / 10.0)
            }
            names.shuffled(r).chunked(3).take(2).forEach { s = s.subList(*it.toTypedArray()) }
            val lanes = assertNotNull(TaskLanes.of(s))
            val panels = fill(s, 24)
            for (t in names) for (need in lanes.needs[s.id(t)].orEmpty()) {
                assertEquals(emptyList(), SchedulerDomain.subtractRegions(where(panels, s.id(t)), where(panels, need)), "round $round: $t needs ${s.tasks[need]?.title}")
            }
            for (a in names) for (b in names) if (a < b && lanes.laneOf(s.id(a)) != null && lanes.laneOf(s.id(a)) == lanes.laneOf(s.id(b))) assertApart(s, panels, a, b)
            assertTrue(SchedulerDomain.absoluteTaskPriorities(s).values.all { it.isFinite() && it >= 0.0 }, "round $round")
        }
    }
}
