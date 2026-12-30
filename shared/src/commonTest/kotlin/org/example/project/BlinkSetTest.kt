package org.example.project

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.BlinkSet
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.DeviceAssociation
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.LineMode
import org.example.project.scheduler.domain.LineModes
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.UserActions
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.ActiveSessionRecord
import org.example.project.scheduler.persistence.ActiveSessionStore
import org.example.project.scheduler.persistence.FrozenScreenBreakStore
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.platform.VoiceCue
import org.example.project.scheduler.platform.VoiceUtterance
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.SnapshotMerge
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/** "15 squeeze-blinks" of `default constraints and optimization goals.md`: spread over the day, and guided where the line comes to one ([BlinkSet]). */
@OptIn(ExperimentalCoroutinesApi::class)
class BlinkSetTest {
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

    private class Harness(val engine: SchedulerEngine, val vm: TaskSchedulerViewModel, val spoken: List<Pair<Long, VoiceUtterance>>, val posted: List<String>, val cuts: () -> Int) {
        var unlocked = true
        val tones get() = spoken.filter { it.second.cue == VoiceCue.BlinkCycle }.map { it.first }
        val prompts get() = posted.count { BlinkSet.PROMPT in it }
    }

    /** Awake since 18:00, at work since 4 h and with no break since 58 min: one is due 2 min after [T0] (22:13), where the first set of the day is. */
    private fun TestScope.harness(
        breaksEntered: Boolean = false,
        device: DeviceKind = DeviceKind.Desktop,
        sessions: ActiveSessionStore? = null,
        edit: (SchedulerState) -> SchedulerState = { it },
    ): Harness {
        val scheduler = testScheduler
        var empty = SchedulerState.empty().copy(sleep = SleepSchedule(wakeMinutes = 18 * 60, goalWakeMinutes = 18 * 60), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        if (breaksEntered) empty = empty.copy(modeSwitches = LineModes.switched(emptyList(), LineMode.IntensiveWhenScreenOn, false, 0L))
        val from = T0 - 58 * MIN
        val vm =
            TaskSchedulerViewModel(
                initial = edit(SchedulerReducer.reduce(empty, SchedulerIntent.SetCellTitle(empty.lists[empty.rootListId]!!.cellIds[0], "A")).worked("A", T0 - 4 * HOUR, T0)),
                store = null, saveDispatcher = Dispatchers.Default,
            )
        val spoken = mutableListOf<Pair<Long, VoiceUtterance>>()
        val posted = mutableListOf<String>()
        var cuts = 0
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
                stopSpeech = { cuts++ },
                postNotification = { _, message, _ -> posted += message },
                runReachMillis = 60 * MIN,
                activeSessionStore = sessions,
                frozenBreakStore = object : FrozenScreenBreakStore {
                    override fun loadFrozenScreenBreaks(): FrozenScreenBreaks = anchoredRecord(from).copy(untilMillis = T0, lineMillis = T0)
                    override fun saveFrozenScreenBreaks(
                        added: List<BankedBreak>, untilMillis: Long, lineMillis: Long, pruneBeforeMillis: Long, removed: List<BankedBreak>, machine: BreakMachine.State?,
                    ) = Unit
                },
            )
        h = Harness(engine, vm, spoken, posted) { cuts }
        unlocked = { h.unlocked }
        engine.start()
        runCurrent()
        return h
    }

    private fun TestScope.goTo(atMillis: Long) {
        testScheduler.advanceTimeBy(atMillis - testScheduler.currentTime)
        runCurrent()
    }

    private val whole = List(BlinkSet.BLINKS) { it * BlinkSet.CYCLE_MILLIS }

    @Test
    fun the_break_announced_guides_fifteen_blinks_in_the_default_mode_and_where_breaks_are_entered() {
        for (entered in listOf(false, true)) runTest {
            val h = harness(breaksEntered = entered)
            goTo(5 * MIN)
            assertEquals(1, h.prompts, "asked for by the announcement (entered=$entered)")
            assertTrue(h.spoken.any { BlinkSet.PROMPT in it.second.text }, "and said")
            val first = h.tones.first()
            assertTrue(first in 2 * MIN + BlinkSet.SETTLE_MILLIS..2 * MIN + BlinkSet.SETTLE_MILLIS + 2 * SEC, "ten seconds after it: $first")
            assertEquals(whole, h.tones.map { it - first })
            assertEquals(listOf(first + BlinkSet.LENGTH_MILLIS), h.spoken.filter { it.second.cue == VoiceCue.BlinkOpen }.map { it.first }, "the first step's sound at the end")
            assertTrue(BlinkSet.DONE in h.posted)
            assertEquals(listOf(T0 + first), h.vm.state.value.blinkSets)
        }
    }

    @Test
    fun no_set_is_asked_for_less_than_three_hours_after_the_last() = runTest {
        val h = harness { it.copy(blinkSets = listOf(T0 - 2 * HOUR)) }
        goTo(5 * MIN)
        assertTrue(h.posted.isNotEmpty(), "the break itself is announced")
        assertEquals(0, h.prompts)
        assertEquals(emptyList(), h.tones)
        assertEquals(listOf(T0 - 2 * HOUR), h.vm.state.value.blinkSets)
        val next = h.engine.blinkSetsAhead.value.first()
        assertTrue(next - (T0 - 2 * HOUR) in 3 * HOUR..8 * HOUR, "${(next - T0) / MIN} min")
    }

    @Test
    fun one_the_user_placed_rings_where_they_placed_it() = runTest {
        val at = T0 + 30 * MIN
        val h = harness { it.copy(panels = it.panels + TaskPanel(id = "mine", taskId = null, title = "15 squeeze-blinks", startEpochMillis = at, endEpochMillis = at + 90 * SEC, periodKind = PeriodKinds.SQUEEZE_BLINKS)) }
        goTo(40 * MIN)
        assertEquals(1, h.prompts, "and the break before it has none")
        assertEquals(30 * MIN + BlinkSet.SETTLE_MILLIS, h.tones.first())
        assertEquals(BlinkSet.BLINKS, h.tones.size)
    }

    @Test
    fun a_sentence_finished_only_puts_the_tones_off() = runTest {
        val h = harness()
        for (s in 0..20 step 4) { goTo(2 * MIN + s * SEC + 500); h.engine.userAction(); runCurrent() }
        goTo(6 * MIN)
        assertEquals(2 * MIN + 20 * SEC + 500 + BlinkSet.SETTLE_MILLIS, h.tones.first())
        assertEquals(BlinkSet.BLINKS, h.tones.size)
        assertEquals(1, h.vm.state.value.blinkSets.size)
    }

    @Test
    fun an_action_during_the_tones_stops_them_and_the_set_stays_due() = runTest {
        val h = harness()
        goTo(2 * MIN + 40 * SEC)
        val heard = h.tones.size
        assertTrue(heard in 1 until BlinkSet.BLINKS)
        val cuts = h.cuts()
        h.engine.userAction()
        assertEquals(cuts + 1, h.cuts(), "the tone sounding is cut at once")
        goTo(10 * MIN)
        assertEquals(heard, h.tones.size, "and none starts again in this break")
        assertEquals(emptyList(), h.vm.state.value.blinkSets)
        assertFalse(BlinkSet.DONE in h.posted)
    }

    @Test
    fun a_user_who_works_through_hears_no_tone() = runTest {
        val h = harness()
        for (s in 0..180 step 5) { goTo(2 * MIN + s * SEC); h.engine.userAction(); runCurrent() }
        goTo(12 * MIN)
        assertEquals(1, h.prompts)
        assertEquals(emptyList(), h.tones)
        assertEquals(emptyList(), h.vm.state.value.blinkSets)
    }

    @Test
    fun a_lock_stops_the_set_but_a_phones_screen_going_off_does_not() {
        for (device in listOf(DeviceKind.Desktop, DeviceKind.Phone)) runTest {
            val h = harness(device = device)
            goTo(2 * MIN + 40 * SEC)
            val heard = h.tones.size
            h.unlocked = false
            h.engine.onPlatformActivityChanged()
            goTo(6 * MIN)
            assertEquals(if (device == DeviceKind.Phone) BlinkSet.BLINKS else heard, h.tones.size, "$device")
            assertEquals(device == DeviceKind.Phone, h.vm.state.value.blinkSets.isNotEmpty(), "$device")
        }
    }

    private class Sessions(var rows: List<ActiveSessionRecord>) : ActiveSessionStore {
        override fun loadActiveSessions(): List<ActiveSessionRecord> = rows
        override fun saveActiveSessions(records: List<ActiveSessionRecord>) {
            val keys = records.map { it.deviceId to it.startMillis }.toSet()
            rows = (rows.filter { (it.deviceId to it.startMillis) !in keys } + records).sortedBy { it.startMillis }
        }
        override fun deleteActiveSessionsForDevice(deviceId: String) { rows = rows.filter { it.deviceId != deviceId } }
    }

    @Test
    fun the_device_last_used_alone_guides() {
        // The phone was used 30 s in; this computer before it, then after it.
        for (usedHereAt in listOf(10 * SEC, 60 * SEC)) runTest {
            val phone = UserActions.grown(null, DeviceAssociation.actionsDeviceId("phone"), listOf((T0 + 30 * SEC) / 1000), T0 + 30 * SEC)
            val h = harness(sessions = Sessions(phone))
            goTo(usedHereAt)
            h.engine.userAction()
            goTo(90 * SEC)
            h.engine.refreshDerivedPausesAndWait()
            assertTrue((T0 + 30 * SEC) / 1000 in h.engine.userActions, "the phone's action is known here")
            goTo(6 * MIN)
            val here = usedHereAt > 30 * SEC
            assertEquals(if (here) 1 else 0, h.prompts, "used here at $usedHereAt")
            assertEquals(if (here) BlinkSet.BLINKS else 0, h.tones.size, "used here at $usedHereAt")
        }
    }

    @Test
    fun two_devices_sets_are_all_kept() {
        val s = SchedulerState.empty()
        fun with(vararg at: Long) = SchedulerStateCodec.encodeSnapshot(s.copy(blinkSets = at.toList()))
        val before = T0 - 4 * HOUR
        for ((local, remote) in listOf(T0 to T0 + HOUR, T0 + HOUR to T0)) {
            val merged = assertNotNull(SchedulerStateCodec.decodeSnapshot(assertNotNull(SnapshotMerge.merge(with(before), with(before, local), with(before, remote)))))
            assertEquals(listOf(before, T0, T0 + HOUR), merged.blinkSets, "$local and $remote")
        }
    }

    @Test
    fun the_switch_is_an_action_of_the_eye_breaks_alone() {
        fun offered(kind: String): Boolean {
            val added = listOf(SearchDomain.ItemResult(SearchDomain.Kind.RestrictivePeriod, kind, kind, ""))
            val actions = SearchDomain.actionsFor(SearchDomain.addedActions("", SearchDomain.Kind.entries.toSet(), SearchDomain.actionKindsOf(added)), added)
            fun holds(g: SearchDomain.ActionGroup): Boolean = SearchDomain.AddedAction.PeriodGuidesBlinks in g.actions || g.inner.any(::holds)
            return SearchDomain.actionGroups(actions, added).any(::holds)
        }
        assertTrue(offered(PeriodKinds.BREAK_5MIN))
        assertFalse(offered(PeriodKinds.SLEEP))
        assertFalse(offered(PeriodKinds.NO_SCREEN))
    }

    @Test
    fun the_switch_and_the_mutes_silence_it() {
        val quiet =
            listOf<(SchedulerState) -> SchedulerState>(
                { SchedulerReducer.reduce(it, SchedulerIntent.SetPeriodGuidesBlinks(PeriodKinds.BREAK_5MIN, false)) },
                { it.copy(notificationsEnabled = false) },
                { it.copy(soundMuted = true) },
            )
        for (edit in quiet) runTest {
            val h = harness(edit = edit)
            goTo(5 * MIN)
            assertEquals(emptyList(), h.tones)
            assertEquals(emptyList(), h.vm.state.value.blinkSets)
        }
    }

    @Test
    fun three_a_day_as_far_apart_as_can_be() {
        val places = (1..14).map { it * HOUR }
        assertEquals(listOf(4 * HOUR, 8 * HOUR, 12 * HOUR), BlinkSet.chosen(0, 16 * HOUR, emptyList(), places))
        assertEquals(listOf(8 * HOUR, 12 * HOUR), BlinkSet.chosen(0, 16 * HOUR, listOf(4 * HOUR), places), "the one done counts")
        assertEquals(listOf(3 * HOUR, 6 * HOUR), BlinkSet.chosen(0, 9 * HOUR, emptyList(), places), "a shorter day has fewer")
        assertEquals(emptyList(), BlinkSet.chosen(0, 5 * HOUR, emptyList(), places))
        assertEquals(4, BlinkSet.chosen(0, 36 * HOUR, emptyList(), (1..35).map { it * HOUR }).size, "a longer one more")
        assertEquals(listOf(5 * HOUR), BlinkSet.chosen(0, 6 * HOUR, emptyList(), places, fixed = setOf(5 * HOUR)), "the user's stays")
        assertEquals(emptyList(), BlinkSet.chosen(0, 16 * HOUR, emptyList(), emptyList()), "nowhere to be")
    }

    /** Each choice, against every set of places there is. */
    @Test
    fun no_other_choice_is_better() {
        val random = kotlin.random.Random(7)
        repeat(300) {
            val last = random.nextLong(2 * HOUR, 26 * HOUR)
            val places = List(random.nextInt(0, 11)) { random.nextLong(MIN, last) }.distinct().sorted()
            fun gaps(of: List<Long>) = (listOf(0L) + of + last).zipWithNext { a, b -> b - a }
            fun out(of: List<Long>) = gaps(of).sumOf { maxOf(0L, 3 * HOUR - it, it - 8 * HOUR) }
            fun uneven(of: List<Long>) = gaps(of).sumOf { (it / 3_600_000.0) * (it / 3_600_000.0) }
            val all = (0 until (1 shl places.size)).map { bits -> places.filterIndexed { i, _ -> bits shr i and 1 == 1 } }
            val best = all.minWith(compareBy({ out(it) }, { kotlin.math.abs(it.size - 3) }, { it.size }, { uneven(it) }))
            assertEquals(best, BlinkSet.chosen(0, last, emptyList(), places), "$places in $last")
        }
    }

    /** The day of the default nights, 06:50 to 22:50, worked with a break of 5 min an hour; lunch from 12:00 to 13:00. */
    @Test
    fun a_day_has_them_where_the_eyes_stop_being_used() {
        val midnight = T0 - T0 % (24 * HOUR)
        val now = midnight + 7 * HOUR
        val nights = listOf(TaskTimeRange(midnight - 70 * MIN, midnight + 410 * MIN), TaskTimeRange(midnight + 1370 * MIN, midnight + 1850 * MIN))
        val eyes = (7 until 21).filter { it != 12 }.map { TaskTimeRange(midnight + it * HOUR + if (it == 7 || it == 13) 0 else 5 * MIN, midnight + (it + 1) * HOUR) }
        fun ahead(s: SchedulerState, until: Long = now + 24 * HOUR) = BlinkSet.ahead(s, eyes, nights, now, until, TimeZone.UTC).map { (it - midnight) / MIN }
        val s = SchedulerState.empty()
        assertEquals(listOf(11 * 60L, 14 * 60L, 17 * 60L).size, ahead(s).size)
        val at = ahead(s)
        assertTrue(at.all { it % 60 == 0L }, "each right where they stop: $at")
        for ((a, b) in (listOf(7 * 60L) + at + (21 * 60L)).zipWithNext()) assertTrue(b - a in 180..480, "$at")
        fun panel(kind: String, minute: Long) = TaskPanel(id = kind, taskId = null, title = kind, startEpochMillis = midnight + minute * MIN, endEpochMillis = midnight + (minute + 5) * MIN, periodKind = kind)
        val removed = s.copy(panels = listOf(panel(PeriodKinds.noPeriodKind(PeriodKinds.SQUEEZE_BLINKS), at[1])))
        assertTrue(at[1] !in ahead(removed) && ahead(removed).size == 3, "the user removed it: ${ahead(removed)}")
        assertEquals(emptyList(), ahead(SchedulerReducer.reduce(s, SchedulerIntent.SetPeriodGuidesBlinks(PeriodKinds.BREAK_5MIN, false))))
        assertEquals(emptyList(), ahead(s, until = now + 12 * HOUR), "a day not known to its end")
        // Drawn once: what the user placed is their own period.
        val placed = s.copy(blinkSets = listOf(midnight + 600 * MIN), panels = listOf(panel(PeriodKinds.SQUEEZE_BLINKS, 840)))
        assertEquals(listOf(600L), BlinkSet.drawn(placed, listOf(midnight + 840 * MIN)).map { (it.startEpochMillis - midnight) / MIN })
    }

    @Test
    fun the_switch_is_one_unit_and_what_an_older_build_wrote_reads_as_the_default() {
        val s = SchedulerState.empty()
        assertTrue(s.periodKindConfig.guidesBlinks(PeriodKinds.BREAK_5MIN) && s.periodKindConfig.guidesBlinks(PeriodKinds.BREAK_15MIN))
        for (kind in PeriodKinds.BUILT_IN + PeriodKinds.BREAK_20S) assertFalse(s.periodKindConfig.guidesBlinks(kind), kind)
        val written = SchedulerStateCodec.encode(s)
        assertFalse("guidesBlinks" in written)
        assertFalse("blinkSets" in written || "lastBlinkSetMillis" in written)
        assertEquals(emptyList(), assertNotNull(SchedulerStateCodec.decode(written)).blinkSets)
        val former = written.replaceFirst("{", "{\"lastBlinkSetMillis\":$T0,")
        assertEquals(listOf(T0), assertNotNull(SchedulerStateCodec.decode(former)).blinkSets, "a build of 2026-12-30 kept the last one alone")

        val off = SchedulerReducer.reduce(s, SchedulerIntent.SetPeriodGuidesBlinks(PeriodKinds.BREAK_5MIN, false))
        val done = SchedulerReducer.reduce(off, SchedulerIntent.RecordBlinkSet(T0))
        val back = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(done)))
        assertFalse(back.periodKindConfig.guidesBlinks(PeriodKinds.BREAK_5MIN))
        assertTrue(back.periodKindConfig.tellsTimeline(PeriodKinds.BREAK_5MIN), "the setting beside it is its own")
        assertEquals(listOf(T0), back.blinkSets)
        val undone = SchedulerReducer.reduce(back, SchedulerIntent.Undo)
        assertTrue(undone.periodKindConfig.guidesBlinks(PeriodKinds.BREAK_5MIN), "the switch is undone")
        assertEquals(listOf(T0), undone.blinkSets, "the set done is not")
    }
}
