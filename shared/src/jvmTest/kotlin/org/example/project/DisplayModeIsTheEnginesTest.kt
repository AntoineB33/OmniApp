package org.example.project

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.example.project.scheduler.domain.ChipMode
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.persistence.ActiveSessionRecord
import org.example.project.scheduler.persistence.ActiveSessionStore
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * Anomaly 2026-11-30 (account 3): *"14:33:05–14:38:05 there is only 'Inactivity'"* — the 5min break the machine had due
 * there, and every other break, missing from the calendar while the user sat at the desktop.
 *
 * The calendar re-derived the `t_p` mode at its own display instant, which is resampled only at the calendar's next
 * boundary. Launched at 13:44:37, its instant stayed there; the derive that landed four seconds later ended the pause
 * before the launch at the session it opened (13:44:41), so the display instant was INSIDE that pause: "no device
 * unlocked", mode 2 — and a mode-2 line takes no break ahead, while the plan kept its holes, drawn as Inactivity.
 * The engine, reading on the clock, was in mode 1 all along. The mode is the engine's one reading
 * ([SchedulerEngine.devicesTpMode]); the calendar never re-derives it.
 */
class DisplayModeIsTheEnginesTest {

    private val launch = 1_000_000_000_000L

    private class MemorySessions : ActiveSessionStore {
        val rows = LinkedHashMap<Pair<String, Long>, ActiveSessionRecord>()
        override fun loadActiveSessions(): List<ActiveSessionRecord> = rows.values.sortedBy { it.startMillis }
        override fun saveActiveSessions(records: List<ActiveSessionRecord>) = records.forEach { rows[it.deviceId to it.startMillis] = it }
        override fun deleteActiveSessionsForDevice(deviceId: String) { rows.keys.removeAll { it.first == deviceId } }
    }

    @Test
    fun a_derive_landing_after_launch_leaves_the_mode_at_a_screen() = runTest {
        var now = launch - 10 * 60_000L
        val vm = TaskSchedulerViewModel(initial = SchedulerState.empty(), store = null, saveDispatcher = Dispatchers.Default)
        val engine =
            SchedulerEngine(
                vm = vm,
                clock = object : AppClock { override fun nowMillis(): Long = now },
                scope = CoroutineScope(Dispatchers.Unconfined),
                screenActive = { true },
                speak = {},
                activeSessionStore = MemorySessions(),
            )
        // A session, closed: the pause the derive will find.
        engine.heartbeatSampleForTest(active = true, suspended = false)
        now += 60_000L
        engine.heartbeatSampleForTest(active = false, suspended = false)
        // The app is launched at `launch` (the display's instant), the session opens four seconds later, the derive lands.
        val displayInstant = launch
        now = launch + 4_000L
        engine.heartbeatSampleForTest(active = true, suspended = false)
        engine.refreshDerivedPausesAndWait()
        now += 1_000L

        // What the calendar used to ask: its own instant falls inside the derived pause.
        assertEquals(
            DynamicPeriods.MODE_AWAY,
            SchedulerDomain.tpMode(
                vm.state.value,
                SchedulerDomain.anyDeviceUnlockedAt(engine.inactivityGaps.value, engine.inactiveSince.value, engine.activeSince.value, displayInstant),
                displayInstant,
            ),
            "the premise: read at the stale display instant, the derived pause covers it",
        )
        // What it reads now: the engine's mode, on the clock.
        assertEquals(ChipMode.INTENSIVE, engine.devicesTpModeNow())
        assertEquals(ChipMode.INTENSIVE, engine.devicesTpMode.first())
    }

    @Test
    fun the_calendar_never_re_derives_the_mode() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val app = File(root, "shared/src/commonMain/kotlin/org/example/project/App.kt").readText()
        assertFalse(
            "anyDeviceUnlockedAt(" in app,
            "App.kt must read the mode from SchedulerEngine.devicesTpMode, not re-derive it at the display's instant",
        )
    }
}
