package org.example.project.spec

import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * **An account with tasks that need no screen**, against `docs/scheduler/default constraints and optimization goals.md`: the breaks depend on the
 * plan — where such a task runs, the eyes rest — and the plan on the breaks. What the app answers must be a line on which both hold:
 * the calendar drawn from the plan ([DrawnLine]) has the very breaks the plan was made around, each where [EyesRulesOracle] says it
 * is, and nobody is missing where somebody may be, the breaks included (*"Minimize "inactivity" as much as possible"*).
 */
class TasksThatNeedNoScreenTest {
    private val day = 86_400_000L
    private val hour = 3_600_000L
    private val min = 60_000L
    private val t0 = 1_900_800_000_000L / day * day

    private class Spec(val title: String, val weight: Int, val minutes: Int, val screen: Boolean, val keptOut: List<String> = emptyList())

    private fun account(tasks: List<Spec>): SchedulerState {
        var s = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        for (t in tasks) {
            val cell = s.lists[s.rootListId]!!.cellIds.last()
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(cell, t.title))
            val id = s.cells.getValue(cell).taskId!!
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskMinimumTime(id, t.minutes))
            if (!t.screen) s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskResilience(id, PeriodKinds.NO_SCREEN, 1.0))
            for (kind in t.keptOut) s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskResilience(id, kind, 0.0))
        }
        return s
    }

    private fun idOf(s: SchedulerState, title: String): TaskId = s.tasks.values.single { it.title == title }.id

    /** The plan of [state] from [now] over [days], made as the app makes it: at once ([instant]), or searched. */
    private fun planned(state: SchedulerState, now: Long, days: Int, record: FrozenScreenBreaks?, instant: Boolean, mode: Int = DynamicPeriods.MODE_AT_SCREEN): Pair<SchedulerState, Long> {
        SchedulerReducer.frozenScreenBreaks = { record }
        SchedulerReducer.scheduleHorizonEndMillis = { it + days * day }
        SchedulerReducer.tpMode = { mode }
        val zone = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        try {
            val started = System.nanoTime()
            val out = SchedulerReducer.reduce(state, SchedulerIntent.RefreshSchedule(now, horizonCapMillis = now + days * day, instant = instant))
            return out to (System.nanoTime() - started) / 1_000_000
        } finally {
            SchedulerReducer.releaseEngineSeams()
            java.util.TimeZone.setDefault(zone)
        }
    }

    private fun shares(s: SchedulerState, from: Long, to: Long): Map<String, Double> {
        val runs = s.panels.filter { it.auto && it.taskId != null && it.startEpochMillis < to && it.endEpochMillis > from }
        val each = runs.groupBy { it.title }.mapValues { (_, l) -> l.sumOf { minOf(it.endEpochMillis, to) - maxOf(it.startEpochMillis, from) }.toDouble() }
        val all = each.values.sum()
        return each.mapValues { it.value / all }
    }

    private fun judged(name: String, state: SchedulerState, now: Long, days: Int, record: FrozenScreenBreaks?): List<EyesRulesOracle.Violation> {
        DrawnLine.zone = java.time.ZoneOffset.UTC
        val line = DrawnLine.of(state, now, now + days * day, TimeZone.UTC, record)
        val violations = line.check()
        println("$name\n" + line.report(violations))
        violations.firstOrNull()?.let { println("  around the first one:\n" + line.dump(it.at - 90 * min, it.at + 30 * min)) }
        return violations
    }

    private val accounts = listOf(
        listOf(Spec("Work", 1, 45, true), Spec("Walk", 1, 20, false)),
        listOf(Spec("Work", 1, 45, true), Spec("Mail", 1, 10, true), Spec("Walk", 1, 60, false)),
        listOf(Spec("Work", 1, 60, true), Spec("Walk", 1, 3, false), Spec("Cook", 1, 30, false), Spec("Read", 1, 25, false)),
        listOf(Spec("Work", 1, 45, true), Spec("Walk", 1, 20, false, listOf(PeriodKinds.BREAK_20S, PeriodKinds.BREAK_5MIN))),
        listOf(Spec("Walk", 1, 45, false)),
    )

    @Test
    fun the_plan_and_its_breaks_agree_and_nobody_is_missing() {
        val failures = ArrayList<String>()
        for ((k, tasks) in accounts.withIndex()) for (start in listOf(9 * hour, 14 * hour + 37 * min, 21 * hour + 10 * min)) for (instant in listOf(true, false)) {
            val now = t0 + start
            val name = "account $k (${tasks.joinToString { it.title }}) from ${start / hour}h, ${if (instant) "at once" else "searched"}"
            val first = SchedulerDomain.breakEnvironment(account(tasks), now, now + 3 * day, TimeZone.UTC)
                .let { SchedulerDomain.stepScreenBreaks(SchedulerDomain.DEFAULT_SCREEN_BREAKS, null, now, it.periods, DynamicPeriods.MODE_AT_SCREEN).record }
            val (state, took) = planned(account(tasks), now, 3, first, instant)
            val violations = judged(name, state, now, 3, first)
            println("  ${took} ms, " + shares(state, now, now + 2 * day).entries.joinToString { "${it.key} ${(it.value * 100).toInt()}%" } + ", ${state.panels.count { it.auto }} runs, ${state.panels.count(SchedulerDomain::isBreakFiller)} only in breaks")
            if (violations.isNotEmpty()) failures += "$name: ${violations.size} × ${violations.first().rule}"
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }
}
