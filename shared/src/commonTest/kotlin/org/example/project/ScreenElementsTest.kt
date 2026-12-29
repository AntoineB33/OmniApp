package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SchedulerDomain.ActivityLayer
import org.example.project.scheduler.domain.ScreenElements
import org.example.project.scheduler.domain.ScreenOnEdits
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.ActiveSessionRecord
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/default constraints and optimization goals.md`: *"When a device of the account has the screen on → "screen on" (but can
 * be edited later by the user)"*, "computer" and "phone" — and none of the elements the document no longer has.
 */
class ScreenElementsTest {
    private val HOUR = 3_600_000L
    private val T0 = 1_000_000_000_000L
    private val NOW = T0 + 10 * HOUR

    private fun at(from: Long, to: Long) = TaskTimeRange(T0 + from * HOUR, T0 + to * HOUR)

    // This computer locked over [2, 4); a phone on over [3, 5).
    private val phoneRows = listOf(ActiveSessionRecord("tel", T0 + 3 * HOUR, T0 + 5 * HOUR, T0 + 5 * HOUR, "phone"))

    private fun regions(
        panels: List<TaskPanel> = emptyList(), locked: List<TaskTimeRange>? = listOf(at(2, 4)), scanned: Boolean = true,
        rows: List<ActiveSessionRecord> = phoneRows,
    ) = ScreenElements.regions(ActivityLayer.NoComputerUnlocked, locked, scanned, listOf(at(0, 10)), rows, "pc", panels, T0, NOW)

    private fun period(kind: String, from: Long, to: Long, said: Long = NOW) =
        TaskPanel(
            id = "panel/$kind/$from", taskId = null, title = kind, startEpochMillis = T0 + from * HOUR, endEpochMillis = T0 + to * HOUR,
            periodKind = kind, pins = PanelPins(existence = true), statedAtMillis = said,
        )

    @Test
    fun each_device_is_shown_where_its_screen_was_on() {
        val drawn = regions()
        assertEquals(PeriodKinds.DEVICE_KINDS, drawn.keys)
        assertEquals(listOf(at(0, 2), at(4, 10)), drawn[PeriodKinds.COMPUTER])
        assertEquals(listOf(at(3, 5)), drawn[PeriodKinds.PHONE])
        assertEquals(listOf(at(0, 2), at(3, 10)), drawn[PeriodKinds.SCREEN_ON])
    }

    /** Nothing known of a device is nothing to draw: not that it was off, and not that it was on. */
    @Test
    fun what_no_device_recorded_is_not_drawn() {
        assertTrue(regions(rows = emptyList()).getValue(PeriodKinds.PHONE).isEmpty())
        assertTrue(regions(locked = null, rows = emptyList()).values.all { it.isEmpty() })
        assertEquals(listOf(at(3, 5)), regions(scanned = false)[PeriodKinds.SCREEN_ON])
        // An OS that tells nothing: this device's own sessions do.
        val own = listOf(ActiveSessionRecord("pc", T0 + HOUR, T0 + 2 * HOUR, T0 + 2 * HOUR, "desktop"))
        assertEquals(listOf(at(1, 2)), regions(locked = null, rows = own)[PeriodKinds.COMPUTER])
    }

    @Test
    fun what_the_user_says_wins_over_the_devices() {
        // Their period of the element is drawn as theirs, and the band is not drawn under it.
        assertEquals(listOf(at(0, 1), at(4, 10)), regions(listOf(period(PeriodKinds.COMPUTER, 1, 2)))[PeriodKinds.COMPUTER])
        // Removed: no screen was on there, so no computer's nor phone's was.
        val removed = regions(listOf(period(PeriodKinds.noPeriodKind(PeriodKinds.SCREEN_ON), 4, 6)))
        assertEquals(listOf(at(0, 2), at(3, 4), at(6, 10)), removed[PeriodKinds.SCREEN_ON])
        assertEquals(listOf(at(0, 2), at(6, 10)), removed[PeriodKinds.COMPUTER])
        assertEquals(listOf(at(3, 4)), removed[PeriodKinds.PHONE])
        // "phone" alone removed.
        assertTrue(regions(listOf(period(PeriodKinds.noPeriodKind(PeriodKinds.PHONE), 3, 5))).getValue(PeriodKinds.PHONE).isEmpty())
    }

    /** `calendar requirements.md`: removing it places "x -> no screen on", which the breaks behind the chip read as every screen off. */
    @Test
    fun a_stretch_drawn_can_be_removed_by_the_user() {
        val s = SchedulerState.empty()
        val added = SearchDomain.resolve(s, listOf("RestrictivePeriod/" + PeriodKinds.SCREEN_ON))
        val block = SearchDomain.deviceBlocks(SearchDomain.blockOwners(added).toSet(), mapOf(PeriodKinds.SCREEN_ON to listOf(at(4, 6)))).single()
        val after = SearchDomain.blockRemoveIntents(s, listOf(block)).fold(s, SchedulerReducer::reduce)
        val removal = after.panels.single()
        assertEquals(PeriodKinds.noPeriodKind(PeriodKinds.SCREEN_ON), removal.restrictiveKind)
        assertEquals(at(4, 6), TaskTimeRange(removal.startEpochMillis, removal.endEpochMillis))
        val said = ScreenOnEdits.of(after.panels).single()
        assertTrue(!said.on && said.computer && said.phone)
        // It turns no task away.
        assertEquals(1.0, PeriodKinds.defaultResilience(PeriodKinds.COMPUTER))
    }

    @Test
    fun the_elements_the_documents_dropped_are_offered_nowhere() {
        val s = SchedulerState.empty()
        val listed = SearchDomain.listedPeriodKinds(s)
        assertTrue(listed.none { it in PeriodKinds.FORMER_KINDS })
        assertTrue(listed.containsAll(PeriodKinds.DEVICE_KINDS))
        assertTrue(listed.none { "unlocked" in it || it.startsWith("not on") || it == PeriodKinds.NO_SCREEN || it == PeriodKinds.INACTIVITY })
        // A period of one the user placed can still be found, to be edited or removed.
        val old = s.copy(panels = listOf(period(PeriodKinds.NO_SCREEN, 1, 2)))
        assertTrue(PeriodKinds.NO_SCREEN in SearchDomain.listedPeriodKinds(old))
        assertFalse(PeriodKinds.NO_PHONE_UNLOCKED in SearchDomain.listedPeriodKinds(old))
    }

    /** What an older build banked as "Inactivity" is nobody's statement; one the user or a mode dated is. */
    @Test
    fun an_inactivity_an_older_build_banked_is_not_drawn() {
        val banked =
            TaskPanel(id = "panel/1", taskId = null, title = "Inactivity", startEpochMillis = T0, endEpochMillis = T0 + HOUR, inactivity = true)
        assertTrue(SchedulerDomain.isDerivedInactivityFill(banked))
        assertFalse(SchedulerDomain.isDerivedInactivityFill(banked.copy(statedAtMillis = NOW)))
        assertFalse(SchedulerDomain.isDerivedInactivityFill(period(PeriodKinds.INACTIVITY, 1, 2)))
        assertFalse(PeriodKinds.INACTIVITY in SearchDomain.listedPeriodKinds(SchedulerState.empty().copy(panels = listOf(banked))))
    }
}
