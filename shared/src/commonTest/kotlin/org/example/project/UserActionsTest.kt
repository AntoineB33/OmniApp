package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.AccountActions
import org.example.project.scheduler.domain.DeviceAssociation
import org.example.project.scheduler.domain.UserActions
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.DeviceAccountEntry
import org.example.project.ui.ShownActions

/** `docs/scheduler/calendar_requirements.md` § *User actions on devices*: the rows they are kept and sent as. */
class UserActionsTest {
    private val t0 = 1_700_000_000L
    private val id = DeviceAssociation.actionsDeviceId("d1")

    @Test
    fun a_row_says_every_second_and_no_stretch_of_activity() {
        val seconds = listOf(t0, t0 + 1, t0 + 9, t0 + 700, t0 + 1199)
        val row = UserActions.rowOf(id, seconds, 5L)
        assertEquals(seconds, UserActions.secondsOf(row))
        assertEquals(row.startMillis, row.endMillis)
        assertEquals(emptyList(), UserActions.secondsOf(row.copy(kind = "phone")))
        assertEquals(emptyList(), UserActions.secondsOf(row.copy(kind = "a1:???")))
    }

    @Test
    fun a_row_grows_until_its_twenty_minutes_are_over() {
        val first = UserActions.grown(null, id, listOf(t0, t0 + 5), 1L).single()
        val more = UserActions.grown(first, id, listOf(t0 + 60, t0 + 1200, t0 + 1300), 2L)
        assertEquals(listOf(t0 * 1000, (t0 + 1200) * 1000), more.map { it.startMillis })
        assertEquals(listOf(t0, t0 + 5, t0 + 60), UserActions.secondsOf(more[0]))
        assertEquals(emptyList(), UserActions.grown(first, id, listOf(t0), 3L), "nothing new is nothing written")
        assertFalse(UserActions.isClosed(first.startMillis, (t0 + 1199) * 1000))
        assertTrue(UserActions.isClosed(first.startMillis, (t0 + 1200) * 1000))
    }

    @Test
    fun an_action_goes_to_the_account_the_device_was_in() {
        val rows = listOf(UserActions.rowOf(id, listOf(t0), 1L), UserActions.rowOf(id, listOf(t0 + 5000), 1L))
        val log = listOf(DeviceAccountEntry(0L, "a"), DeviceAccountEntry((t0 + 1000) * 1000, "b"))
        assertEquals(listOf(t0 * 1000), DeviceAssociation.ownRowsFor(rows, "d1", log, "a").map { it.startMillis })
        assertEquals(listOf((t0 + 5000) * 1000), DeviceAssociation.ownRowsFor(rows, "d1", log, "b").map { it.startMillis })
        assertEquals("d1", DeviceAssociation.deviceOf(id))
    }

    @Test
    fun the_calendar_shows_the_account_s_and_the_recorder_s_while_the_device_was_in_it() {
        val account = AccountActions()
        assertEquals(listOf(t0), account.add(listOf(t0, t0)))
        assertEquals(emptyList(), account.add(listOf(t0)))
        assertTrue(t0 in account)
        val recorder = object : org.example.project.ui.InputActivity {
            override fun forEachSecond(fromSecond: Long, untilSecond: Long, each: (Long) -> Unit) = listOf(t0 + 10, t0 + 20).filter { it in fromSecond until untilSecond }.forEach(each)
            override val revision = kotlinx.coroutines.flow.MutableStateFlow(0L)
            override var onAction: (() -> Unit)? = null
        }
        val shown = ArrayList<Long>()
        ShownActions(account, recorder, listOf(TaskTimeRange(Long.MIN_VALUE, (t0 + 15) * 1000))).forEachSecond(t0 - 100, t0 + 100) { shown += it }
        assertEquals(listOf(t0, t0 + 10), shown)
    }
}
