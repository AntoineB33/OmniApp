package org.example.project

import org.example.project.scheduler.domain.SchedulerDomain
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Anomaly 2026-11-30 (account 3): *"still just 'Inactivity', no screen break anywhere in the future"*. The calendar
 * took every break ahead from the far-week fill as soon as the displayed span ran past the plan's definitive front —
 * today's own evening while the plan is still being made definitive. Until that fill landed (a minute after launch,
 * restarted by each new front) there was no break at all, and the holes the plan had cut for them read as Inactivity.
 *
 * Only a window planned on its own ([SchedulerDomain.instantDisplayDetached]) takes its breaks from the far-week fill;
 * any window the line's walk reaches is the break machine's ([SchedulerDomain.screenBreakPanels]).
 */
class CalendarBreaksBeforeTheFarFillTest {

    @Test
    fun todays_window_past_a_near_front_is_not_detached() {
        val now = 1_796_000_000_000L
        val dayStart = now - 14 * 3_600_000L
        // The front a few minutes ahead, the window today (to midnight): the far fill runs, but the breaks are the machine's.
        assertFalse(SchedulerDomain.instantDisplayDetached(frontMillis = now + 10 * 60_000L, windowStartMillis = dayStart))
        // A window weeks out is planned on its own.
        assertTrue(SchedulerDomain.instantDisplayDetached(frontMillis = now + 10 * 60_000L, windowStartMillis = now + 30L * 86_400_000L))
    }

    @Test
    fun the_breaks_ahead_come_from_the_far_fill_only_for_a_detached_window() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val app = File(root, "shared/src/commonMain/kotlin/org/example/project/App.kt").readText()
        val side = app.substringAfter("val displaySidePanels =").substringBefore("displayPastSidePanels + ahead")
        assertTrue("farDetached ->" in side, "the far-week fill's breaks are for a detached window only")
        assertFalse("visibleSpanBeyondNearHorizon ->" in side, "a span past the front is still the machine's to answer")
    }
}
