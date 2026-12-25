package org.example.project

import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.ScreenBreak
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.SchedulerState

/**
 * A machine at [atMillis] that has just lived one break of each kind, all ending there: each comes next one cadence on
 * (the 15min break's 15 minutes are the rest both long breaks count from).
 */
fun anchoredMachine(atMillis: Long, specs: List<DynamicPeriods.Spec>, baseMode: Int = DynamicPeriods.MODE_AT_SCREEN): BreakMachine.State =
    BreakMachine.initial(atMillis, baseMode).copy(lived = specs.map { BreakMachine.Lived(it.label, atMillis - it.durationMillis, atMillis) }.sortedBy { it.startMillis })

/** The banked record of the line [anchoredMachine] stands for, for the tests that go through the domain. */
fun anchoredRecord(atMillis: Long, screenBreaks: List<ScreenBreak> = SchedulerDomain.DEFAULT_SCREEN_BREAKS): FrozenScreenBreaks =
    FrozenScreenBreaks(
        SchedulerDomain.dynamicPeriodSpecs(screenBreaks).map { BankedBreak(it.label, atMillis - it.durationMillis, atMillis) }.sortedBy { it.startMillis },
        atMillis,
        atMillis,
    )

/** The task titled [title] was done over `[fromMillis, toMillis)`: at work there, the eyes in use, unless it needs none. */
fun SchedulerState.worked(title: String, fromMillis: Long, toMillis: Long): SchedulerState {
    val task = tasks.values.single { it.title == title }
    return copy(tasks = tasks + (task.id to task.copy(record = task.record + TaskTimeRange(fromMillis, toMillis))))
}
