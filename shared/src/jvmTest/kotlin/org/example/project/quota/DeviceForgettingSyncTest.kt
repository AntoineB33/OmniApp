package org.example.project.quota

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.time.AppClock

/**
 * `docs/scheduler/scheduler_requirements.md`: *"To not hit memory limits, information gets deteriorated or removed,
 * starting from the most useless data."* — and `server-quota.md`: *"A device's own limit forgets on its own side the
 * same way."* Through the real view model, sync engine and client against `FakeSupabase`: a device past 90 % of its
 * own limit forgets its old history, sends no deletion of it, and a later full read does not bring it back.
 */
class DeviceForgettingSyncTest {
    private val day = 86_400_000L
    private val t0 = 1_788_343_200_000L
    private val old = TaskId("task/user/old")

    private fun account(): SchedulerState {
        val s = QuotaScenario.account(topLevel = 3, children = 2)
        val live = s.tasks.keys.first { it.value != "task/root" }
        return s.copy(
            tasks = s.tasks + (old to Task(id = old, title = "Old work", record = listOf(TaskTimeRange(t0 - 41 * day, t0 - 40 * day)))),
            panels =
                s.panels +
                    TaskPanel("panel/old", live, "Long ago", t0 - 45 * day, t0 - 45 * day + 3_600_000L, pinned = true) +
                    TaskPanel("panel/recent", live, "Ten days ago", t0 - 10 * day, t0 - 10 * day + 3_600_000L, pinned = true),
        )
    }

    private fun serverHas(server: FakeSupabase, entityId: String, kind: String): Boolean =
        server.table("scheduler_entity").rows.values.any {
            it["kind"]?.toString()?.contains(kind) == true && it["entity_id"]?.toString() == "\"$entityId\"" && it["deleted"]?.toString() != "true"
        }

    private fun serverTombstoned(server: FakeSupabase, entityId: String): Boolean =
        server.table("scheduler_entity").rows.values.any { it["entity_id"]?.toString() == "\"$entityId\"" && it["deleted"]?.toString() == "true" }

    @Test
    fun a_full_device_forgets_its_old_history_without_deleting_it_anywhere() = runTest(timeout = 10.minutes) {
        // The app's one clock (`App` hands the reducer the engine's): the forget's cut is read on it.
        val clockBefore = SchedulerReducer.clock
        SchedulerReducer.clock = object : AppClock { override fun nowMillis(): Long = t0 + testScheduler.currentTime }
        try { forgetsAndKeeps() } finally { SchedulerReducer.clock = clockBefore }
    }

    private suspend fun kotlinx.coroutines.test.TestScope.forgetsAndKeeps() {
        val server = FakeSupabase({ t0 + testScheduler.currentTime })
        val scenario = QuotaScenario(this, server, QuotaScenario.Millis(t0))
        var used = 0L
        val desktop = scenario.Device("desktop", "user-device-forget", account(), DeviceKind.Desktop, usedBytes = { used })
        scenario.pass(60_000L)
        assertTrue(serverHas(server, old.value, "tasks") && serverHas(server, "panel/old", "panels"), "test premise: the history reached the server")
        assertTrue(old in desktop.state.tasks)
        // Another device of the account writes, and the desktop pulls it: its cursor is a real one, so a week away it
        // reads the account in full (past SchedulerSyncEngine.FULL_PULL_AFTER_MILLIS) — the read that could bring back
        // what it forgot.
        val phone = scenario.Device("phone", "user-device-forget", SchedulerState.empty(), DeviceKind.Phone)
        scenario.pass(60_000L)
        assertTrue(old in phone.state.tasks, "test premise: the phone holds the history")
        val phoneCell = phone.state.cells.values.last { it.taskId != null && it.taskId!!.value != "task/root" }
        phone.dispatch(SchedulerIntent.SetCellTitle(phoneCell.id, "From the phone"))
        scenario.pass(60_000L)
        val fromPhone = phone.state.tasks.getValue(phoneCell.taskId!!).title
        assertEquals(fromPhone, desktop.state.tasks[phoneCell.taskId!!]?.title, "test premise: the desktop pulled the phone's edit")

        val tasksBefore = desktop.state.tasks.keys
        assertTrue(desktop.state.panels.any { it.id == "panel/recent" }, "test premise: the recent block is held")
        // The device's database is full (past 90 % of its 500 MB): the next write reads it so.
        used = desktop.state.deviceDatabaseLimitBytes
        val cell = desktop.state.cells.values.first { it.taskId != null && it.taskId!!.value != "task/root" && it.taskId != phoneCell.taskId }
        desktop.dispatch(SchedulerIntent.SetCellTitle(cell.id, "Renamed"))
        scenario.pass(30_000L)
        used = 0L
        val renamed = desktop.state.tasks.getValue(cell.taskId!!).title
        assertTrue("Renamed" in renamed, "test premise: the edit is made")

        assertFalse(old in desktop.state.tasks, "the task no cell holds, its work 40 days ago, is forgotten here")
        assertTrue(desktop.state.panels.none { it.id == "panel/old" }, "and the block that ended 45 days ago")
        assertTrue(desktop.state.cells.values.any { it.id == cell.id }, "the tree is not history")
        assertTrue(desktop.state.panels.any { it.id == "panel/recent" }, "nor a block that ended after the cut")
        assertEquals(tasksBefore - old, desktop.state.tasks.keys, "and no other task")
        assertTrue(serverHas(server, old.value, "tasks") && serverHas(server, "panel/old", "panels"), "the server keeps them")
        assertFalse(serverTombstoned(server, old.value) || serverTombstoned(server, "panel/old"), "no deletion was sent")

        // Away a week, offline: back online it reads the account's live rows in full — and does not take the history back.
        desktop.vm.setOffline(true)
        scenario.pass(6L * 24 * 3_600_000L + 3_600_000L)
        desktop.vm.setOffline(false)
        scenario.pass(30_000L)
        desktop.vm.syncNow()
        scenario.pass(30_000L)
        assertFalse(old in desktop.state.tasks, "a full read does not bring the forgotten task back")
        assertTrue(desktop.state.panels.none { it.id == "panel/old" }, "nor the block")
        assertTrue(serverHas(server, old.value, "tasks") && serverHas(server, "panel/old", "panels"), "and the server still has them")

        assertTrue(old in phone.state.tasks, "the phone, with room, keeps them")

        // A device new to the account gets them as any row.
        val tablet = scenario.Device("tablet", "user-device-forget", SchedulerState.empty(), DeviceKind.Phone)
        scenario.pass(60_000L)
        assertTrue(old in tablet.state.tasks && tablet.state.panels.any { it.id == "panel/old" })
        assertEquals(renamed, tablet.state.tasks[cell.taskId!!]?.title, "the edit the forgetting write carried was sent all the same")
    }
}
