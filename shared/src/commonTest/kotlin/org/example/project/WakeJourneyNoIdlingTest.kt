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
 * `docs/scheduler/scheduler requirements.md`: *"If the program was put to sleep, when it wakes up, the chip is at the position it
 * would have been if it had moved continuously while the program was asleep."*
 *
 * So the line walks the sleep in the mode it was in: by default "resting when locked" (`default constraints and optimization goals.md`,
 * 2026-12-25), where nothing needs the eyes and the breaks due are taken. What needs no screen is done there. Nothing is searched on
 * the way, the instantaneous scheduler alone says who; the landing runs the generator.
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
                // A break ending where the sleep starts: what the rules count the next ones from.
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
            journeyRuns.all { run -> run.search.let { it == null || it.searchMillis == 0L && it.preSearchCost.isNaN() } },
            "the journey searches nothing: ${journeyRuns.map { it.kind to (it.nowMillis - sleepStart) / MIN }}",
        )
        // One plan at the lock, then one where the last ends (3 h here), and none in between.
        assertEquals((0L until 10L).map { it * 180 }, journeyRuns.map { (it.nowMillis - sleepStart) / MIN }, "${journeyRuns.map { it.kind }}")

        val st = vm.state.value
        val walk = st.tasks.values.single { it.title == "Walk" }
        val screen = st.tasks.values.single { it.title == "Screen" }
        assertEquals(setOf(DynamicPeriods.LABEL_5MIN), engine.frozenBreaks.value!!.breaks.filter { it.startMillis > sleepStart && it.startMillis < NOW }.map { it.label }.toSet(), "the plan carries on with every screen off, its breaks too")
        // The plan is done all along: the one or the other, the one that needs no screen in the breaks.
        val worked = SchedulerDomain.intersectRegions(SchedulerDomain.mergeOccupied(walk.record + screen.record), listOf(TaskTimeRange(sleepStart, NOW)))
        assertEquals(listOf(TaskTimeRange(sleepStart, NOW)), worked, "the sleep is walked")
        val breaks = engine.frozenBreaks.value!!.breaks.filter { it.startMillis >= sleepStart && it.endMillis <= NOW }.map { TaskTimeRange(it.startMillis, it.endMillis) }
        assertEquals(emptyList(), SchedulerDomain.intersectRegions(SchedulerDomain.mergeOccupied(screen.record), breaks), "what needs a screen is in none")
        // …and the line lands at the screen.
        assertTrue(engine.tpModeNow(NOW + MIN) == org.example.project.scheduler.domain.ChipMode.INTENSIVE, "${engine.frozenBreaks.value?.machine} ${engine.frozenBreaks.value?.breaks?.filter { it.startMillis >= NOW - 31 * HOUR }}")
    }
}
