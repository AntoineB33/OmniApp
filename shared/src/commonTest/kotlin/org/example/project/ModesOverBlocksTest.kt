package org.example.project

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.ChipMode
import org.example.project.scheduler.domain.ModesOverBlocks
import org.example.project.scheduler.domain.PanelRepeats
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.time.AppClock

/**
 * `docs/scheduler/calendar requirements.md`: *"if there is mode A → no B and the user is dragging a B block over the now line … the
 * now line slowly eats the block while going forward."*
 */
class ModesOverBlocksTest {
    private val MIN = 60_000L
    private val NOW = 1_699_956_800_000L
    private val clock = SchedulerReducer.clock
    private var now = NOW

    @AfterTest
    fun restore() {
        SchedulerReducer.clock = clock
    }

    private fun account(): SchedulerState {
        SchedulerReducer.clock = object : AppClock { override fun nowMillis(): Long = now }
        var s = SchedulerState.empty().copy(sleep = SleepSchedule(sleepDurationMinutes = 0, beforeBedMinutes = 0))
        for ((i, title) in listOf("Code", "Movie").withIndex()) s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[i], title))
        return SchedulerReducer.reduce(s, SchedulerIntent.AddTaskCategory(s.movie(), SchedulerDomain.LESS_INTENSIVE_CATEGORY))
    }

    private fun SchedulerState.movie() = tasks.values.single { it.title == "Movie" }.id

    /** The calendar's blocks at the chip where [now] is. */
    private fun SchedulerState.seen(): List<TaskPanel> {
        val zone = TimeZone.currentSystemDefault()
        val (from, until) = NOW - 600 * MIN to NOW + 600 * MIN
        return ModesOverBlocks.asSeen(this, PanelRepeats.expand(this, from, until, zone), SchedulerReducer.withModesUpTo(this, now), now, from, until, zone)
    }

    private fun List<TaskPanel>.of(what: (TaskPanel) -> Boolean) =
        filter { what(it) && !ModesOverBlocks.isLaid(it) }.sortedBy { it.startEpochMillis }.map { (it.startEpochMillis - NOW) / MIN to (it.endEpochMillis - NOW) / MIN }

    @Test
    fun the_line_eats_a_block_its_mode_refuses_as_it_goes() {
        val placed = account().let {
            SchedulerReducer.reduce(it, SchedulerIntent.AddTaskPanel(it.movie(), "Movie", NOW - 10 * MIN, NOW + 60 * MIN, PanelPins(existence = true)))
        }
        val movie: (TaskPanel) -> Boolean = { it.taskId == placed.movie() }
        val s = SchedulerReducer.reduce(placed, SchedulerIntent.ModesOverBlocksAt(NOW, ChipMode.INTENSIVE))
        for (minute in listOf(0L, 20L, 45L)) {
            now = NOW + minute * MIN
            assertEquals(listOf(-10L to 0L, minute to 60L), s.seen().of(movie), "at $minute min")
        }
        now = NOW + 60 * MIN
        assertEquals(listOf(-10L to 0L), s.seen().of(movie), "eaten whole")

        // Dragged by the piece ahead of the line, the whole block moves: it is one element however it is cut.
        now = NOW + 20 * MIN
        val ahead = s.seen().single { movie(it) && it.startEpochMillis == now }
        val moved = SchedulerReducer.reduce(s, SchedulerIntent.UpdateTaskPanel(ahead.id, ahead.taskId, ahead.title, NOW + 100 * MIN, NOW + 140 * MIN, ahead.pins))
        assertEquals(listOf(70L to 140L), moved.seen().of(movie))
        // And removed from there.
        val gone = SchedulerReducer.reduce(s, SchedulerIntent.RemoveTaskPanel(ahead.id))
        assertTrue(gone.seen().of(movie).none { (_, to) -> to > 20 }, "${gone.seen().of(movie)}")
    }

    /** *"away from screen and moving" → no "intensive screen tasks"*, which the default mode asks for while a screen is on. */
    @Test
    fun a_break_placed_over_the_line_is_eaten_while_a_screen_is_on() {
        val placed = SchedulerReducer.reduce(account(), SchedulerIntent.AddRestrictivePeriod(PeriodKinds.BREAK_5MIN, NOW - 10 * MIN, NOW + 30 * MIN))
        val away: (TaskPanel) -> Boolean = { it.restrictiveKind == PeriodKinds.BREAK_5MIN }
        assertEquals(placed.panels, SchedulerReducer.reduce(placed, SchedulerIntent.ModesOverBlocksAt(NOW, ChipMode.NOTHING)).panels)
        val s = SchedulerReducer.reduce(placed, SchedulerIntent.ModesOverBlocksAt(NOW, ChipMode.INTENSIVE))
        now = NOW + 10 * MIN
        assertEquals(listOf(-10L to 0L, 10L to 30L), s.seen().of(away))
        // The screen off: the rest of it is there.
        val off = SchedulerReducer.reduce(s, SchedulerIntent.ModesOverBlocksAt(now, ChipMode.NOTHING))
        assertEquals(listOf(-10L to 0L, 10L to 30L), off.panels.of(away))
    }
}
