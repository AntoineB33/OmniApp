package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PeriodKindConfig
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * **Who may be in a screen break** (`docs/scheduler/default constraints and optimization goals.md`, 2026-12-25): *""20s break" → "looking 20 feet
 * away""*, *"“5min break” → "looking 20 feet away""*, *"“15min break” → "looking 20 feet away""* and *""looking 20 feet away" → no
 * "exhausting the eyes""*. A break refuses who needs the eyes, all along, and nobody else: a task that needs none is in it, and
 * *"Minimize "inactivity" as much as possible"* puts it there.
 *
 * Until then (the user's text before 2026-11-12) the 20s break and the first minute of the 5min one allowed no task at all.
 */
class ScreenBreakKindTest {

    private val MIN = 60_000L
    private val HOUR = 3_600_000L
    private val NOW = 1_000_000_000_000L

    private fun panel(start: Long, end: Long, title: String, kind: String) =
        TaskPanel(
            id = "side/0/$start",
            taskId = null,
            title = title,
            startEpochMillis = start,
            endEpochMillis = end,
            screenBreak = true,
            periodKind = kind,
        )

    @Test
    fun the_break_carries_its_kind_and_no_screen() {
        val side = SchedulerDomain.DEFAULT_SCREEN_BREAKS.single()
        val panels = SchedulerDomain.screenBreakPanels(listOf(side), NOW, NOW + 6 * HOUR, frozen = anchoredRecord(NOW))
        assertTrue(panels.isNotEmpty(), "the case needs breaks to be about")
        for (p in panels) {
            assertEquals(PeriodKinds.BREAK_5MIN, p.restrictiveKind)
            assertEquals(side.durationMillis, p.endEpochMillis - p.startEpochMillis)
        }
        for (kind in PeriodKinds.BREAK_KINDS) assertEquals(setOf(kind, PeriodKinds.NO_SCREEN), PeriodKindConfig.DEFAULT.kindsOf(kind))
    }

    @Test
    fun a_break_refuses_who_needs_the_eyes_all_along_and_nobody_else() {
        val bands = listOf(
            panel(NOW, NOW + 20_000, "20s", PeriodKinds.BREAK_20S),
            panel(NOW, NOW + 5 * MIN, "5min", PeriodKinds.BREAK_5MIN),
            panel(NOW, NOW + 15 * MIN, "15min", PeriodKinds.BREAK_15MIN),
        )
        val screen = Task(id = TaskId("screen"), title = "screen", resilience = mapOf(PeriodKinds.NO_SCREEN to 0.0))
        val walk = Task(id = TaskId("walk"), title = "walk", resilience = mapOf(PeriodKinds.NO_SCREEN to 1.0))
        for (band in bands) {
            val whole = listOf(band.startEpochMillis to band.endEpochMillis)
            fun refused(task: Task?) = SchedulerDomain.breakRefusedRanges(band, task).map { it.startEpochMillis to it.endEpochMillis }
            assertEquals(whole, refused(screen), "${band.title}: it needs the eyes")
            assertEquals(emptyList(), refused(walk), "${band.title}: it does not, from the first second on")
            // The user may still say a task has no place in one: "task >0% → no 5min break".
            assertEquals(whole, refused(walk.copy(resilience = walk.resilience + (band.restrictiveKind to 0.0))), "${band.title}: the user's word")
            // ... and what they say of the kind opens nothing to a task that needs the eyes.
            assertEquals(whole, refused(screen.copy(resilience = screen.resilience + (band.restrictiveKind to 1.0))), band.title)
        }
    }

    @Test
    fun the_plan_puts_in_each_break_the_task_that_needs_no_screen_and_only_it() {
        val state = screenWorkAndStretch()
        val stretch = state.tasks.values.single { it.title == "Stretch" }.id
        val panels = SchedulerDomain.fillSchedule(state, NOW, horizonMillis = NOW + 8 * HOUR, frozenBreaks = anchoredRecord(NOW))
        val bands = panels.filter { it.screenBreak && it.endEpochMillis <= NOW + 8 * HOUR }
        assertTrue(bands.count { it.restrictiveKind == PeriodKinds.BREAK_5MIN } > 4, "the case needs breaks: ${bands.map { it.title }}")
        for (band in bands) {
            val inside = panels.filter { it.auto && it.taskId != null && it.startEpochMillis < band.endEpochMillis && it.endEpochMillis > band.startEpochMillis }
            assertEquals(setOf(stretch), inside.map { it.taskId!! }.toSet(), "in the ${band.title} at +${(band.startEpochMillis - NOW) / MIN}min")
            assertEquals(
                band.endEpochMillis - band.startEpochMillis,
                inside.sumOf { minOf(it.endEpochMillis, band.endEpochMillis) - maxOf(it.startEpochMillis, band.startEpochMillis) },
                "all along the ${band.title}",
            )
        }
    }

    @Test
    fun a_task_told_to_keep_out_of_a_break_does() {
        var state = screenWorkAndStretch()
        val stretch = state.tasks.values.single { it.title == "Stretch" }.id
        state = SchedulerReducer.reduce(state, SchedulerIntent.SetTaskResilience(stretch, PeriodKinds.BREAK_5MIN, 0.0))
        val panels = SchedulerDomain.fillSchedule(state, NOW, horizonMillis = NOW + 8 * HOUR, frozenBreaks = anchoredRecord(NOW))
        val breaks = panels.filter { it.restrictiveKind == PeriodKinds.BREAK_5MIN }
        assertTrue(breaks.isNotEmpty())
        for (band in breaks) {
            assertTrue(
                panels.none { it.auto && it.taskId != null && it.startEpochMillis < band.endEpochMillis && it.endEpochMillis > band.startEpochMillis },
                "nobody may be in the break at +${(band.startEpochMillis - NOW) / MIN}min",
            )
        }
    }

    /** An account with a task that needs the eyes and one that does not. */
    private fun screenWorkAndStretch(): SchedulerState {
        var s = SchedulerState.empty()
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[0], "Screen work"))
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[1], "Stretch"))
        val stretch = s.tasks.values.single { it.title == "Stretch" }.id
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskMinimumTime(stretch, 3))
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskResilience(stretch, PeriodKinds.NO_SCREEN, 1.0))
        return s.copy(screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
    }

    @Test
    fun a_break_over_the_plan_cuts_exactly_what_it_refuses_each_task() {
        // The display clip asks the same question the fill does ([SchedulerDomain.breakRefusedRanges]).
        val screen = TaskId("screen")
        val walk = TaskId("walk")
        val tasks =
            mapOf(
                screen to Task(id = screen, title = "Screen work", resilience = mapOf(PeriodKinds.NO_SCREEN to 0.0)),
                walk to Task(id = walk, title = "Walk", minimumMinutes = 3, resilience = mapOf(PeriodKinds.NO_SCREEN to 1.0)),
            )
        val band = panel(NOW, NOW + 5 * MIN, "take a 5min pose and blink hard", PeriodKinds.BREAK_5MIN)
        fun auto(id: String, taskId: TaskId, start: Long, end: Long) =
            TaskPanel(id = id, taskId = taskId, title = tasks.getValue(taskId).title, startEpochMillis = start, endEpochMillis = end, auto = true)
        val plan = listOf(auto("s", screen, NOW - 10 * MIN, NOW + 30 * MIN), auto("o", walk, NOW, NOW + 5 * MIN))
        val out = SchedulerDomain.atLine(plan, listOf(band), NOW, tasks = tasks)
        // The screen task keeps its elapsed head and resumes past the break: the break refuses it throughout.
        assertEquals(
            listOf(NOW - 10 * MIN to NOW, NOW + 5 * MIN to NOW + 30 * MIN),
            out.filter { it.taskId == screen }.map { it.startEpochMillis to it.endEpochMillis },
        )
        assertEquals(listOf(NOW to NOW + 5 * MIN), out.filter { it.taskId == walk }.map { it.startEpochMillis to it.endEpochMillis }, "the walk goes on through it")
    }
}
