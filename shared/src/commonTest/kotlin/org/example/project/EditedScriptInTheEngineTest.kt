package org.example.project

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.GeneratedScript
import org.example.project.scheduler.domain.LineMode
import org.example.project.scheduler.domain.LineModes
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.ScriptInWords
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.RulePlacement
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.persistence.ActiveSessionRecord
import org.example.project.scheduler.persistence.ActiveSessionStore
import org.example.project.scheduler.persistence.FrozenScreenBreakStore
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * `docs/scheduler/scheduler requirements.md`: *"The generated script is changed only when the generator finds a new one or
 * the user edits it"* and *"Edits from the user (including mode switches) win over what is on the line"* — the script the
 * user edited, in the running engine: what they wrote in it is done when its trigger is met, and a run that started before
 * the edit puts nothing over it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EditedScriptInTheEngineTest {
    private val SEC = 1_000L
    private val MIN = 60 * SEC
    private val HOUR = 60 * MIN
    private val T0 = 1_700_000_000_000L
    private val REACH = 6 * HOUR

    private val clock = SchedulerReducer.clock

    @AfterTest
    fun restore() {
        SchedulerReducer.clock = clock
        SchedulerReducer.frozenScreenBreaks = { null }
    }

    private class Harness(val engine: SchedulerEngine, val vm: TaskSchedulerViewModel, val stages: MutableList<Long>) {
        /** Asked at each stage of a run, in it. */
        var atStage: () -> Unit = {}
        var active = true
    }

    private class Sessions : ActiveSessionStore {
        val rows = LinkedHashMap<Pair<String, Long>, ActiveSessionRecord>()
        override fun loadActiveSessions(): List<ActiveSessionRecord> = rows.values.sortedBy { it.startMillis }
        override fun saveActiveSessions(records: List<ActiveSessionRecord>) = records.forEach { rows[it.deviceId to it.startMillis] = it }
        override fun deleteActiveSessionsForDevice(deviceId: String) { rows.keys.removeAll { it.first == deviceId } }
    }

    private fun account(): SchedulerState {
        var s = SchedulerState.empty().copy(sleep = SleepSchedule(sleepDurationMinutes = 0), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS, modeSwitches = LineModes.switched(emptyList(), LineMode.IntensiveWhenScreenOn, false, 0L))
        for ((i, title) in listOf("Read", "Write", "Walk").withIndex()) {
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[i], title))
        }
        return s.worked("Read", T0 - 58 * MIN, T0)
    }

    private fun TestScope.harness(initial: SchedulerState = account(), atStage: Harness.() -> Unit = {}): Harness {
        val scheduler = testScheduler
        val vm = TaskSchedulerViewModel(initial = initial, store = null, saveDispatcher = Dispatchers.Default)
        val appClock = object : AppClock { override fun nowMillis(): Long = T0 + scheduler.currentTime }
        SchedulerReducer.clock = appClock
        lateinit var h: Harness
        val engine = SchedulerEngine(
            vm = vm, clock = appClock,
            scope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job])),
            deviceKind = DeviceKind.Desktop, tz = TimeZone.UTC, screenActive = { h.active }, speak = {}, postNotification = { _, _, _ -> },
            runReachMillis = REACH, activeSessionStore = Sessions(),
            frozenBreakStore = object : FrozenScreenBreakStore {
                override fun loadFrozenScreenBreaks(): FrozenScreenBreaks = anchoredRecord(T0 - 58 * MIN).copy(untilMillis = T0, lineMillis = T0)
                override fun saveFrozenScreenBreaks(
                    added: List<BankedBreak>, untilMillis: Long, lineMillis: Long, pruneBeforeMillis: Long, removed: List<BankedBreak>, machine: BreakMachine.State?,
                ) = Unit
            },
        )
        h = Harness(engine, vm, ArrayList())
        engine.stageSink = { h.stages += it; h.atStage() }
        h.atStage()
        engine.start()
        goTo(1)
        return h
    }

    private fun TestScope.goTo(atMillis: Long) {
        testScheduler.advanceTimeBy(atMillis - testScheduler.currentTime)
        runCurrent()
    }

    private val TestScope.now: Long get() = T0 + testScheduler.currentTime

    private fun TestScope.edit(h: Harness, change: (String) -> String) {
        val shown = ScriptInWords.textOf(h.vm.state.value, now)
        h.vm.dispatch(SchedulerIntent.EditScript(shown, change(shown), now))
        assertNull(h.vm.state.value.editRefusal, "refused: ${h.vm.state.value.editRefusal}")
    }

    private fun Harness.task(title: String): TaskId = vm.state.value.tasks.values.single { it.title == title }.id

    /** Who the plan has on [from, to), beside the breaks. */
    private fun Harness.who(from: Long, to: Long): Set<String> =
        SchedulerDomain.planInForce(vm.state.value, from).filter { it.startMillis < to && it.endMillis > from }.mapTo(LinkedHashSet()) { vm.state.value.tasks[it.taskId]!!.title }

    private fun TestScope.at(millis: Long) = ScriptInWords.instantText(millis, now)

    @Test
    fun what_the_user_wrote_for_a_position_of_the_chip_is_done_when_it_comes_there() = runTest {
        val h = harness()
        goTo(10 * MIN)
        val due = T0 + 90 * MIN
        edit(h) { "$it\nif the chip is at or after ${at(due)}, then put \"Walk\" on (${at(due)}, ${at(due + 20 * MIN)}]." }
        val script = h.vm.state.value.script
        h.stages.clear()
        goTo(90 * MIN - 1)
        assertEquals(script.users, h.vm.state.value.script.users)
        goTo(90 * MIN + 1)
        assertEquals(emptyList(), h.vm.state.value.script.users, "done, once")
        assertEquals(setOf("Walk"), h.who(due, due + 20 * MIN))
        assertEquals(emptyList(), h.stages, "and no run of the generator: nothing asked for one")
        goTo(95 * MIN)
        assertEquals(setOf("Walk"), h.who(now, due + 20 * MIN), "it stays")
    }

    @Test
    fun a_run_the_user_asks_for_at_an_instant_is_run_then() = runTest {
        val h = harness()
        goTo(10 * MIN)
        val before = h.vm.state.value.script
        edit(h) { "$it\nif the chip is at or after ${at(T0 + 30 * MIN)}, then run the generator again." }
        h.stages.clear()
        goTo(30 * MIN - 1)
        assertEquals(emptyList(), h.stages)
        goTo(30 * MIN + 5 * SEC)
        assertTrue(h.stages.isNotEmpty(), "the generator ran")
        assertEquals(GeneratedScript.By.Big, h.vm.state.value.script.by)
        assertEquals(emptyList(), h.vm.state.value.script.users)
        assertEquals(before.plannedFromMillis, h.vm.state.value.script.plannedFromMillis, "going on from the script in force")
    }

    @Test
    fun an_edit_made_while_a_run_is_in_flight_stands_and_the_run_goes_on_from_it() = runTest {
        val h = harness(account())
        // The rules change: a run from scratch, which the user edits the script of in the middle.
        var edited = false
        lateinit var where: LongRange
        goTo(10 * MIN)
        h.vm.dispatch(SchedulerIntent.SetTaskMinimumTime(h.task("Read"), 30))
        runCurrent() // (the instantaneous scheduler's answer; the big one waits for the changes to stop)
        h.stages.clear()
        h.atStage = {
            val s = h.vm.state.value.script
            if (!edited && s.runGoesOn && s.plannedFromMillis > T0 + 10 * MIN && s.untilMillis > now + HOUR) {
                edited = true
                val s = h.vm.state.value
                val run = SchedulerDomain.planInForce(s, now).first { it.taskId != h.task("Walk") && it.endMillis - maxOf(it.startMillis, now) > 5 * MIN }
                where = maxOf(run.startMillis, now + SEC).let { it - it % SEC + SEC }..run.endMillis.let { it - it % SEC }
                val always = "if the chip is at or after ${at(now)}, then"
                edit(h) { "$it\n$always put \"Walk\" on (${at(where.first)}, ${at(where.last)}]." }
            }
        }
        goTo(11 * MIN)
        assertTrue(edited)
        assertEquals(setOf("Walk"), h.who(where.first, where.last), "the edit stands")
        val script = h.vm.state.value.script
        assertEquals(GeneratedScript.By.Big, script.by, "and the run went on")
        assertTrue(!script.runGoesOn && script.untilMillis >= T0 + REACH, "to its end: ${(script.untilMillis - T0) / MIN} min")
        assertEquals(SchedulerDomain.schedulingSignature(h.vm.state.value), script.signature)
    }

    @Test
    fun what_the_user_wrote_for_an_action_in_a_break_is_done_at_that_action() = runTest {
        val h = harness()
        goTo(MIN) // (the 5min break falls at 2 min)
        edit(h) {
            it.replace("; run the generator again.", ".") +
                "\nif the chip is on \"user action\" and is on \"5min break\", then from the chip, put \"Walk\" on (5min, 25min]."
        }
        goTo(3 * MIN)
        h.engine.userAction()
        goTo(3 * MIN + SEC)
        val acted = T0 + 3 * MIN
        assertEquals(setOf("Walk"), h.who(acted + 5 * MIN + SEC, acted + 25 * MIN - SEC), "right of the break the action moved")
        assertEquals(1, h.vm.state.value.script.users.size, "and again at the next one")
        h.stages.clear()
        goTo(12 * MIN)
        assertEquals(emptyList(), h.stages, "the script no longer asks for a run at the break's end")
        assertEquals(setOf("Walk"), h.who(now, acted + 25 * MIN - SEC))
    }

    @Test
    fun what_the_user_wrote_for_a_mode_transition_is_done_at_it() = runTest {
        val h = harness()
        goTo(10 * MIN)
        edit(h) { "$it\nif 1 mode transition happened, then from the chip, put \"Walk\" on (0, 15min]." }
        goTo(20 * MIN)
        assertEquals(1, h.vm.state.value.script.users.size)
        h.active = false // every device locked
        h.engine.onPlatformActivityChanged()
        goTo(20 * MIN + 2 * SEC)
        assertEquals(emptyList(), h.vm.state.value.script.users, "done, once")
        assertEquals(setOf("Walk"), h.who(now, now + 14 * MIN))
    }

    @Test
    fun a_script_that_asks_for_no_run_at_an_edit_of_the_rules_is_held_to_them_and_goes_on() = runTest {
        val h = harness()
        goTo(10 * MIN)
        edit(h) { t -> t.lines().filterNot { "the user edits" in it }.joinToString("\n") }
        val script = h.vm.state.value.script
        val runs = SchedulerDomain.planInForce(h.vm.state.value, now)
        h.stages.clear()
        h.vm.dispatch(SchedulerIntent.SetTaskMinimumTime(h.task("Read"), 31))
        goTo(11 * MIN)
        assertEquals(emptyList(), h.stages, "no run")
        val after = h.vm.state.value
        assertEquals(SchedulerDomain.schedulingSignature(after), assertNotNull(after.script.signature))
        assertEquals(script.untilMillis, after.script.untilMillis, "what it placed is kept, not ten seconds of it")
        assertEquals(whole(runs), whole(SchedulerDomain.planInForce(after, now)))
    }

    /** [runs] ahead of the line, those of a task that meet as one: a step of the generator stores a run in pieces. */
    private fun TestScope.whole(runs: List<RulePlacement>): List<Triple<String, Long, Long>> {
        val out = ArrayList<Triple<String, Long, Long>>()
        for (r in runs.sortedBy { it.startMillis }) {
            if (r.endMillis <= now) continue
            val last = out.lastOrNull()
            if (last != null && last.first == r.taskId.value && r.startMillis <= last.third) out[out.size - 1] = last.copy(third = r.endMillis)
            else out += Triple(r.taskId.value, maxOf(r.startMillis, now), r.endMillis)
        }
        return out
    }
}
