package org.example.project.spec

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/scheduler_requirements.md`: *"The rules hold all at once"*, on what the runs of a plan make them put there:
 * a period nobody may be in after a task (`"gym" → "quiet" on [r, r + 10min]`) is there wherever that task ends — and no other
 * time is left to nobody, *"Minimize "inactivity" as much as possible"* coming first of the goals.
 */
class RulesLeaveNoHoleTest {
    private val day = 86_400_000L
    private val h = 3_600_000L
    private val m = 60_000L
    private val t0 = 1_900_800_000_000L / day * day
    private val now = t0 + 15 * h
    private val until = now + 2 * day

    private fun account(rules: String): SchedulerState {
        var s = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = emptyList())
        for (n in listOf("gym", "shower", "Read")) s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds.last(), n))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddPeriodKind("quiet"))
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetUserRules(rules))
        assertNull(s.categoryRuleError, rules)
        return s
    }

    /** Stretches of [panels] put end to end. */
    private fun joined(panels: List<TaskPanel>): List<LongRange> {
        val out = ArrayList<LongRange>()
        for (p in panels.sortedBy { it.startEpochMillis }) {
            val last = out.lastOrNull()
            if (last != null && p.startEpochMillis <= last.last) out[out.lastIndex] = last.first..maxOf(last.last, p.endEpochMillis)
            else out += p.startEpochMillis..p.endEpochMillis
        }
        return out
    }

    private fun check(rules: String, task: String, before: Long, after: Long) {
        for (instant in listOf(true, false)) {
            val state = account(rules)
            val plan = SchedulerDomain.fillSchedule(state, now, TimeZone.UTC, horizonMillis = until, instant = instant)
            fun t(x: Long) = "%.1f min".format((x - now) / 60_000.0)
            val said = "$rules, instant=$instant\n" + plan.filter { it.endEpochMillis > now }.sortedBy { it.startEpochMillis }.joinToString("\n") { "  [${t(it.startEpochMillis)}, ${t(it.endEpochMillis)}) ${it.title} ${it.id}" }
            val runs = plan.filter { SchedulerDomain.isPlanRun(it) && it.endEpochMillis > now }
            val quiet = joined(plan.filter { it.restrictiveKind == "quiet" })
            fun quietOn(from: Long, to: Long) = quiet.any { it.first <= from && to <= it.last }
            val its = joined(runs.filter { state.tasks[it.taskId]?.title == task })
            assertTrue(its.isNotEmpty(), "\"$task\" is never planned: $said")
            for (run in its) {
                if (after > 0 && run.last + after <= until) assertTrue(quietOn(run.last, run.last + after), "no quiet after ${t(run.last)}: $said")
                if (before > 0) assertTrue(run.first - before >= now && quietOn(run.first - before, run.first), "no quiet before ${t(run.first)}: $said")
            }
            // (nobody is where nobody may be, and nowhere else)
            val nobodys = plan.filter { it.isRestrictivePeriod && it.restrictiveKind in setOf("quiet", PeriodKinds.SLEEP, PeriodKinds.BEFORE_BED) }
            val holes = ArrayList<String>()
            var at = now
            for (r in joined(runs + nobodys)) {
                if (r.first > at) holes += "${t(at)}..${t(r.first)}"
                at = maxOf(at, r.last)
            }
            if (at < until) holes += "${t(at)}..${t(until)}"
            assertEquals(emptyList(), holes, "left to nobody: $said")
            for (r in runs) for (q in quiet) assertTrue(r.endEpochMillis <= q.first || r.startEpochMillis >= q.last, "${r.title} at ${t(r.startEpochMillis)} in a quiet: $said")
        }
    }

    @Test
    fun a_period_asked_after_a_task_is_there_wherever_it_ends() = check("- \"gym\" → \"quiet\" on [r, r + 10min]", "gym", before = 0, after = 10 * m)

    @Test
    fun a_period_asked_before_a_task_is_there_wherever_it_starts() = check("- \"gym\" → \"quiet\" on [l - 10min, l]", "gym", before = 10 * m, after = 0)

    @Test
    fun a_long_one_is() = check("- \"Read\" → \"quiet\" on [r, r + 90min]", "Read", before = 0, after = 90 * m)
}
