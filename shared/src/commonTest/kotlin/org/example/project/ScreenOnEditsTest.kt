package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.DeviceAssociation
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.ScreenOnEdits
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.ActiveSessionRecord
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/** *"When a device of the account has the screen on → "screen on" (but can be edited later by the user)"*: [ScreenOnEdits]. */
class ScreenOnEditsTest {
    private fun period(kind: String, from: Long, to: Long, said: Long?, level: Int = 1) =
        TaskPanel(
            id = "panel/$kind/$from/$said", taskId = null, title = kind, startEpochMillis = from, endEpochMillis = to, periodKind = kind,
            pins = PanelPins(existence = true), statedAtMillis = said, tmLevel = level,
        )

    // A computer on over [0, 40) and [60, 100), a phone over [30, 50): every screen off over [50, 60).
    private val rows =
        listOf(
            ActiveSessionRecord("pc", 0, 40, 40, "desktop"), ActiveSessionRecord("pc", 60, 100, 100, "desktop"),
            ActiveSessionRecord("tel", 30, 50, 50, "phone"),
        )

    private fun away(vararg said: TaskPanel): List<Pair<Long, Long>> =
        ScreenOnEdits.away(DeviceAssociation.awayStretches(rows, 0, 100), rows, ScreenOnEdits.of(said.toList()), 0, 100)
            .map { it.startEpochMillis to it.endEpochMillis }

    @Test
    fun the_users_word_wins_over_the_devices() {
        assertEquals(listOf(50L to 60L), away())
        assertEquals(listOf(55L to 60L), away(period(PeriodKinds.SCREEN_ON, 20, 55, 100)))
        assertEquals(listOf(20L to 60L), away(period(PeriodKinds.NO_SCREEN, 20, 55, 100)))
    }

    /** One kind of device alone: the other is as it was recorded. */
    @Test
    fun a_period_about_the_computers_leaves_the_phones_as_they_were() {
        assertEquals(listOf(20L to 30L, 50L to 60L), away(period(PeriodKinds.NOT_ON_A_COMPUTER, 20, 45, 100)))
        assertEquals(listOf(20L to 60L), away(period(PeriodKinds.NOT_ON_A_COMPUTER, 20, 50, 100), period(PeriodKinds.NOT_ON_A_PHONE, 20, 50, 101)))
    }

    @Test
    fun the_one_said_last_wins() {
        val on = period(PeriodKinds.SCREEN_ON, 10, 30, 100)
        assertEquals(listOf(20L to 60L), away(on, period(PeriodKinds.NO_SCREEN, 20, 50, 101)))
        assertEquals(listOf(30L to 60L), away(on, period(PeriodKinds.NO_SCREEN, 20, 50, 99)))
    }

    /** Only what was behind the chip when it was said; undated, or unpinned, it says nothing. */
    @Test
    fun a_period_laid_ahead_says_nothing_of_the_screens() {
        assertEquals(listOf(50L to 60L), away(period(PeriodKinds.NO_SCREEN, 70, 90, 65)))
        assertEquals(listOf(50L to 60L, 70L to 80L), away(period(PeriodKinds.NO_SCREEN, 70, 90, 80)))
        assertEquals(listOf(50L to 60L), away(period(PeriodKinds.NO_SCREEN, 70, 90, null)))
        assertEquals(listOf(50L to 60L), away(period(PeriodKinds.NO_SCREEN, 70, 90, 100).copy(periodUnpinned = true)))
    }

    /** It turns no task away; and the user's own rules, which cannot read the devices, are told so. */
    @Test
    fun it_restricts_nobody_and_no_rule_names_it() {
        assertEquals(1.0, PeriodKinds.defaultResilience(PeriodKinds.SCREEN_ON))
        assertTrue(PeriodKinds.SCREEN_ON in SchedulerState.empty().allPeriodKinds)
        val s = SchedulerReducer.reduce(SchedulerState.empty(), SchedulerIntent.SetUserRules("- \"screen on\" → no \"sleep\""))
        assertNotNull(s.categoryRuleError)
        assertTrue("unlocked" in s.categoryRuleError!!, s.categoryRuleError)
    }
}
