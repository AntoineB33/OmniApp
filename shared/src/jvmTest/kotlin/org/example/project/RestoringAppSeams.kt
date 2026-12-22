package org.example.project

import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.state.DevicePlanResources
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.ui.PopupPlacementSwitch

/**
 * A test composing the real [App], which sets process-wide seams for as long as the process lives: each is put back as it
 * was, or the classes run after it in the same JVM read them (2026-12-22: `SchedulerReducerTest`, `PlanResourcesTest`…).
 * The engine's own leave with it ([SchedulerReducer.releaseEngineSeams]).
 */
internal fun restoringAppSeams(block: () -> Unit) {
    val clock = SchedulerReducer.clock
    val debugTainting = SchedulerReducer.debugTainting
    val stampsWindow = SchedulerReducer.stampsWindow
    val deviceKinds = SearchDomain.deviceKinds
    val drawnPeriodKindsAt = SearchDomain.drawnPeriodKindsAt
    val planResources = DevicePlanResources.auto
    val farFromBottomRight = PopupPlacementSwitch.farFromBottomRight
    try {
        block()
    } finally {
        SchedulerReducer.clock = clock
        SchedulerReducer.debugTainting = debugTainting
        SchedulerReducer.stampsWindow = stampsWindow
        SearchDomain.deviceKinds = deviceKinds
        SearchDomain.drawnPeriodKindsAt = drawnPeriodKindsAt
        DevicePlanResources.auto = planResources
        PopupPlacementSwitch.farFromBottomRight = farFromBottomRight
    }
}
