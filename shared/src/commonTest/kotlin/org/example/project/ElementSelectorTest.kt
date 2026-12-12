package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.ChronoEntry
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TimerEntry
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * User rule 2026-12-10: *"If the user wants to do an action for several elements at once, but it is not a value, a button B
 * will show a single element selector as a child of the action row"*; *"I mean every action rows that do actions"*; *"when
 * the user selects impossible elements, the action parent gets red with messages"*; *"The start button is a two state
 * button, so the possible values should be only two"*, *"the three states variable is computed from two variables (the
 * start and reset button)"*.
 */
class ElementSelectorTest {
    private val now = 1_000_000L

    private val account: SchedulerState = SchedulerState.empty().let { it.copy(
        tasks = it.tasks + (TaskId("a") to Task(TaskId("a"), "A")),
        timers = listOf(
            TimerEntry(id = "idle", label = "idle"),
            TimerEntry(id = "paused", label = "paused", remainingMillis = 60_000L),
            TimerEntry(id = "running", label = "running", endsAtMillis = now + 60_000L),
        ),
        chronos = listOf(
            ChronoEntry(id = "c0", label = "zero"),
            ChronoEntry(id = "c1", label = "banked", bankedMillis = 5_000L),
            ChronoEntry(id = "c2", label = "counting", startedAtMillis = now - 1_000L),
        ),
    ) }

    private fun rows(state: SchedulerState, kind: Kind) = SearchDomain.results(state, setOf(kind), "").filter { it.kind == kind }

    @Test
    fun every_action_row_that_does_something_has_b_and_no_value_has_two() {
        for (action in SearchDomain.SELECTOR_ACTIONS) {
            // B of a value is its pairs: an action doing something holds none.
            assertTrue(action in SearchDomain.NO_VALUE_ACTIONS || SearchDomain.isSetAction(action), "$action is a value and does something")
            assertTrue(action.label != "New", "$action makes an element, acts on none")
        }
        // Every command of the actions section has it.
        for (command in listOf(
            AddedAction.TaskEdit, AddedAction.TaskGoToTree, AddedAction.TaskGoToCalendar, AddedAction.TaskAddUnder, AddedAction.TaskStartNow,
            AddedAction.TaskDelete, AddedAction.TimerDuplicate, AddedAction.AlarmTimeNow, AddedAction.ElementAddParent, AddedAction.TaskGoal,
        )) assertTrue(SearchDomain.hasElementSelector(command), "$command has no B")
        assertEquals(false, SearchDomain.hasElementSelector(AddedAction.TaskMinimumTime))
    }

    @Test
    fun an_element_of_another_kind_in_the_selector_turns_the_row_red() {
        val timers = rows(account, Kind.Timer)
        val task = rows(account, Kind.Task).filter { SearchDomain.keyOf(it) == SearchDomain.taskKey(TaskId("a")) }
        assertNull(SearchDomain.selectorProblem(AddedAction.TimerDelete, timers))
        val red = assertNotNull(SearchDomain.selectorProblem(AddedAction.TimerDelete, timers + task))
        assertTrue("not a timer" in red.warning && "A" in red.warning, red.warning)
        assertTrue("does nothing" in red.explanation, red.explanation)
        // About any element: anything goes.
        assertNull(SearchDomain.selectorProblem(AddedAction.ElementAddParent, timers + task))
        // A run's reset, and a menu's step, are judged the same way.
        assertNotNull(SearchDomain.selectorProblem(Kind.Timer, "Reset", task))
    }

    /** User 2026-12-12: *"the pop-up window should only show timer elements and a timer creation element"*. */
    @Test
    fun the_selector_s_window_lists_the_action_s_kind_and_its_creation_row() {
        fun listed(kind: Kind?) = SearchDomain.elementSelectorConfig(kind).let { SearchDomain.results(account, it.kinds, it.query, filters = it.filters, sorts = it.sorts) }
        val timers = listed(Kind.Timer)
        assertEquals(Kind.Creation.name + "/" + Kind.Timer.name, SearchDomain.keyOf(timers.first()), "\"New timer\" first")
        assertEquals(setOf("Timer/idle", "Timer/paused", "Timer/running"), timers.drop(1).map(SearchDomain::keyOf).toSet())
        // Every action of one kind: nothing its own red row would refuse, as the window opens.
        for (action in SearchDomain.SELECTOR_ACTIONS) {
            val kind = action.section ?: continue
            assertEquals(setOf(kind), SearchDomain.elementSelectorConfig(kind).kinds, "$action")
        }
        // About any element: every kind.
        assertTrue(listed(null).map { it.kind }.containsAll(listOf(Kind.Timer, Kind.Chrono, Kind.Task)))
    }

    @Test
    fun a_selector_s_window_kept_by_an_older_build_opens_on_its_kind_and_the_user_s_choice_stays() {
        val opened = SearchDomain.elementSelectorConfig(Kind.Timer)
        // What the previous build wrote: the pair's field's context, every type.
        val older = SearchDomain.Config.decode(SearchDomain.contextFieldConfig(emptyList()).copy(addedFor = "").encode())!!
        assertEquals(opened, SearchDomain.elementSelectorKept(older, opened))
        val widened = SearchDomain.Config.decode(opened.copy(kinds = setOf(Kind.Timer, Kind.Task), addedFor = "").encode())!!
        assertEquals(setOf(Kind.Timer, Kind.Task), SearchDomain.elementSelectorKept(widened, opened).kinds)
    }

    @Test
    fun a_run_s_value_is_its_start_button_s_two_states() {
        for ((action, kind) in listOf(AddedAction.TimerRun to Kind.Timer, AddedAction.ChronoRun to Kind.Chrono)) {
            val elements = rows(account, kind)
            val pairs = SearchDomain.actionContextPairs(account, action, elements)
            // Idle and paused share "stopped"; the running one is the other pair.
            assertEquals(2, pairs.size, "$action: $pairs")
            val said = elements.associate { SearchDomain.keyOf(it) to SearchDomain.pairValueText(account, action, it) }
            assertEquals(setOf(SearchDomain.RUN_RUNNING, SearchDomain.RUN_STOPPED), said.values.toSet())
        }
    }

    @Test
    fun the_start_button_given_and_the_reset_button_pressed_on_a_selector_s_elements() {
        val keys = listOf("Timer/idle", "Timer/paused", "Timer/running", "Chrono/c0", "Chrono/c1", "Chrono/c2")
        fun run(state: SchedulerState, intents: List<SchedulerIntent>) = intents.fold(state) { s, i -> SchedulerReducer.reduce(s, i) }
        val started = run(account, SearchDomain.runValueIntents(account, keys, running = true, nowMillis = now))
        assertTrue(started.timers.all { it.running } && started.chronos.all { it.running }, "every one running")
        val stopped = run(started, SearchDomain.runValueIntents(started, keys, running = false, nowMillis = now + 1_000L))
        assertTrue(stopped.timers.none { it.running } && stopped.chronos.none { it.running }, "none running")
        // Stopping leaves an idle one idle: idle or paused is the reset button's.
        assertEquals(emptyList(), SearchDomain.runValueIntents(account, listOf("Timer/idle", "Chrono/c0"), running = false, nowMillis = now))
        val reset = run(stopped, SearchDomain.runResetIntents(stopped, keys))
        assertTrue(reset.timers.all { it.idle } && reset.chronos.all { it.idle }, "every one idle")
        // Nothing to reset: nothing written.
        assertEquals(emptyList(), SearchDomain.runResetIntents(reset, keys))
    }
}
