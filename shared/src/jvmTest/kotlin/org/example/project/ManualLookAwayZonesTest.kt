package org.example.project

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * [ManualLookAwayTest]'s scenario under a time zone of its own. Anomaly 2026-11-15: that test was red whenever its fixed
 * instant (1970-01-06 00:00 UTC) fell inside the default Sleep window in the MACHINE's zone (Paris: 01:00). There a
 * machine started from history ([org.example.project.scheduler.domain.BreakMachine.absorbHistory]) knew the bar the
 * conducted look-away set, but not that it took the night's one 20 s break, and the pull ("starts at max(now line, t_s)")
 * put the next one a second after it. Both zones now, whatever the machine's.
 */
class ManualLookAwayZonesTest {
    private val SEC = 1_000L
    private val MIN = 60 * SEC

    private fun inZone(id: String) {
        val before = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(id))
        try {
            scenario()
        } finally {
            java.util.TimeZone.setDefault(before)
        }
    }

    /** 01:00 local: inside the default Sleep window, a "no screen" period. */
    @Test
    fun at_night() = inZone("Europe/Paris")

    /** 16:00 local: no restrictive period around. */
    @Test
    fun in_the_afternoon() = inZone("America/Los_Angeles")

    private fun scenario() = runTest {
        val origin = 5L * 24 * 60 * 60 * 1_000
        val scheduler = testScheduler
        val clock = object : AppClock {
            override fun nowMillis(): Long = origin + scheduler.currentTime
        }
        val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
        val engine = SchedulerEngine(
            vm = vm,
            clock = clock,
            scope = backgroundScope,
            screenActive = { true },
            speak = {},
        )
        // A conducted look-away is recorded as what it is: a restrictive period the app placed, 20 seconds
        // of "no task allowed" ending where the break ended.
        fun conducted() =
            vm.state.value.panels.filter {
                // A period the APP placed — not one the recurrence bars projected (those carry `screenBreak`).
                it.inactivity && it.endEpochMillis - it.startEpochMillis == 20 * SEC
            }
        fun messages() = vm.state.value.notificationLog.map { it.message }

        // The press puts its break on the line at once (a user edit, `docs/scheduler/`).
        engine.restartLookAway()
        runCurrent()
        assertEquals(listOf("look 20 feet away"), messages())
        assertEquals(listOf(origin to origin + 20 * SEC), conducted().map { it.startEpochMillis to it.endEpochMillis })

        // 8 s in, press again: the newer press wins and the one it interrupts gives way whole.
        advanceTimeBy(8 * SEC)
        runCurrent()
        val manualStart = clock.nowMillis()
        engine.restartLookAway()
        runCurrent()
        assertEquals(listOf("look 20 feet away", "look 20 feet away"), messages())
        assertEquals(listOf(manualStart to manualStart + 20 * SEC), conducted().map { it.startEpochMillis to it.endEpochMillis })

        advanceTimeBy(13 * SEC)
        runCurrent()
        assertTrue(messages().none { it == "Resume your work" })

        advanceTimeBy(8 * SEC)
        runCurrent()
        assertEquals("Resume your work", messages().last())
        assertEquals(listOf(manualStart to manualStart + 20 * SEC), conducted().map { it.startEpochMillis to it.endEpochMillis })
    }
}
