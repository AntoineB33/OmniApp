package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.example.project.scheduler.platform.DeviceSleepGap
import org.example.project.scheduler.platform.LockEventHistory
import org.example.project.scheduler.platform.LockEventHistory.Event
import org.example.project.scheduler.platform.LockEventHistory.Kind

/**
 * R127 (*"Info is collected by the app as best as it can, within the limit of each platform"*): a phone's own screen
 * and keyguard events, as Android keeps them, read as the stretches it was locked (R123: *"no phone unlocked"*).
 */
class LockEventHistoryTest {
    private val m = 60_000L

    @Test
    fun screen_and_keyguard_events_give_the_locked_stretches() {
        val events = listOf(
            Event(0, Kind.KEYGUARD_HIDDEN),
            Event(10 * m, Kind.SCREEN_OFF),
            Event(10 * m + 1, Kind.KEYGUARD_SHOWN),
            Event(40 * m, Kind.SCREEN_ON), // the screen on behind the keyguard: still locked
            Event(41 * m, Kind.KEYGUARD_HIDDEN),
            Event(90 * m, Kind.SCREEN_OFF),
        )
        assertEquals(
            listOf(DeviceSleepGap(10 * m, 41 * m), DeviceSleepGap(90 * m, 120 * m)),
            LockEventHistory.lockedIntervals(events, 5 * m, 120 * m),
        )
        // Clipped to the window; the state at its start comes from the events before it.
        assertEquals(listOf(DeviceSleepGap(30 * m, 41 * m)), LockEventHistory.lockedIntervals(events, 30 * m, 60 * m))
        assertEquals(emptyList(), LockEventHistory.lockedIntervals(events, 45 * m, 80 * m))
    }

    @Test
    fun before_the_first_event_kept_the_device_is_what_that_event_leaves() {
        // A screen turned on was off before it.
        assertEquals(listOf(DeviceSleepGap(0, 31 * m)), LockEventHistory.lockedIntervals(listOf(Event(30 * m, Kind.SCREEN_ON), Event(31 * m, Kind.KEYGUARD_HIDDEN)), 0, 60 * m))
        // A screen turned off was on, unlocked.
        assertEquals(listOf(DeviceSleepGap(30 * m, 60 * m)), LockEventHistory.lockedIntervals(listOf(Event(30 * m, Kind.SCREEN_OFF)), 0, 60 * m))
    }

    @Test
    fun nothing_kept_is_cannot_tell() {
        assertNull(LockEventHistory.lockedIntervals(emptyList(), 0, 60 * m))
    }
}
