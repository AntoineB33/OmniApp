package org.example.project

import org.example.project.scheduler.state.SchedulerSelection
import org.example.project.scheduler.state.SchedulerState

/** The cells selected in the trees of the one section holding any (`SchedulerState.searchSelections`); none, an empty selection. */
internal val SchedulerState.cellsOfTheSection: SchedulerSelection
    get() = searchSelections.values.singleOrNull()?.selection ?: SchedulerSelection()
