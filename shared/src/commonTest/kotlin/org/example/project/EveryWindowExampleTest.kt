package org.example.project

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PlanBlock
import org.example.project.scheduler.domain.PlanTask
import org.example.project.scheduler.domain.ScheduleFill
import org.example.project.scheduler.domain.ScheduleOptimizer
import org.example.project.scheduler.domain.ScoreModel
import org.example.project.scheduler.model.TaskId

/**
 * `docs/scheduler/scheduler_requirements.md` § *expected result from a specific example*: the presence ratio targets
 * are matched as much as possible in every window ([ScoreModel], criterion 1), and a past is not caught up — the
 * schedule made from scratch is joined at the now line from the point `x` its windows choose
 * ([ScheduleFill.joinFromScratch]). Driven through the fill's own path: the join, then the search from it.
 */
class EveryWindowExampleTest {

    private val MIN = 60_000L

    /** Wednesday 2026-09-02, 10:00 UTC. */
    private val BASE = 1_788_343_200_000L

    private data class Piece(val task: String, val fromMin: Double, val toMin: Double) {
        val length get() = toMin - fromMin
        override fun toString() = "$task${(length * 10).toLong() / 10.0}"
    }

    /** Tasks as (name, share, minimum in minutes); [past] as (name, from, to) in minutes; the plan from [startMin]. */
    private fun plan(
        tasks: List<Triple<String, Double, Int>>,
        startMin: Long,
        horizonMin: Long,
        past: List<Triple<String, Long, Long>> = emptyList(),
    ): List<Piece> {
        val planTasks = tasks.map { (name, share, minimum) -> PlanTask(TaskId(name), share, minimum * MIN) }
            .sortedWith(compareByDescending<PlanTask> { it.priority }.thenBy { it.id.value })
        val blocks = past.map { (name, a, b) -> PlanBlock(TaskId(name), BASE + a * MIN, BASE + b * MIN) }
        val startMs = BASE + startMin * MIN
        val endMs = startMs + horizonMin * MIN
        val model = ScoreModel(planTasks, emptyList(), emptyList(), BASE, endMs + 24 * 60 * MIN)
        val scratch = ScoreModel(planTasks, emptyList(), emptyList(), startMs, startMs + ScheduleFill.joinSpanMillis(model))
        val cursor = ScheduleFill.joinFromScratch(model, blocks, startMs, scratch) { c, until ->
            ScheduleOptimizer(scratch).plan(c, until, alternatives = false).runs
        }
        val runs = ScheduleOptimizer(model).plan(cursor, model.uEnd, alternatives = false).runs
        val uStart = model.uAt(startMs)
        val pieces = ArrayList<Piece>()
        for (r in runs.sortedBy { it.fromU }) {
            val a = startMin + (r.fromU - uStart) / MIN
            val b = minOf((startMin + horizonMin).toDouble(), startMin + (r.toU - uStart) / MIN)
            if (b <= a + 1e-9) continue
            val name = if (r.task < 0) "-" else planTasks[r.task].id.value
            val last = pieces.lastOrNull()
            if (last != null && last.task == name && abs(last.toMin - a) < 1e-6) pieces[pieces.size - 1] = last.copy(toMin = b)
            else pieces += Piece(name, a, b)
        }
        return pieces
    }

    private val example = listOf(Triple("A", 0.10, 10), Triple("B", 0.45, 10), Triple("C", 0.45, 10))

    @Test
    fun theRequirementsExampleStartsWithTenMinutesOfBThenTenOfC() {
        val p = plan(example, 0, 200)
        assertEquals("B", p[0].task, "opens $p")
        assertEquals(10.0, p[0].length, 1e-6, "opens $p")
        assertEquals("C", p[1].task, "opens $p")
        assertEquals(10.0, p[1].length, 1e-6, "opens $p")
        // Every window matched as much as possible: nobody waits long, nobody runs long.
        assertTrue(p.dropLast(1).all { abs(it.length - 10.0) < 1e-6 }, "runs $p")
        assertTrue(p.count { it.task == "A" } >= 1, "runs $p")
    }

    @Test
    fun aPastIsNotCaughtUp() {
        // Two hours of B behind the now line: the schedule made from scratch is placed at the now line, B included.
        val p = plan(example, 120, 200, past = listOf(Triple("B", 0L, 120L)))
        val firstB = p.first { it.task == "B" }
        assertTrue(firstB.fromMin <= 120.0 + 30.0, "B resumes at once, not after a catch-up: $p")
        val b = p.filter { it.task == "B" }.sumOf { it.length }
        assertTrue(b >= 0.35 * 200, "B keeps its share ahead: $b min of 200 in $p")
    }

    @Test
    fun aRunInProgressGoesOnToWhereTheWindowsLeaveIt() {
        // A (20 %, 30 min minimum) has run 12 min: it goes on to its minimum, then B (80 %) — schedule.py's test 5.
        val p = plan(listOf(Triple("A", 0.2, 30), Triple("B", 0.8, 10)), 12, 100, past = listOf(Triple("A", 0L, 12L)))
        assertEquals("A", p[0].task, "runs $p")
        assertEquals(30.0, p[0].toMin, 1e-6, "runs $p")
        assertEquals("B", p[1].task, "runs $p")
    }

    @Test
    fun aDominantTaskRunsOnceACycle() {
        // A 70 % / B 30 %, 10 min minimums: one run of A between Bs of their minimum, about 23 min each.
        val p = plan(listOf(Triple("A", 0.7, 10), Triple("B", 0.3, 10)), 0, 200)
        val inner = p.drop(1).dropLast(1)
        assertTrue(inner.filter { it.task == "B" }.all { abs(it.length - 10.0) < 1e-6 }, "runs $p")
        assertTrue(inner.filter { it.task == "A" }.all { it.length in 20.0..27.0 }, "runs $p")
    }
}
