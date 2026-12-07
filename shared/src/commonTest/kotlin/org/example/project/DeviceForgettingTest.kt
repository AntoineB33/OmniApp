package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.DeviceForgetting
import org.example.project.scheduler.sync.EntityRows

/**
 * `docs/scheduler/scheduler_requirements.md`: *"To not hit memory limits, information gets deteriorated or removed,
 * starting from the most useless data."* — this device's memory limit manager ([DeviceForgetting]).
 */
class DeviceForgettingTest {
    private val day = 86_400_000L
    private val now = 1_900_000_000_000L
    private val mb = 1_000_000L
    private val limit = 100 * mb

    private val old = TaskId("task/user/old")

    /** A task no cell holds, with work 60 days ago; blocks of a live task ended 50 and 40 days ago, and yesterday. */
    private fun payload(): String {
        val s = SchedulerState.empty()
        val live = s.tasks.keys.first()
        fun block(id: String, endDaysAgo: Long) = TaskPanel(id, live, "Live", now - endDaysAgo * day - 3_600_000L, now - endDaysAgo * day)
        val state =
            s.copy(
                tasks = s.tasks + (old to Task(id = old, title = "Old", record = listOf(TaskTimeRange(now - 61 * day, now - 60 * day)))),
                panels = listOf(block("panel/50", 50), block("panel/40", 40), block("panel/1", 1)),
            )
        return SchedulerStateCodec.encodeSnapshot(state).statePayload
    }

    @Test
    fun under_ninety_percent_nothing_is_forgotten() {
        assertNull(DeviceForgetting.plan(payload(), (limit * 0.89).toLong(), limit, now))
    }

    @Test
    fun from_ninety_percent_the_oldest_history_goes_first_and_nothing_recent() {
        // Asked to free more than there is: everything old enough, and only that.
        val all = assertNotNull(DeviceForgetting.plan(payload(), 10 * limit, 10 * limit, now))
        assertEquals(now - DeviceForgetting.UNTOUCHED_MILLIS, all.untilMillis)
        assertEquals(
            setOf(EntityRows.Key("tasks", old.value), EntityRows.Key("panels", "panel/50"), EntityRows.Key("panels", "panel/40")),
            all.keys,
            "the task no cell holds and the blocks ended before the cut; never yesterday's block nor the tree",
        )
        assertEquals(EntityRows.Key("tasks", old.value), all.keys.first(), "oldest first: the task's work ended 60 days ago")
        // Asked to free two bytes (a limit of 5 bytes, 5 held, down to 3): only the oldest row goes.
        val one = assertNotNull(DeviceForgetting.plan(payload(), 5, 5, now))
        assertEquals(listOf(EntityRows.Key("tasks", old.value)), one.keys.toList())
    }

    @Test
    fun a_row_this_device_edited_since_the_cut_is_not_forgotten() {
        val plan = assertNotNull(
            DeviceForgetting.plan(payload(), 10 * limit, 10 * limit, now, editedAt = { if (it.id == "panel/40") now - day else null }),
        )
        assertTrue(EntityRows.Key("panels", "panel/40") !in plan.keys)
    }

    @Test
    fun the_payload_loses_exactly_the_rows_forgotten() {
        val before = payload()
        val plan = assertNotNull(DeviceForgetting.plan(before, 10 * limit, 10 * limit, now))
        val after = DeviceForgetting.without(before, plan.keys)
        assertEquals(EntityRows.split(before).keys - plan.keys, EntityRows.split(after).keys)
        val decoded = assertNotNull(SchedulerStateCodec.decodeSnapshot(SchedulerStateCodec.encodeSnapshot(SchedulerState.empty()).copy(statePayload = after)))
        assertEquals(listOf("panel/1"), decoded.panels.map { it.id })
        assertTrue(old !in decoded.tasks)
    }
}
