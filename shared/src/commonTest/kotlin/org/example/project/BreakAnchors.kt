package org.example.project

import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.ScreenBreak

/**
 * A machine at [atMillis] whose history anchored each break one cadence on — a 20s break, a 5min break and 15 minutes
 * of "no screen" all ending at [atMillis]. `docs/scheduler/default_scheduler_rules.md` places no break without an anchor
 * ([BreakMachine.initial] has none), so a test that needs breaks to come states where they come from.
 */
fun anchoredMachine(atMillis: Long, specs: List<DynamicPeriods.Spec>, baseMode: Int = DynamicPeriods.MODE_AT_SCREEN): BreakMachine.State =
    BreakMachine.initial(atMillis, specs, baseMode).copy(dues = specs.associate { it.label to listOf(atMillis + it.cadenceMillis) })

/**
 * The banked record of a line that took one break of each kind, all ending at [atMillis] — the history [anchoredMachine]
 * stands for, for the tests that go through the domain ([SchedulerDomain.breakMachineAt] reads it). Each break comes one
 * cadence after [atMillis] (the 15min break's 15 minutes are the stretch both poses count from).
 */
fun anchoredRecord(atMillis: Long, screenBreaks: List<ScreenBreak> = SchedulerDomain.DEFAULT_SCREEN_BREAKS): FrozenScreenBreaks =
    FrozenScreenBreaks(
        SchedulerDomain.dynamicPeriodSpecs(screenBreaks).map { BankedBreak(it.label, atMillis - it.durationMillis, atMillis) }.sortedBy { it.startMillis },
        atMillis,
        atMillis,
    )
