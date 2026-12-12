package org.example.project

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerRunEntry
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * direct consequence: *"If the device bearing the running
 * process is put to sleep, then when the program wakes up, the $now line$ does a fast move forward to the
 * current date. If the current date is beyond the definitive schedule, then it is similar to a case where no CPU were
 * available during this period and the current set of rules output … is used to define the schedule as the $now line$
 * does its fast move, while no better set of rules output was found."*
 *
 * So the journey walks the rules ALREADY HELD and searches nothing on the way; the landing re-plans. The devices being
 * locked changes none of them (`default_scheduler_rules.md`, 2026-12-12).
 */
class WakeJourneyNoIdlingTest {
    private val MIN = 60_000L
    private val HOUR = 60 * MIN
    private val NOW = 1_700_000_000_000L

    @AfterTest
    fun resetSeams() {
        SchedulerReducer.frozenScreenBreaks = { null }
        SchedulerReducer.tpMode = { DynamicPeriods.MODE_AT_SCREEN }
        SchedulerReducer.recordSchedulerRun = {}
        SchedulerReducer.scheduleHorizonEndMillis = { it + 2 * SchedulerDomain.SCHEDULE_GOAL_FLOOR_MILLIS }
    }

    /** An on-screen task and one resilient to "no on-screen task", the three production breaks, and no night. */
    private fun account(): SchedulerState {
        var s = SchedulerState.empty()
        listOf("Screen", "Walk").forEachIndexed { i, title ->
            val row = s.lists[s.rootListId]!!.cellIds.let { it.getOrNull(i) ?: it.last() }
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(row, title))
        }
        val walk = s.tasks.values.single { it.title == "Walk" }
        return s.copy(
            tasks = s.tasks + (walk.id to walk.withResilience(PeriodKinds.NO_SCREEN, 1.0)),
            screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS,
            sleep = SleepSchedule(sleepDurationMinutes = 0),
        )
    }

    @Test
    fun a_wake_walks_the_rules_held_and_searches_nothing() {
        val sleepStart = NOW - 30 * HOUR
        var now = sleepStart
        val vm = TaskSchedulerViewModel(initial = account(), store = null, saveDispatcher = Dispatchers.Default)
        val engine =
            SchedulerEngine(
                vm = vm,
                clock = object : AppClock { override fun nowMillis(): Long = now },
                scope = CoroutineScope(Dispatchers.Unconfined),
                screenActive = { true },
                speak = {},
                // One break of each kind ending where the sleep starts: what the rules count the next ones from.
                frozenBreakStore = object : org.example.project.scheduler.persistence.FrozenScreenBreakStore {
                    override fun loadFrozenScreenBreaks() = anchoredRecord(sleepStart)
                    override fun saveFrozenScreenBreaks(
                        added: List<org.example.project.scheduler.domain.BankedBreak>,
                        untilMillis: Long,
                        lineMillis: Long,
                        pruneBeforeMillis: Long,
                        removed: List<org.example.project.scheduler.domain.BankedBreak>,
                        machine: org.example.project.scheduler.domain.BreakMachine.State?,
                    ) {}
                },
            )
        SchedulerReducer.tpMode = { engine.tpModeNow() }
        SchedulerReducer.frozenScreenBreaks = { engine.frozenBreaks.value }
        SchedulerReducer.scheduleHorizonEndMillis = { it + 3 * HOUR }
        // The plan in force before the sleep, made at the screen.
        vm.dispatch(SchedulerIntent.RefreshSchedule(sleepStart))

        val runs = mutableListOf<SchedulerRunEntry>()
        SchedulerReducer.recordSchedulerRun = { runs += it }
        now = NOW
        engine.reportTimeGap(sleepStart, NOW)

        val journeyRuns = runs.filter { it.nowMillis < NOW }
        assertTrue(
            journeyRuns.none { it.kind == SchedulerRunEntry.Kind.Replan },
            "the journey searches nothing: ${journeyRuns.map { it.kind to (it.nowMillis - sleepStart) / MIN }}",
        )

        val st = vm.state.value
        val walk = st.tasks.values.single { it.title == "Walk" }
        val screen = st.tasks.values.single { it.title == "Screen" }
        val breaks = engine.frozenBreaks.value!!.breaks.map { TaskTimeRange(it.startMillis, it.endMillis) }
        assertTrue(breaks.any { it.startEpochMillis > sleepStart + 5 * MIN }, "the line met the breaks on the way: $breaks")
        val inBreaks = SchedulerDomain.intersectRegions(screen.record, breaks).map { (it.startEpochMillis - sleepStart) / 1000.0 to (it.endEpochMillis - sleepStart) / 1000.0 }
        assertTrue(inBreaks.isEmpty(), "no task that needs the eyes is recorded in a break: seconds $inBreaks, breaks ${engine.frozenBreaks.value!!.breaks.take(12).map { Triple(it.label, (it.startMillis - sleepStart) / 1000.0, (it.endMillis - sleepStart) / 1000.0) }}")
        // As far as the held rules reach, the journey is worked by what the plan had there.
        val held = TaskTimeRange(sleepStart + 5 * MIN, sleepStart + 3 * HOUR - 10 * MIN)
        val worked = SchedulerDomain.intersectRegions(walk.record + screen.record, listOf(held)).sumOf { it.endEpochMillis - it.startEpochMillis }
        assertTrue(worked > (held.endEpochMillis - held.startEpochMillis) / 2, "the held rules are walked: ${worked / MIN} min")
        // …and the line lands at the screen.
        assertTrue(engine.tpModeNow(NOW + MIN) == DynamicPeriods.MODE_AT_SCREEN, "${engine.frozenBreaks.value?.machine} ${engine.frozenBreaks.value?.breaks?.filter { it.startMillis >= NOW - 31 * HOUR }}")
    }
}
