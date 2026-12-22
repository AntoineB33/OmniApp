package org.example.project

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.model.HiddenPanel
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.PanelRepeat
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/** User 2026-12-22: *"Remove every task in the past"*. */
class RemovePastTasksTest {
    private val now = 1_788_343_200_000L
    private val hour = 3_600_000L
    private val day = 24 * hour

    private fun account(): SchedulerState {
        var s = SchedulerState.empty()
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[0], "Work"))
        val task = s.tasks.values.single { it.title == "Work" }
        fun block(id: String, from: Long, to: Long, repeat: PanelRepeat? = null) =
            TaskPanel(id, task.id, "Work", now + from, now + to, pinned = true, auto = false, pins = PanelPins(existence = true), repeat = repeat)
        return s.copy(
            tasks = s.tasks + (task.id to task.copy(record = listOf(TaskTimeRange(now - 9 * hour, now - 8 * hour), TaskTimeRange(now - 3 * hour, now)))),
            panels = listOf(
                block("panel/1", -6 * hour, -5 * hour), block("panel/2", -hour, hour), block("panel/3", 2 * hour, 3 * hour),
                block("panel/4", -3 * day - 2 * hour, -3 * day - hour, PanelRepeat(everyDays = 1, skipped = setOf(2L, 5L))),
                TaskPanel("panel/5", null, "Sleep", now - 20 * hour, now - 12 * hour, periodKind = PeriodKinds.SLEEP, pins = PanelPins(existence = true)),
                TaskPanel("panel/6", null, "Tag", now - 2 * hour, now - 2 * hour, chore = true),
            ),
            hiddenPanels = listOf(HiddenPanel(block("panel/7", -15 * hour, -14 * hour), record = true)),
            nextPanelCounter = 8,
        ).let { SchedulerReducer.reduce(it, SchedulerIntent.FocusWindow(HistoryWindow.Calendar, "")) }
    }

    @Test
    fun the_past_keeps_no_task_and_one_ctrl_z_gives_it_all_back() {
        val s = account()
        val after = SchedulerReducer.reduce(s, SchedulerIntent.RemovePastTasks(now))
        assertTrue(after.tasks.values.all { it.record.isEmpty() })
        assertEquals(listOf("panel/2", "panel/3", "panel/4", "panel/5", "panel/6"), after.panels.map { it.id })
        assertTrue(after.hiddenPanels.isEmpty())
        val pattern = after.panels.single { it.id == "panel/4" }
        assertTrue(pattern.startEpochMillis == now + 22 * hour, "the pattern's next occurrence: ${(pattern.startEpochMillis - now) / hour} h")
        assertEquals(setOf(1L), pattern.repeat?.skipped, "the fifth stays out of the pattern, counted from its new first one")
        assertSame(after, SchedulerReducer.reduce(after, SchedulerIntent.RemovePastTasks(now)))
        val stored = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(after)))
        assertTrue(stored.tasks.values.all { it.record.isEmpty() })
        for ((state, from) in listOf(after to s, stored to SchedulerStateCodec.decode(SchedulerStateCodec.encode(s))!!)) {
            val undone = SchedulerReducer.reduce(state, SchedulerIntent.Undo)
            assertEquals(from.tasks.mapValues { it.value.record }, undone.tasks.mapValues { it.value.record })
            assertEquals(from.panels.toSet(), undone.panels.toSet())
            assertEquals(from.hiddenPanels, undone.hiddenPanels)
        }
    }

    /** On a copy of the user's account, when a run hands one over (`OMNIAPP_PAST_PAYLOAD`): what the press does there. */
    @Test
    fun on_a_real_account() {
        val file = System.getenv("OMNIAPP_PAST_PAYLOAD")?.let(::File)?.takeIf { it.exists() } ?: return
        val s = assertNotNull(SchedulerStateCodec.decode(file.readText()))
        val at = System.currentTimeMillis()
        val t = System.nanoTime()
        val after = SchedulerReducer.reduce(s, SchedulerIntent.RemovePastTasks(at))
        println("REAL records ${s.tasks.values.sumOf { it.record.size }} -> ${after.tasks.values.sumOf { it.record.size }}, panels ${s.panels.size} -> ${after.panels.size}, hidden ${s.hiddenPanels.size} -> ${after.hiddenPanels.size}, ${(System.nanoTime() - t) / 1_000_000} ms")
        assertTrue(after.tasks.values.all { it.record.isEmpty() })
        assertTrue(after.panels.none { it.taskId != null && !it.chore && !it.isRestrictivePeriod && it.endEpochMillis <= at })
        assertEquals(s.tasks.keys, after.tasks.keys, "no task leaves the tree")
    }
}
