package org.example.project

import kotlin.coroutines.CoroutineContext
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.HeldPlace
import org.example.project.scheduler.domain.HeldScriptMaker
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.PlanClock
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.RulePlacement
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.CalendarEdge
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock
import org.example.project.ui.CalendarElementDrag
import org.example.project.ui.PlacedRecord
import org.example.project.ui.draggedBlockBounds

/** The engine under a hand that holds a block of the calendar, for the tests of the script of a held block ([HeldScriptTest], [HeldScriptLastsTest]). */
internal abstract class HeldScriptRig : HeldBlockExample() {

    @AfterTest
    fun close() {
        SchedulerDomain.fillObserver = null
        CalendarHorizonFixture.close()
    }

    /** The engine under a hand, the calendar showing twelve hours, on a clock that stands but where the test advances it. */
    internal inner class Rig(
        private val scope: TestScope,
        planDispatcher: CoroutineDispatcher? = null,
        /** Whether *"q is high and the resources are high too"*; if not, the script may take [advanceMillis] more than it saves. */
        rich: Boolean = true,
        advanceMillis: Long = 0L,
        /** Whether the example's schedule is calculated, as in the app; if not, it stands for the accounts whose script is made of plans. */
        calculated: Boolean = false,
    ) {
        val now: Long get() = NOW + scope.testScheduler.currentTime
        val shownUntil = NOW + 12 * HOUR
        val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
        val engine =
            SchedulerEngine(
                vm = vm, clock = object : AppClock { override fun nowMillis(): Long = now }, scope = scope.backgroundScope,
                planDispatcher = planDispatcher, tz = TimeZone.UTC, deviceKind = DeviceKind.Desktop, screenActive = { true },
                runReachMillis = 12 * HOUR,
            )

        /** The plans a move waited for, and every run of the scheduler; what each takes besides ([slowerBy]). */
        var waited = 0
        var runs = 0
        var slowerBy = 0L

        init {
            // (the first stage of a press is always easy here: what is decided after it is the rest)
            engine.anticipates = { _, _, relayMillis -> rich || relayMillis != Long.MAX_VALUE }
            engine.heldScriptAdvanceMillis = advanceMillis
            engine.heldScriptGrowthMillis = 0L
            engine.calculatesHeld = calculated
            engine.heldRelaySink = { waited++ }
            engine.setCalendarHorizon(shownUntil)
            // (another test's engine may still run on a thread of its own)
            val here = Thread.currentThread()
            SchedulerDomain.fillObserver = {
                if (Thread.currentThread() === here) {
                    runs++
                    if (slowerBy > 0) Thread.sleep(slowerBy)
                }
            }
        }

        /** Lets the script be made as far around the hand as it goes, the clock moving on by a second. */
        fun rest() {
            scope.runCurrent()
            scope.advanceTimeBy(1_000)
            scope.runCurrent()
        }
    }

    /** The hand of the calendar on the example's block, by [edge] or whole: a day column holds it, and the app draws each move. */
    internal inner class Hand(private val rig: Rig, private val s: SchedulerState, private val edge: CalendarEdge? = null) {
        private val block =
            s.panels.single { !it.auto && it.taskId == id(s, "A") }.let {
                PlacedRecord(
                    title = it.title, startHour = 12.5f, endHour = 13.5f, scheduled = false, manual = true, entryId = it.id, entryIds = listOf(it.id),
                    taskId = it.taskId, pins = it.pins, fullStartMillis = it.startEpochMillis, fullEndMillis = it.endEpochMillis,
                )
            }
        private val drag =
            CalendarElementDrag().also { it.columns[0L] = CalendarElementDrag.Column(timeAt = { null }, records = { listOf(block) }) }

        /** The frame that draws the block [minutes] from where it was pressed. */
        fun at(minutes: Long): HeldPreview {
            val held = CalendarElementDrag.Held(block, draggedBlockBounds(block, edge, minutes * MIN, armed = false, others = emptyList()), allowOverlap = false)
            drag.heldInCalendar = held
            return heldPreviewOf(s, null, drag.ownHold(held), rig.now, TimeZone.UTC, rig.engine::heldAnswer)
                .also { rig.engine.planHeld(it.state, it.place, said = it.said != null) }
        }

        /** The plan the calendar draws of [preview], null while it has none. */
        fun drawn(preview: HeldPreview): SchedulerState? = rig.engine.heldPlan.value?.takeIf { it.source === preview.state }?.planned ?: preview.said
    }

    /**
     * What the plan the calendar draws of [held] costs over the best one the scheduler finds there, itself among those it compares:
     * the app's own score, "no A" where the block was being no part of the example's ([cost]). In runs five seconds short of
     * their minimum ([org.example.project.scheduler.domain.ScheduleFill.Result.over]).
     */
    protected fun over(rig: Rig, held: SchedulerState, drawn: SchedulerState, what: String): Double = over(rig.now, rig.shownUntil, held, drawn, what)

    protected fun over(now: Long, shownUntil: Long, held: SchedulerState, drawn: SchedulerState, what: String): Double {
        val rules = SchedulerDomain.planInForce(drawn, now)
        val found = SchedulerReducer.planOfHeld(held, now, shownUntil + 4 * HOUR, emptyList(), rules, 0L)!!
        return assertNotNull(found.over, "$what: it may be laid as it is")
    }

    /** Very good everywhere, a run a minute short at the most, and [asGood] as the best one but at one position in [fewOf]. */
    protected fun assertVeryGood(what: String, overs: Map<Long, Double>, asGood: Double = 1.0, fewOf: Int = 10) {
        val missed = overs.filter { it.value > asGood }
        println("$what: ${overs.size} positions, worst ${overs.maxBy { it.value }}, ${missed.size} over the best one: $missed")
        assertTrue(missed.all { it.value <= 12.0 } && missed.size <= overs.size / fewOf, "$what: $missed")
    }
}
