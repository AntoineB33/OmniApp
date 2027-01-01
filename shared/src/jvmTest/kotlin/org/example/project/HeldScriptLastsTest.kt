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

/**
 * `docs/scheduler/scheduler requirements.md` § *Anticipating changes*: *"doesn't call the schedulers as long as the user just keeps
 * dragging the block"* — the script of a held block lasts while the chip goes on ([org.example.project.scheduler.domain.HeldScript.keptAt]).
 */
internal class HeldScriptLastsTest : HeldScriptRig() {

    /** [tasks] and their minimums, the day's [nights] and default [breaks], a block of A held, in the middle of a plan already in force. */
    private fun underWay(tasks: List<Pair<String, Int>>, nights: Boolean, breaks: Boolean): SchedulerState {
        var s = SchedulerState.empty().copy(
            sleep = if (nights) SleepSchedule(anchorEpochDay = NOW / (24 * HOUR)) else SleepSchedule(sleepDurationMinutes = 0),
            screenBreaks = if (breaks) SchedulerDomain.DEFAULT_SCREEN_BREAKS else emptyList(), automaticSchedule = false,
        )
        for ((title, minutes) in tasks) {
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds.last(), title))
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskMinimumTime(id(s, title), minutes))
        }
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(id(s, "A"), "A", NOW + 150 * MIN, NOW + 210 * MIN, PanelPins(existence = true)))
        return SchedulerReducer.planOfHeld(s.copy(automaticSchedule = true), NOW - 10 * MIN, NOW + 16 * HOUR, emptyList(), null, 0L)!!.state
    }

    /**
     * *"doesn't call the schedulers as long as the user just keeps dragging the block"*, for accounts whose schedule is no
     * calculation: what is left of a best schedule whose beginning was lived is the best one still, so the chip going on leaves
     * nothing to find again. The hand has been over the half hour; it goes over it again for two minutes, a position every two seconds.
     */
    private fun draggedForMinutes(what: String, s: SchedulerState) = runTest {
        val rig = Rig(this)
        rig.engine.heldScriptReachMillis = 20 * MIN
        val hand = Hand(rig, s)
        hand.at(0)
        rig.rest()
        val way = (1L..15L) + (14L downTo -15L) + (-14L..0L)
        for (x in way) {
            hand.at(x)
            runCurrent()
        }
        val made = rig.runs
        val late = ArrayList<Long>()
        val overs = LinkedHashMap<Long, Double>()
        for ((i, x) in way.withIndex()) {
            advanceTimeBy(2_000)
            val preview = hand.at(x)
            if (preview.said == null) late += x
            runCurrent()
            val runs = rig.runs
            // (judged from where it was made, as what the chip lives of a plan is never planned again)
            val drawn = assertNotNull(hand.drawn(preview), "moved by $x min")
            if (i % 5 == 0) overs[i.toLong()] = over(NOW, rig.shownUntil, preview.state, drawn, "moved by $x min, $i")
            rig.runs = runs
        }
        println("$what: the script took $made runs, ${(rig.now - NOW) / 1000} s of dragging ${rig.runs - made} more, late at $late")
        assertVeryGood(what, overs, fewOf = 5)
        assertEquals(emptyList(), late, "$what: every move has its schedule in the frame that draws it")
        assertEquals(0, rig.runs - made, "$what: the schedulers are not called while the block is dragged")
    }

    @Test
    fun two_unequal_tasks_dragged_for_minutes_keep_their_script() =
        draggedForMinutes("two unequal tasks", underWay(listOf("A" to 60, "B" to 30), nights = false, breaks = false))

    @Test
    fun with_the_nights_and_breaks_a_block_dragged_for_minutes_keep_their_script() =
        draggedForMinutes("with nights and breaks", underWay(listOf("A" to 60, "B" to 30), nights = true, breaks = true))

    @Test
    fun four_tasks_dragged_for_minutes_keep_their_script() =
        draggedForMinutes("four tasks", underWay(listOf("A" to 60, "B" to 45, "C" to 30, "D" to 20), nights = true, breaks = false))
}
