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
 * `docs/scheduler/scheduler requirements.md` § *Anticipating changes*: *"The result is a generated script that could give
 * instructions parameterized by the position of the block of task A if the user drags it with the mouse. As a result, if the user
 * drags this block, instead of launching both schedulers repeatedly very fast, reacting to every new position of task A, it
 * already knows what is the best schedule as the block moves"* — that script
 * ([org.example.project.scheduler.domain.HeldScript], [SchedulerEngine.heldAnswer]) under a hand, asked as the app asks it: in
 * the frame that draws each move ([heldPreviewOf]).
 */
class HeldScriptTest : HeldBlockExample() {

    @AfterTest
    fun close() {
        SchedulerDomain.fillObserver = null
        CalendarHorizonFixture.close()
    }

    /** The engine under a hand, the calendar showing twelve hours, on a clock that stands but where the test advances it. */
    private inner class Rig(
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
    private inner class Hand(private val rig: Rig, private val s: SchedulerState, private val edge: CalendarEdge? = null) {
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
            return heldPreviewOf(s, null, drag.ownHold(held), listOf(drag.sweptOf(block)), rig.now, TimeZone.UTC, rig.engine::heldAnswer)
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
    private fun over(rig: Rig, held: SchedulerState, drawn: SchedulerState, what: String): Double = over(rig.now, rig.shownUntil, held, drawn, what)

    private fun over(now: Long, shownUntil: Long, held: SchedulerState, drawn: SchedulerState, what: String): Double {
        val rules = SchedulerDomain.planInForce(drawn, now)
        val found = SchedulerReducer.planOfHeld(held, now, shownUntil + 4 * HOUR, emptyList(), rules, 0L)!!
        return assertNotNull(found.over, "$what: it may be laid as it is")
    }

    /** Very good everywhere, a run a minute short at the most, and [asGood] as the best one but at one position in [fewOf]. */
    private fun assertVeryGood(what: String, overs: Map<Long, Double>, asGood: Double = 1.0, fewOf: Int = 10) {
        val missed = overs.filter { it.value > asGood }
        println("$what: ${overs.size} positions, worst ${overs.maxBy { it.value }}, ${missed.size} over the best one: $missed")
        assertTrue(missed.all { it.value <= 12.0 } && missed.size <= overs.size / fewOf, "$what: $missed")
    }

    /**
     * The example, word for word: *"The app would easily end up with a generated script that guarantees the best possible schedule
     * and doesn't call the schedulers as long as the user just keeps dragging the block."* With *"no other constraints"*, nothing
     * is left where the block was.
     */
    @Test
    fun the_example_is_dragged_over_the_best_schedules_and_no_scheduler_is_called() = runTest {
        val rig = Rig(this)
        val s = account(NOW)
        val ranges = { at: Long -> listOf(TaskTimeRange(NOW + at, NOW + at + HOUR)) }
        fun moveTo(minutes: Long): Pair<SchedulerState, SchedulerState?> {
            val place = HeldPlace(minutes * MIN, emptyList(), ranges) { at, _ -> heldAt(s, NOW + at) }
            val held = place.stateAt(place.position)
            val said = rig.engine.heldAnswer(held, place)
            rig.engine.planHeld(held, place, said != null)
            return held to said
        }
        moveTo(150)
        rig.rest()
        val way = (151L..330L) + (329L downTo 0L) + (1L..150L)
        for (x in way) {
            assertNotNull(moveTo(x).second, "block at $x min: the script says what the schedule is there")
            runCurrent()
        }
        assertEquals(1, rig.waited, "no move waited for a plan: the press did")

        // The hand goes on where it has been: the script is whole there.
        val runs = rig.runs
        val judged = way.map { x ->
            val (held, said) = moveTo(x)
            runCurrent()
            judge(x, runsOf(held, said!!.panels, NOW, NOW + (x + 60 + 180) * MIN, "block at $x min"))
        }
        assertEquals(0, rig.runs - runs, "the schedulers are not called while the block is dragged")
        assertWithin(BEST, "the script of the press", judged)
    }

    /** On the calendar the block leaves "no A" where it went and is no more, which is another state each time the hand turns back. */
    @Test
    fun a_block_dragged_on_the_calendar_has_its_schedule_in_the_frame_that_draws_it() = runTest {
        val rig = Rig(this)
        val hand = Hand(rig, account(NOW))
        hand.at(0)
        rig.rest()
        val late = ArrayList<Long>()
        val overs = LinkedHashMap<Long, Double>()
        for (x in (1L..60L) + (59L downTo -90L) + (-89L..0L)) {
            val preview = hand.at(x)
            if (preview.said == null) late += x
            runCurrent()
            overs[x] = over(rig, preview.state, assertNotNull(hand.drawn(preview), "moved by $x min: it has a plan"), "moved by $x min")
        }
        assertTrue(late.all { it == 59L || it == -89L }, "only where the hand turned back did the frame have to wait: $late")
        assertVeryGood("a block held by the calendar", overs)
    }

    /** *"if the user starts dragging the bound of a block, the generated script … depending on the position of the bound around its current one."* */
    @Test
    fun a_dragged_bound_has_its_schedule_in_the_frame_that_draws_it() = runTest {
        for (edge in CalendarEdge.entries) {
            val rig = Rig(this)
            val hand = Hand(rig, account(NOW), edge)
            hand.at(if (edge == CalendarEdge.End) 1 else -1)
            rig.rest()
            val overs = LinkedHashMap<Long, Double>()
            val outwards = if (edge == CalendarEdge.End) 1L else -1L
            for (x in (2L..60L).map { it * outwards }) {
                val preview = hand.at(x)
                assertNotNull(preview.said, "$edge moved by $x min: the script says what the schedule is there")
                runCurrent()
                overs[x] = over(rig, preview.state, hand.drawn(preview)!!, "$edge moved by $x min")
            }
            assertVeryGood("$edge held", overs)
            rig.engine.planHeld(null)
        }
    }

    /** A dispatcher that lets the hand go on each time the scheduler is about to run, as where a plan takes longer than a frame. */
    private class Overtaken(scope: TestScope) : CoroutineDispatcher() {
        private val to = StandardTestDispatcher(scope.testScheduler)
        var meanwhile: () -> Unit = {}

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            meanwhile()
            to.dispatch(context, block)
        }
    }

    @Test
    fun a_hand_that_never_rests_is_answered() = runTest {
        val slow = Overtaken(this)
        val rig = Rig(this, slow)
        val hand = Hand(rig, account(NOW))
        var x = 0L
        val atOnce = ArrayList<Long>()
        fun move() {
            // (the press is planned first: what comes before is another press)
            if (x == 120L || rig.runs == 0) return
            x++
            if (hand.at(x).said != null) atOnce += x
        }
        hand.at(0)
        slow.meanwhile = ::move
        while (x < 120L) {
            move()
            runCurrent()
        }
        println("a hand that goes a minute on at each run of the scheduler is answered at $atOnce")
        assertTrue((41L..120L).all { it in atOnce }, "the script gets ahead of the hand: $atOnce")
    }

    /** What the script comes to say of a position after the calendar asked it there is told all the same. */
    @Test
    fun the_calendar_is_told_what_the_script_did_not_say_yet_when_it_asked() = runTest {
        var byTheScript = 0
        for ((nth, to) in (1..4).flatMap { listOf(it to 1L, it to -1L) }) {
            val slow = Overtaken(this)
            val rig = Rig(this, slow)
            val hand = Hand(rig, account(NOW))
            hand.at(0)
            var plans = 0
            var moved: HeldPreview? = null
            slow.meanwhile = { if (rig.waited == 1 && ++plans == nth) moved = hand.at(to) }
            runCurrent()
            val preview = assertNotNull(moved, "the hand moved during the plan $nth of those that make the script")
            assertNotNull(hand.drawn(preview), "moved by $to min during the plan $nth, the calendar has a plan of it")
            if (preview.said == null && rig.waited == 1) byTheScript++
            rig.engine.planHeld(null)
        }
        assertTrue(byTheScript > 0, "in one of them the script came to it meanwhile, and no plan was made for the move")
    }

    /** *"it must not be an excuse to increase the cpu usage for little gain"*: without the means, a script that costs more than it saves is not made. */
    @Test
    fun a_script_that_takes_more_than_it_saves_is_left_and_the_moves_are_planned_one_by_one() = runTest {
        val rig = Rig(this, rich = false, advanceMillis = -1L)
        val hand = Hand(rig, account(NOW))
        hand.at(0)
        rig.rest()
        for (x in 1L..5L) {
            val preview = hand.at(x)
            assertNull(preview.said, "no script is made")
            val runs = rig.runs
            runCurrent()
            assertNotNull(hand.drawn(preview), "moved by $x min: the move is planned")
            assertEquals(1, rig.runs - runs, "by one run of the scheduler")
        }
        assertEquals(5, rig.waited)
    }

    /** Nor is one whose plans take long, however few they are: the first is given up, and no move waits for another. */
    @Test
    fun a_script_whose_plans_take_long_is_left_at_the_first() = runTest {
        val rig = Rig(this, rich = false, advanceMillis = -1L)
        val hand = Hand(rig, account(NOW))
        hand.at(0)
        rig.rest()
        rig.engine.heldScriptAdvanceMillis = HOUR
        rig.slowerBy = 250L
        for (x in 1L..4L) {
            val runs = rig.runs
            val preview = hand.at(x)
            assertNull(preview.said, "no script is made")
            runCurrent()
            assertNotNull(hand.drawn(preview), "moved by $x min: the move is planned")
            assertEquals(if (x == 1L) 2 else 1, rig.runs - runs, "moved by $x min: by one run of the scheduler, after the one that took too long")
        }
        // The next press tries again (the machine may have less to do): one is made, whatever its plans take here.
        rig.slowerBy = 0L
        rig.engine.anticipates = { _, _, _ -> true }
        rig.engine.planHeld(null)
        hand.at(0)
        rig.rest()
        assertNotNull(hand.at(1).said)
    }

    /**
     * The same on the calendar, the chip going on and the hand turning back over "no A" it left: *"doesn't call the schedulers as
     * long as the user just keeps dragging the block"*. Ten minutes of dragging, a position every two seconds; what was drawn is
     * judged once the hand is done, the judge being a run of the scheduler itself.
     */
    @Test
    fun a_block_dragged_for_minutes_calls_no_scheduler() = runTest {
        val rig = Rig(this, calculated = true)
        val hand = Hand(rig, account(NOW))
        hand.at(0)
        rig.rest()
        val runs = rig.runs
        val late = ArrayList<Long>()
        class Drawn(val what: String, val at: Long, val held: SchedulerState, val plan: SchedulerState)
        val drawn = ArrayList<Drawn>()
        for (x in (1L..75L) + (74L downTo -100L) + (-99L..-50L)) {
            advanceTimeBy(2_000)
            val preview = hand.at(x)
            if (preview.said == null) late += x
            runCurrent()
            drawn += Drawn("moved by $x min, ${(rig.now - NOW) / 1000} s after the press", rig.now, preview.state, assertNotNull(hand.drawn(preview), "moved by $x min"))
        }
        val called = rig.runs - runs
        println("dragged for ${(rig.now - NOW) / 1000} s: $called runs of the scheduler, ${late.size} frames that had to wait")
        val overs = LinkedHashMap<String, Double>()
        for (d in drawn.filterIndexed { i, _ -> i % 6 == 0 }) overs[d.what] = over(d.at, rig.shownUntil, d.held, d.plan, d.what)
        println("worst ${overs.entries.sortedByDescending { it.value }.take(8)}, ${overs.values.count { it > 1.0 }} of ${overs.size} over 1")
        assertEquals(0, called, "the schedulers are not called while the block is dragged")
        assertEquals(emptyList(), late, "every move has its schedule in the frame that draws it")
        assertTrue(overs.values.all { it <= 12.0 }, "very good everywhere: $overs")
    }

    /** Whatever the device can spend, and by its bounds too; the calendar scrolled while the hand rests has the rest of it. */
    @Test
    fun what_is_calculated_needs_no_means_and_follows_the_calendar() = runTest {
        for (edge in CalendarEdge.entries) {
            val rig = Rig(this, rich = false, advanceMillis = -1L, calculated = true)
            rig.engine.anticipates = { _, _, _ -> false }
            val hand = Hand(rig, account(NOW), edge)
            hand.at(if (edge == CalendarEdge.End) 1 else -1)
            rig.rest()
            val runs = rig.runs
            val drawn = (2L..60L).map { if (edge == CalendarEdge.End) it else -it }.map { x ->
                advanceTimeBy(1_000)
                val preview = hand.at(x)
                Triple(x, preview.state, assertNotNull(preview.said, "$edge moved by $x min")).also { runCurrent() } to rig.now
            }
            rig.engine.setCalendarHorizon(NOW + 60 * HOUR)
            runCurrent()
            assertEquals(0, rig.runs - runs, "$edge: no scheduler is called")
            val shown = assertNotNull(rig.engine.heldPlan.value).planned.panels.filter { it.auto }.maxOf { it.endEpochMillis }
            assertTrue(shown >= NOW + 60 * HOUR, "$edge: the hand at rest, the calendar has all it shows, to ${(shown - NOW) / HOUR} h")
            val overs = drawn.filterIndexed { i, _ -> i % 5 == 0 }.associate { (d, now) -> d.first to over(now, rig.shownUntil, d.second, d.third, "$edge moved by ${d.first} min") }
            assertVeryGood("$edge held, calculated", overs)
            rig.engine.planHeld(null)
        }
    }

    /** A schedule is the best one from where the chip was: as the chip moves on, the script is made again from where it is. */
    @Test
    fun the_script_goes_on_with_the_chip() = runTest {
        val rig = Rig(this)
        val hand = Hand(rig, account(NOW))
        hand.at(0)
        rig.rest()
        var late = 0
        val overs = LinkedHashMap<Long, Double>()
        // Half a minute of dragging, a position each half second.
        for (x in 1L..60L) {
            advanceTimeBy(500)
            val preview = hand.at(x)
            if (preview.said == null) late++
            runCurrent()
            val drawn = assertNotNull(hand.drawn(preview), "moved by $x min, ${rig.now - NOW} ms after the press")
            overs[x] = over(rig, preview.state, drawn, "moved by $x min, ${rig.now - NOW} ms after the press")
        }
        assertEquals(0, late, "the script of a moment ago answers while the next is made")
        // (the chip has gone on by ten seconds at the most since a script was made: what a run that much short costs)
        assertVeryGood("while the chip moves on", overs, asGood = 2.0)
    }

    @Test
    fun a_script_made_for_other_rules_says_nothing() = runTest {
        val rig = Rig(this)
        val hand = Hand(rig, account(NOW))
        hand.at(0)
        rig.rest()
        assertNotNull(hand.at(5).said)
        runCurrent()
        rig.vm.dispatch(SchedulerIntent.SetCellTitle(rig.vm.state.value.let { it.lists[it.rootListId]!!.cellIds.last() }, "New task"))
        val preview = hand.at(6)
        assertNull(preview.said, "the rules it was made for are no more")
        runCurrent()
        assertNotNull(hand.drawn(preview), "a script is made for these")
        rig.rest()
        assertNotNull(hand.at(7).said)
    }

    private val until = NOW + 24 * HOUR

    /** Three tasks, a block of A held, with [nights], the default [breaks], whom C runs in, and the user's [rules]. */
    private fun ruled(nights: Boolean, breaks: Boolean, rules: String = ""): SchedulerState {
        var s = SchedulerState.empty().copy(
            sleep = if (nights) SleepSchedule(anchorEpochDay = NOW / (24 * HOUR)) else SleepSchedule(sleepDurationMinutes = 0),
            screenBreaks = if (breaks) SchedulerDomain.DEFAULT_SCREEN_BREAKS else emptyList(), automaticSchedule = false,
        )
        for ((title, minutes) in listOf("A" to 60, "B" to 45, "C" to 30)) {
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds.last(), title))
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskMinimumTime(id(s, title), minutes))
        }
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskResilience(id(s, "C"), PeriodKinds.NO_SCREEN, 1.0))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(id(s, "A"), "A", NOW + 150 * MIN, NOW + 210 * MIN, PanelPins(existence = true)))
        if (rules.isNotEmpty()) s = SchedulerReducer.reduce(s, SchedulerIntent.SetUserRules(rules)).also { assertNull(it.categoryRuleError) }
        return s.copy(automaticSchedule = true)
    }

    /** That block with the hand [at] so far from where it was pressed, gone straight there. */
    private fun heldFrom(s: SchedulerState, at: Long): HeldPlace {
        val block = s.panels.single { !it.auto && it.taskId == id(s, "A") }
        fun moved(by: Long) = TaskTimeRange(block.startEpochMillis + by, block.endEpochMillis + by)
        return HeldPlace(at, listOf(TaskTimeRange(moved(minOf(at, 0L)).startEpochMillis, moved(maxOf(at, 0L)).endEpochMillis)), { listOf(moved(it)) }) { position, carried ->
            val move = moved(position).let { SchedulerIntent.UpdateTaskPanel(block.id, block.taskId, block.title, it.startEpochMillis, it.endEpochMillis, PanelPins(existence = true)) }
            SchedulerReducer.reduce(s.copy(automaticSchedule = false), SchedulerIntent.DragBlock(move, carried)).copy(automaticSchedule = true)
        }
    }

    private fun planOf(held: SchedulerState, checked: List<RulePlacement>? = null) =
        SchedulerReducer.planOfHeld(held, NOW, until + 4 * HOUR, emptyList(), checked, 0L)!!

    /** What the script says is held against the plan the calendar would draw, on the breaks and by the rules that one is made for. */
    @Test
    fun a_plan_given_back_costs_nothing_over_itself() {
        for (s in listOf(ruled(false, false), ruled(true, false), ruled(false, true), ruled(true, true), ruled(true, true, "- \"A\" → no \"B\" on [r, r + 45min]"))) {
            val held = heldFrom(s, 0L).stateAt(0L)
            val plan = SchedulerDomain.planInForce(planOf(held).state, NOW)
            val what = "nights ${s.sleep}, breaks ${s.screenBreaks.isNotEmpty()}, rules ${s.userRules}"
            assertTrue(plan.size > 10)
            assertEquals(0.0, planOf(held, plan).over, what)
            // And one that is not as good costs more: a run three minutes longer, at the cost of the next.
            val k = plan.indices.first { i -> i > 0 && plan[i].endMillis == plan.getOrNull(i + 1)?.startMillis && plan[i + 1].endMillis - plan[i + 1].startMillis > 20 * MIN }
            val other = plan.toMutableList()
            other[k] = plan[k].copy(endMillis = plan[k].endMillis + 3 * MIN)
            other[k + 1] = plan[k + 1].copy(startMillis = plan[k + 1].startMillis + 3 * MIN)
            planOf(held, other).over.let { over -> assertTrue(over == null || over > 1.0, "$what: $over") }
        }
    }

    @Test
    fun with_nights_the_script_keeps_to_the_rules() = theScriptKeepsToTheRules(breaks = false, reach = 60 * MIN)

    @Test
    fun with_nights_and_breaks_the_script_keeps_to_the_rules() = theScriptKeepsToTheRules(breaks = true, reach = 20 * MIN)

    /** Nights, [breaks] and tasks they turn away: between two plans of the scheduler, what the script says keeps to the same rules. */
    private fun theScriptKeepsToTheRules(breaks: Boolean, reach: Long) = runTest {
        val s = ruled(nights = true, breaks)
        val maker = HeldScriptMaker(NOW, until, until + 4 * HOUR) { held, _, checked -> planOf(held, checked) }
        maker.meet(heldFrom(s, 0L))
        while (maker.plans < 120 && maker.extend(heldFrom(s, 0L), 1)) Unit
        val from = maker.script.cases.minOf { it.from }
        val to = maker.script.cases.maxOf { it.to }
        assertTrue(to - from >= reach, "the script goes from ${from / MIN} to ${to / MIN} min")

        val overs = LinkedHashMap<Long, Double>()
        for (position in from..to step reach / 23) {
            val place = heldFrom(s, position)
            val held = place.stateAt(position)
            val said = maker.script.at(held, place) ?: continue
            val found = planOf(held, SchedulerDomain.planInForce(said, NOW))
            found.over?.let { overs[position / 1000] = it }
            fun shown(p: TaskPanel) = p.auto && p.startEpochMillis < until && p.endEpochMillis > NOW
            fun rules(of: SchedulerState) = of.panels.filter { shown(it) && it.taskId == null }.sortedWith(compareBy({ it.startEpochMillis }, { it.restrictiveKind }))
            val (saidRules, foundRules) = rules(said) to rules(found.state)
            assertEquals(foundRules.map { it.restrictiveKind }, saidRules.map { it.restrictiveKind }, "at ${position / 1000} s: the same nights and breaks")
            for ((a, b) in saidRules.zip(foundRules)) {
                assertTrue(
                    abs(a.startEpochMillis - b.startEpochMillis) <= 2_000 && abs(a.endEpochMillis - b.endEpochMillis) <= 2_000,
                    "at ${position / 1000} s: ${a.restrictiveKind} is where the scheduler has it, $a against $b",
                )
            }
            val runs = said.panels.filter { shown(it) && it.taskId != null }.sortedBy { it.startEpochMillis }
            for ((a, b) in runs.zipWithNext()) assertTrue(a.endEpochMillis <= b.startEpochMillis + 1, "at ${position / 1000} s: one task at a time, $a then $b")
            val heldRange = place.rangesAt(position).single()
            for (run in runs) {
                assertTrue(run.endEpochMillis <= heldRange.startEpochMillis + 1 || run.startEpochMillis >= heldRange.endEpochMillis - 1, "at ${position / 1000} s: nobody is laid over the block, $run")
                for (rule in saidRules) {
                    val shared = minOf(run.endEpochMillis, rule.endEpochMillis) - maxOf(run.startEpochMillis, rule.startEpochMillis)
                    assertTrue(
                        shared <= 2_000 || !SchedulerDomain.periodRefuses(said.tasks, run.taskId, rule.restrictiveKind, said.periodKindConfig),
                        "at ${position / 1000} s: ${said.tasks[run.taskId]?.title} is not laid in ${rule.restrictiveKind}: $run in $rule",
                    )
                }
            }
        }
        assertTrue(overs.size >= 20)
        assertVeryGood("with nights${if (breaks) " and breaks" else ""}, ${maker.plans} plans, from ${from / MIN} to ${to / MIN} min", overs, fewOf = 5)
    }

    @Test
    fun the_clock_of_a_plan_stops_in_the_breaks() {
        val clock = PlanClock(1_000_000L, listOf(TaskTimeRange(1_100_000L, 1_150_000L), TaskTimeRange(1_300_000L, 1_400_000L)))
        assertEquals(50_000.0, clock.at(1_050_000L))
        assertEquals(100_000.0, clock.at(1_100_000L), "a break is one instant of it")
        assertEquals(100_000.0, clock.at(1_120_000L))
        assertEquals(100_000.0, clock.at(1_150_000L))
        assertEquals(150_000.0, clock.at(1_200_000L))
        assertEquals(350_000.0, clock.at(1_500_000L))
        // A run over both breaks comes out in three pieces, as long together as on the clock.
        assertEquals(
            listOf(TaskTimeRange(1_050_000L, 1_100_000L), TaskTimeRange(1_150_000L, 1_300_000L), TaskTimeRange(1_400_000L, 1_450_000L)),
            clock.spans(50_000.0, 300_000.0),
        )
        // One that starts as a break ends does not leave a piece before it.
        assertEquals(listOf(TaskTimeRange(1_150_000L, 1_200_000L)), clock.spans(100_000.0, 150_000.0))
    }
}
