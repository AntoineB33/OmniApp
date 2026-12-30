package org.example.project

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.LineMode
import org.example.project.scheduler.domain.LineModes
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.persistence.FrozenScreenBreakStore
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.platform.VoiceUtterance
import org.example.project.scheduler.state.NotificationTitles
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * `docs/scheduler/default constraints and optimization goals.md` § *Default warning messages*: *""eye rest and moving" has a warning 30
 * seconds beforehand"* — the kind's own "Notifications before", said for the breaks the machine lays, which are in no plan.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BreakWarningTest {
    private val SEC = 1_000L
    private val MIN = 60 * SEC
    private val HOUR = 60 * MIN
    private val T0 = 1_700_000_000_000L

    private val clockBefore = SchedulerReducer.clock

    @AfterTest
    fun restore() {
        SchedulerReducer.frozenScreenBreaks = { null }
        SchedulerReducer.clock = clockBefore
    }

    private class Harness(val engine: SchedulerEngine, val vm: TaskSchedulerViewModel, val spoken: List<Pair<Long, VoiceUtterance>>, val posted: List<Triple<Long, String, String>>) {
        var unlocked = true
        val warnings get() = posted.filter { it.second == PeriodKinds.periodTitle(PeriodKinds.BREAK_5MIN) }.map { it.first }
        val starts get() = posted.filter { it.second == NotificationTitles.SCREEN_BREAK }.map { it.first }
    }

    /** At work since 58 min, a break due 2 min after [T0]; the default mode unless [breaksEntered]. */
    private fun TestScope.harness(
        breaksEntered: Boolean = false,
        device: DeviceKind = DeviceKind.Desktop,
        edit: (SchedulerState) -> SchedulerState = { it },
    ): Harness {
        val scheduler = testScheduler
        var empty = SchedulerState.empty().copy(sleep = SleepSchedule(sleepDurationMinutes = 0), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        if (breaksEntered) empty = empty.copy(modeSwitches = LineModes.switched(emptyList(), LineMode.IntensiveWhenScreenOn, false, 0L))
        val from = T0 - 58 * MIN
        val vm =
            TaskSchedulerViewModel(
                initial = edit(SchedulerReducer.reduce(empty, SchedulerIntent.SetCellTitle(empty.lists[empty.rootListId]!!.cellIds[0], "A")).worked("A", from, T0)),
                store = null, saveDispatcher = Dispatchers.Default,
            )
        val spoken = mutableListOf<Pair<Long, VoiceUtterance>>()
        val posted = mutableListOf<Triple<Long, String, String>>()
        lateinit var h: Harness
        val clock = object : AppClock { override fun nowMillis(): Long = T0 + scheduler.currentTime }
        SchedulerReducer.clock = clock
        var unlocked = { true }
        val engine =
            SchedulerEngine(
                vm = vm,
                clock = clock,
                scope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job])),
                deviceKind = device,
                tz = TimeZone.UTC,
                screenActive = { unlocked() },
                speak = { spoken += scheduler.currentTime to it },
                stopSpeech = {},
                postNotification = { title, message, _ -> posted += Triple(scheduler.currentTime, title, message) },
                runReachMillis = 60 * MIN,
                frozenBreakStore = object : FrozenScreenBreakStore {
                    override fun loadFrozenScreenBreaks(): FrozenScreenBreaks = anchoredRecord(from).copy(untilMillis = T0, lineMillis = T0)
                    override fun saveFrozenScreenBreaks(
                        added: List<BankedBreak>, untilMillis: Long, lineMillis: Long, pruneBeforeMillis: Long, removed: List<BankedBreak>, machine: BreakMachine.State?,
                    ) = Unit
                },
            )
        h = Harness(engine, vm, spoken, posted)
        unlocked = { h.unlocked }
        engine.start()
        runCurrent()
        return h
    }

    private fun TestScope.goTo(atMillis: Long) {
        testScheduler.advanceTimeBy(atMillis - testScheduler.currentTime)
        runCurrent()
    }

    @Test
    fun a_break_is_warned_of_thirty_seconds_before_it_is_announced() {
        for (entered in listOf(false, true)) runTest {
            val h = harness(breaksEntered = entered)
            goTo(6 * MIN)
            val start = h.starts.single()
            assertEquals(listOf(start - 30 * SEC), h.warnings, "entered=$entered")
            assertTrue(h.posted.first { it.first == h.warnings.single() }.third.startsWith("Starts in 30 s, at "), h.posted.toString())
            assertTrue(h.spoken.any { it.second.text == PeriodKinds.periodTitle(PeriodKinds.BREAK_5MIN) + " in 30 seconds." })
        }
    }

    @Test
    fun a_break_waiting_for_the_screen_is_warned_of_once_however_long_the_user_goes_on() = runTest {
        val h = harness()
        for (s in 0..60 * 60 step 20) { goTo(s * SEC); h.engine.userAction(); runCurrent() }
        assertEquals(1, h.starts.size)
        assertEquals(1, h.warnings.size)
    }

    @Test
    fun a_break_cut_and_started_again_is_not_warned_of_again_and_the_next_one_is() = runTest {
        val h = harness(breaksEntered = true)
        for (s in 0..200 step 10) { goTo(s * SEC); h.engine.userAction(); runCurrent() }
        goTo(30 * MIN)
        assertEquals(1, h.warnings.size)
        goTo(90 * MIN)
        // (the first is announced again where the action cut it)
        assertEquals(3, h.starts.size, h.posted.toString())
        assertEquals(listOf(h.starts.first(), h.starts.last()).map { it - 30 * SEC }, h.warnings)
    }

    @Test
    fun a_locked_device_says_nothing() = runTest {
        val h = harness()
        goTo(MIN)
        h.unlocked = false
        h.engine.onPlatformActivityChanged()
        goTo(6 * MIN)
        assertEquals(emptyList(), h.warnings)
    }

    @Test
    fun the_user_changes_the_lead_or_removes_it() {
        for (leads in listOf(emptyList(), listOf(MIN, 10 * SEC))) runTest {
            val h = harness { SchedulerReducer.reduce(it, SchedulerIntent.SetPeriodNotices(PeriodKinds.BREAK_5MIN, leads)) }
            goTo(6 * MIN)
            assertEquals(leads.map { h.starts.single() - it }, h.warnings)
        }
    }

    @Test
    fun what_an_older_build_wrote_of_an_eye_break_is_no_choice_of_none() {
        val payload = SchedulerStateCodec.encode(SchedulerState.empty())
        fun read(row: String) =
            assertNotNull(SchedulerStateCodec.decode(JsonObject(Json.parseToJsonElement(payload).jsonObject + ("periodKindStyles" to Json.parseToJsonElement("[$row]"))).toString()))
                .periodKindConfig.notices(PeriodKinds.BREAK_5MIN)
        val id = PeriodKinds.BREAK_5MIN
        assertEquals(listOf(30 * SEC), read("""{"id":"$id","drawing":"Crosses","folded":true,"notices":[]}"""))
        assertEquals(listOf(MIN), read("""{"id":"$id","drawing":"Crosses","folded":true,"notices":[60000]}"""))
        // Removed since: that is the user's, and it stays, in the state and in the unit that did it.
        val none = SchedulerReducer.reduce(SchedulerState.empty(), SchedulerIntent.SetPeriodNotices(id, emptyList()))
        val back = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(none)))
        assertEquals(emptyList(), back.periodKindConfig.notices(id))
        val undone = SchedulerReducer.reduce(back, SchedulerIntent.Undo)
        assertEquals(listOf(30 * SEC), undone.periodKindConfig.notices(id))
        assertEquals(emptyList(), SchedulerReducer.reduce(undone, SchedulerIntent.Redo).periodKindConfig.notices(id))
    }
}
