package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * Example 3: *"the user goes to see thousands of years in the future:
 * the schedule displayed doesn't break any rules, and the ratio targets and minimum lengths are roughly respected …
 * no inactivity area where a task with a ratio target can fit in"* — through [SchedulerDomain.instantDisplayPlan], the
 * one funnel the calendar asks. A window two years out was empty on a real account (2026-11-12): the fill walked to it
 * from the front, for 140 s.
 */
class InstantDisplayPlanTest {
    private val MIN = 60_000L
    private val HOUR = 3_600_000L
    private val DAY = 24 * HOUR
    private val NOW = 1_700_000_000_000L - 1_700_000_000_000L % DAY + 9 * HOUR
    private val tz = TimeZone.UTC

    /** Three tasks at 50 / 30 / 20 %, minimums 30 / 20 / 15 min, the default nights and screen breaks. */
    private fun state(): Pair<SchedulerState, List<TaskId>> {
        var s = SchedulerState.empty()
        listOf("A", "B", "C").forEachIndexed { i, name ->
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[i], name))
        }
        val ids = listOf("A", "B", "C").map { n -> s.tasks.keys.first { s.tasks[it]!!.title == n } }
        listOf(30, 20, 15).zip(ids).forEach { (m, id) -> s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskMinimumTime(id, m)) }
        listOf(5.0, 3.0, 2.0).forEachIndexed { i, w ->
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetPriorityWeight(s.lists[s.rootListId]!!.cellIds[i], 0, w))
        }
        return s to ids
    }

    private fun isTask(p: TaskPanel) = p.taskId != null && !p.chore && !p.isRestrictivePeriod && !p.screenBreak && !p.sleep

    /** What of [from, to) no panel of the plan covers — a task, a night, the hour before bed, a break. */
    private fun uncovered(plan: List<TaskPanel>, from: Long, to: Long): List<TaskTimeRange> =
        SchedulerDomain.subtractRegions(
            listOf(TaskTimeRange(from, to)),
            plan.filter { it.endEpochMillis > from && it.startEpochMillis < to }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) },
        ).filter { it.endEpochMillis - it.startEpochMillis >= MIN }

    private fun assertNothingObviouslyWrong(label: String, plan: List<TaskPanel>, ids: List<TaskId>, from: Long, to: Long) {
        assertEquals(emptyList(), uncovered(plan, from, to), "$label: a stretch with no task where one may run")
        val served = ids.map { id ->
            plan.filter { isTask(it) && it.taskId == id }
                .sumOf { (minOf(it.endEpochMillis, to) - maxOf(it.startEpochMillis, from)).coerceAtLeast(0L) }
        }
        val total = served.sum().toDouble()
        assertTrue(total > 0.0, "$label: no task at all")
        listOf(0.5, 0.3, 0.2).zip(served).forEach { (target, ms) ->
            val share = ms / total
            assertTrue(share in target * 0.6..target * 1.4, "$label: share $share for a target of $target ($served)")
        }
    }

    @Test
    fun a_window_two_years_out_is_planned_on_its_own_and_is_full() {
        val (s, ids) = state()
        val start = NOW + 730 * DAY - (NOW + 730 * DAY) % DAY
        val end = start + 7 * DAY
        assertTrue(SchedulerDomain.instantDisplayDetached(s, NOW, start, tz))
        val plan = SchedulerDomain.instantDisplayPlan(s, NOW, NOW, start, end, tz)
        assertNothingObviouslyWrong("two years", plan, ids, start, end)
    }

    @Test
    fun a_window_a_thousand_years_out_is_full_too() {
        val (s, ids) = state()
        val far = NOW + 365_250L * DAY
        val start = far - far % DAY
        val end = start + 3 * DAY
        val plan = SchedulerDomain.instantDisplayPlan(s, NOW, NOW, start, end, tz)
        assertNothingObviouslyWrong("a thousand years", plan, ids, start, end)
    }

    @Test
    fun a_window_near_the_front_continues_the_plan() {
        val (s, ids) = state()
        val start = NOW + 2 * DAY - (NOW + 2 * DAY) % DAY
        val end = start + 2 * DAY
        assertFalse(SchedulerDomain.instantDisplayDetached(s, NOW, start, tz))
        val plan = SchedulerDomain.instantDisplayPlan(s, NOW, NOW, start, end, tz)
        // Up to the window's end: the plan continuing from the front is made as far as the window needs it (R86), and a
        // longer one lays the same there. With nothing drawn before, the instant schedule's ruled policy alone
        // (`InstantSchedule.repair` with nothing to repair), as the engine's own instant fill lays it.
        fun key(panels: List<TaskPanel>) =
            panels.filter { it.startEpochMillis < end }.map { Triple(it.taskId?.value, it.startEpochMillis, it.endEpochMillis) }
                .sortedWith(compareBy({ it.second }, { it.third }, { it.first }))
        assertEquals(
            key(
                SchedulerDomain.fillSchedule(
                    s, NOW, timeZone = tz, horizonMillis = SchedulerDomain.instantAttachedEndMillis(s, NOW, tz),
                    keepExistingUntilMillis = NOW, instant = true, lineBranches = false, adoptedPlacements = emptyList(),
                ),
            ),
            key(plan),
        )
        assertNothingObviouslyWrong("near", plan, ids, start, end)
    }

    /**
     * Anomaly 2026-11-30 (account 3): *"I selected a day very far in the future. For some time, it was empty, then the
     * screen breaks without the tasks."* The display fill searched the mode-1 line branch ([SchedulerDomain.isLineBranch])
     * for every break-cut piece of every night ahead — a fill each, replaying the whole lookback: 16 s for a week five
     * days out, restarted by every step of the run before it could land. The branch is held at the line, so nothing of
     * it is drawn ahead of the line: the display plan leaves it out, draws the same, and runs ONE fill.
     */
    @Test
    fun a_window_past_the_front_runs_one_fill_and_draws_what_the_branch_would_have() {
        val (s0, _) = state()
        val s = s0.copy(screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS, sleep = SchedulerDomain.DEFAULT_SLEEP)
        val start = NOW + 3 * DAY - (NOW + 3 * DAY) % DAY
        val end = start + 3 * DAY
        val horizon = SchedulerDomain.instantAttachedEndMillis(s, NOW, tz)
        val withBranch = SchedulerDomain.fillSchedule(s, NOW, timeZone = tz, horizonMillis = horizon, keepExistingUntilMillis = NOW, instant = true, adoptedPlacements = emptyList())
        assertTrue(withBranch.any(SchedulerDomain::isLineBranch), "the nights ahead carry a line branch here")
        var fills = 0
        // Only this case's fills (its timeline, its nights): the hook is global, and another test's engine may still be
        // filling on a thread of its own.
        org.example.project.scheduler.domain.ScheduleFill.observeInput = {
            if (it.startMillis in NOW - DAY..end && it.periods.any { p -> p.kind == org.example.project.scheduler.domain.PeriodKinds.SLEEP }) fills++
        }
        val plan =
            try {
                SchedulerDomain.instantDisplayPlan(s, NOW, NOW, start, end, tz)
            } finally {
                org.example.project.scheduler.domain.ScheduleFill.observeInput = null
            }
        assertEquals(1, fills, "one fill for the window, none per night")
        assertFalse(plan.any(SchedulerDomain::isLineBranch))
        fun drawn(panels: List<TaskPanel>) =
            SchedulerDomain.atLine(panels, NOW)
                .filter { it.endEpochMillis > it.startEpochMillis && it.startEpochMillis < end }
                .map { Triple(it.taskId, it.startEpochMillis, it.endEpochMillis) }
                .sortedWith(compareBy({ it.second }, { it.third }, { it.first?.value }))
        assertEquals(drawn(withBranch), drawn(plan))
    }

    /**
     * `docs/scheduler/` (2026-12-04): the line is ONE state, and the calendar draws it — so what an instant shows does not
     * depend on the window it is seen in. A far window used to be planned from 24 h before its own start: the same day
     * showed other tasks in a day view and in a week view.
     */
    @Test
    fun an_instant_shows_the_same_plan_in_a_day_window_and_in_a_week_window() {
        val (s0, _) = state()
        val s = s0.copy(screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS, sleep = SchedulerDomain.DEFAULT_SLEEP)
        fun shown(plan: List<TaskPanel>, from: Long, to: Long) =
            plan.filter { it.startEpochMillis < to && it.endEpochMillis > from && (isTask(it) || it.screenBreak) }
                .map { Triple(it.taskId?.value ?: it.title, maxOf(it.startEpochMillis, from), minOf(it.endEpochMillis, to)) }
                .sortedWith(compareBy({ it.second }, { it.third }, { it.first }))
        // Far: two years out, a Wednesday seen alone and inside its week (and across the chunk grid).
        for (offset in listOf(730L, 733L)) {
            val day = NOW + offset * DAY - (NOW + offset * DAY) % DAY
            val alone = SchedulerDomain.instantDisplayPlan(s, NOW, NOW, day, day + DAY, tz)
            val inWeek = SchedulerDomain.instantDisplayPlan(s, NOW, NOW, day - 3 * DAY, day + 4 * DAY, tz)
            assertEquals(shown(alone, day, day + DAY), shown(inWeek, day, day + DAY), "$offset days out")
            assertTrue(shown(alone, day, day + DAY).isNotEmpty())
        }
        // Near: a day five days out, alone and inside a window reaching past where the plan continues from the front.
        val near = NOW + 5 * DAY - (NOW + 5 * DAY) % DAY
        val alone = SchedulerDomain.instantDisplayPlan(s, NOW, NOW, near, near + DAY, tz)
        val wide = SchedulerDomain.instantDisplayPlan(s, NOW, NOW, near - DAY, near + 20 * DAY, tz)
        assertEquals(shown(alone, near, near + DAY), shown(wide, near, near + DAY), "near the front")
    }

    @Test
    fun what_a_chunk_shows_follows_on_from_the_chunk_before_and_breaks_nothing() {
        val (s0, ids) = state()
        val s = s0.copy(screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS, sleep = SchedulerDomain.DEFAULT_SLEEP)
        val chunk = SchedulerDomain.INSTANT_CHUNK_MILLIS
        val boundary = SchedulerDomain.instantSeamMillis(s, (NOW + 730 * DAY) / chunk, tz)
        val plan = SchedulerDomain.instantDisplayPlan(s, NOW, NOW, boundary - 2 * DAY, boundary + 2 * DAY, tz)
        val runs = plan.filter(::isTask).sortedBy { it.startEpochMillis }
        runs.zipWithNext().forEach { (a, b) -> assertTrue(b.startEpochMillis >= a.endEpochMillis, "two runs overlap at the grid: $a / $b") }
        val breaks = plan.filter { it.screenBreak }.sortedBy { it.startEpochMillis }
        breaks.forEach { b -> assertTrue(b.endEpochMillis - b.startEpochMillis in setOf(20_000L, 5 * MIN, 15 * MIN), "a break is whole: $b") }
        assertNothingObviouslyWrong("across the grid", plan, ids, boundary - 2 * DAY, boundary + 2 * DAY)
    }
}
