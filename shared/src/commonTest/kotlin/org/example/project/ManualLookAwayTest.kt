package org.example.project

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PeriodKindConfig
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.ScreenBreak
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * PRD §15, the manual "Look away now" (`SchedulerEngine.restartLookAway`), under `docs/scheduler/`: the press is a user
 * edit, so its 20 s break is on the line AT THE PRESS, on [press, press + 20 s] — never written into the past by the
 * engine once it ended. A newer press replaces the one it interrupts, whole: two 20 s breaks that touch would be one
 * stretch longer than 20 s.
 */
class ManualLookAwayTest {
    private val SEC = 1_000L
    private val MIN = 60 * SEC

    @Test
    fun a_manual_look_away_is_on_the_line_at_the_press_and_a_newer_press_replaces_it() = runTest {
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
        // Anchored 10 min back, so its own occurrence is not due for another 10 min: every break drawn here is
        // a manual one, and the anchor can only have moved because a manual break finished.
        val anchor0 = origin - 10 * MIN
        vm.dispatch(
            SchedulerIntent.SetScreenBreaks(
                listOf(
                    ScreenBreak(
                        title = "look 20 feet away",
                        intervalMillis = 20 * MIN,
                        durationMillis = 20 * SEC,
                    ),
                ),
            ),
        )
        // A conducted look-away is recorded as what it is: a restrictive period the app placed, 20 seconds
        // of "no task allowed" ending where the break ended. The recurrence bars then read it out of the
        // timeline like any other rest stretch.
        fun conducted() =
            vm.state.value.panels.filter {
                // A period the APP placed — not one the recurrence bars projected (those carry `screenBreak`).
                it.inactivity && it.endEpochMillis - it.startEpochMillis == 20 * SEC
            }
        fun messages() = vm.state.value.notificationLog.map { it.message }

        // The press announces the break and puts it on the line at once, ahead of the chip.
        engine.restartLookAway()
        runCurrent()
        assertEquals(listOf("look 20 feet away"), messages())
        assertEquals(listOf(origin to origin + 20 * SEC), conducted().map { it.startEpochMillis to it.endEpochMillis })

        // 8 s in, press again: the newer press wins, and the break it interrupts gives way whole.
        advanceTimeBy(8 * SEC)
        runCurrent()
        val manualStart = clock.nowMillis()
        engine.restartLookAway()
        runCurrent()
        assertEquals(listOf("look 20 feet away", "look 20 feet away"), messages())
        assertEquals(
            listOf(manualStart to manualStart + 20 * SEC),
            conducted().map { it.startEpochMillis to it.endEpochMillis },
            "the interrupted press gave way to the newer one",
        )

        // Past the interrupted run's would-be end it did not announce "resume your work".
        advanceTimeBy(13 * SEC)
        runCurrent()
        assertTrue(messages().none { it == "Resume your work" })

        // The second one runs its full 20 s; the line is what the press made it.
        advanceTimeBy(8 * SEC)
        runCurrent()
        assertEquals("Resume your work", messages().last())
        assertEquals(listOf(manualStart to manualStart + 20 * SEC), conducted().map { it.startEpochMillis to it.endEpochMillis })
        // And it bars the next 20 s period for twenty minutes, by the README's own rule — no anchor needed.
        val next = SchedulerDomain.nextScreenBreakStartMillis(
            vm.state.value.screenBreaks,
            "look 20 feet away",
            clock.nowMillis(),
            basePeriods = SchedulerDomain.restrictivePeriodsOf(vm.state.value.panels, PeriodKindConfig.DEFAULT),
        )
        assertTrue(
            next != null && next >= manualStart + 20 * SEC + 20 * MIN,
            "the conducted break must bar the next one for twenty minutes; got $next",
        )
    }
}
