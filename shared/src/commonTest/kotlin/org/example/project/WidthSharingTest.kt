package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.PanelSlice
import org.example.project.ui.PlacedRecord
import org.example.project.ui.blocksFromTheLowest
import org.example.project.ui.calendarDragTargets
import org.example.project.ui.dragEditsAt
import org.example.project.ui.overlapLayout
import org.example.project.ui.panelLayout
import org.example.project.ui.percentOf
import org.example.project.ui.blockPercentText
import org.example.project.ui.weightHandles

/** `docs/scheduler/calendar requirements.md` § *width sharing*. */
class WidthSharingTest {
    private val HOUR = 3_600_000L

    private fun block(id: String, from: Float, to: Float, presence: Double? = null) =
        PlacedRecord(
            title = id, startHour = from, endHour = to, scheduled = false, manual = true, entryId = id, entryIds = listOf(id),
            taskId = TaskId(id), presence = presence, fullStartMillis = (from * HOUR).toLong(), fullEndMillis = (to * HOUR).toLong(),
        )

    /** 50 px an hour, a title 18 px tall, 4 px of the end left to see. */
    private fun drawn(vararg blocks: PlacedRecord) = panelLayout(blocks.toList(), emptyList(), { _, _ -> false }, 50f, { 18f }, 4f)

    private fun assertSlice(s: PanelSlice, top: Float, bottom: Float, x: Float, width: Float, layer: Int = 0) {
        assertEquals(top, s.topHour, 1e-3f, "topHour of $s")
        assertEquals(bottom, s.bottomHour, 1e-3f, "bottomHour of $s")
        assertEquals(x, s.xFraction, 1e-3f, "xFraction of $s")
        assertEquals(width, s.widthFraction, 1e-3f, "widthFraction of $s")
        assertEquals(layer, s.layer, "layer of $s")
    }

    @Test
    fun percentages_that_fit_share_the_width_from_the_left() {
        val layout = drawn(block("a", 1f, 3f, 0.3), block("b", 1f, 3f, 0.5))
        assertSlice(layout.getValue("a").single(), 1f, 3f, 0f, 0.3f)
        assertSlice(layout.getValue("b").single(), 1f, 3f, 0.3f, 0.5f)
    }

    @Test
    fun a_block_alone_is_as_wide_as_its_percentage() {
        assertSlice(drawn(block("a", 1f, 3f, 0.4)).getValue("a").single(), 1f, 3f, 0f, 0.4f)
    }

    @Test
    fun a_block_with_no_percentage_has_what_the_others_leave() {
        val layout = drawn(block("a", 1f, 3f, 0.3), block("b", 1f, 3f))
        assertSlice(layout.getValue("b").single(), 1f, 3f, 0.3f, 0.7f)
    }

    @Test
    fun over_a_hundred_the_smaller_is_above_below_the_title_and_ends_before_the_end() {
        val blocks = listOf(block("small", 1f, 5f, 0.4), block("big", 1f, 5f, 0.8))
        val layout = drawn(*blocks.toTypedArray())
        assertSlice(layout.getValue("big").single(), 1f, 5f, 0f, 0.8f)
        assertSlice(layout.getValue("small").single(), 1f + 18f / 50f, 5f - 4f / 50f, 0f, 0.4f, layer = 1)
        assertEquals(listOf("big", "small"), blocksFromTheLowest(blocks, layout).map { it.title })
    }

    @Test
    fun the_one_above_ends_where_it_ends_when_that_is_sooner() {
        val layout = drawn(block("big", 1f, 5f, 0.8), block("small", 2f, 3f, 0.4))
        assertSlice(layout.getValue("small").single(), 2f, 3f, 0f, 0.4f, layer = 1)
    }

    @Test
    fun of_three_halves_two_share_and_the_third_is_above_the_first() {
        val layout = drawn(block("a", 1f, 5f, 0.5), block("b", 1f, 5f, 0.5), block("c", 1f, 5f, 0.5))
        assertSlice(layout.getValue("a").single(), 1f, 5f, 0f, 0.5f)
        assertSlice(layout.getValue("b").single(), 1f, 5f, 0.5f, 0.5f)
        assertSlice(layout.getValue("c").single(), 1.36f, 4.92f, 0f, 0.5f, layer = 1)
    }

    /** *"The smaller one S (or one of them if there is a tie) is placed above the other one B in the z axis, starting below the title of B."* */
    @Test
    fun of_two_equal_ones_that_do_not_fit_one_is_above_the_other() {
        val layout = drawn(block("a", 1f, 5f, 0.6), block("b", 1f, 5f, 0.6))
        assertSlice(layout.getValue("a").single(), 1f, 5f, 0f, 0.6f)
        assertSlice(layout.getValue("b").single(), 1.36f, 4.92f, 0f, 0.6f, layer = 1)
    }

    /** *"With D 50% added, two pairs stacked horizontally."* */
    @Test
    fun of_four_halves_two_share_and_the_two_others_are_each_above_one_of_them() {
        val layout = drawn(block("a", 1f, 5f, 0.5), block("b", 1f, 5f, 0.5), block("c", 1f, 5f, 0.5), block("d", 1f, 5f, 0.5))
        assertSlice(layout.getValue("a").single(), 1f, 5f, 0f, 0.5f)
        assertSlice(layout.getValue("b").single(), 1f, 5f, 0.5f, 0.5f)
        assertSlice(layout.getValue("c").single(), 1.36f, 4.92f, 0f, 0.5f, layer = 1)
        assertSlice(layout.getValue("d").single(), 1.36f, 4.92f, 0.5f, 0.5f, layer = 1)
    }

    @Test
    fun a_short_block_above_another_never_disappears() {
        for (from in listOf(1f, 1.1f, 4.7f, 4.95f)) for (length in listOf(0.02f, 0.05f)) {
            val layout = drawn(block("big", 1f, 5f, 1.0), block("small", from, minOf(5f, from + length), 0.4))
            assertTrue(layout.getValue("small").any { it.bottomHour > it.topHour }, "at $from")
        }
    }

    @Test
    fun a_press_on_the_one_above_is_not_one_on_the_one_under_it() {
        val blocks = listOf(block("big", 1f, 5f, 0.8), block("small", 1f, 5f, 0.4))
        val (targets, sides) = calendarDragTargets(blocks, emptyList(), emptyList(), emptyList(), { _, _ -> false }, 50f, 100f, 6f, 5f, { 18f }, 4f)
        fun pressed(x: Float, y: Float) = dragEditsAt(x, y, targets, sides, 0f).filter { it.exact }.map { it.target.record.title }.toSet()
        assertEquals(setOf("small"), pressed(20f, 150f))
        assertEquals(setOf("big"), pressed(60f, 150f))
        assertEquals(setOf("big"), pressed(20f, 60f))
    }

    @Test
    fun the_side_between_two_percentages_moves_percentages() {
        val handle = weightHandles(listOf(block("a", 1f, 3f, 0.3), block("b", 1f, 3f, 0.5))).single()
        assertTrue(handle.stated)
        assertEquals(0.3f, handle.boundaryFraction, 1e-4f)
        assertEquals(0.8, handle.pairWeight, 1e-9)
    }

    @Test
    fun no_percentage_stated_leaves_the_layout_as_it_was() {
        val layout = overlapLayout(listOf(block("a", 1f, 3f), block("b", 2f, 4f)))
        assertEquals(listOf(0.5f, 1f), layout.getValue("b").map { it.widthFraction })
        assertTrue(layout.values.flatten().all { it.layer == 0 })
    }

    private fun panel(id: String, presence: Double? = null) =
        TaskPanel(id, TaskId("t/$id"), id, 0, HOUR, pinned = true, auto = false, presence = presence)

    @Test
    fun a_percentage_is_set_undone_and_saved() {
        val s = SchedulerState.empty().copy(panels = listOf(panel("A"), panel("B")), nextPanelCounter = 2).copy(focusedWindow = HistoryWindow.Calendar)
        val set = SchedulerReducer.reduce(s, SchedulerIntent.SetPanelPresence(mapOf("A" to 0.8, "B" to 1.7)))
        assertEquals(0.8, set.panels.first { it.id == "A" }.presence)
        assertEquals(1.0, set.panels.first { it.id == "B" }.presence)
        assertNull(SchedulerReducer.reduce(set, SchedulerIntent.Undo).panels.first { it.id == "A" }.presence)
        assertNull(SchedulerReducer.reduce(set, SchedulerIntent.SetPanelPresence(mapOf("A" to null))).panels.first { it.id == "A" }.presence)
        assertEquals(0.8, assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(set))).panels.first { it.id == "A" }.presence)
    }

    @Test
    fun a_store_of_an_older_build_states_no_percentage() {
        val s = SchedulerState.empty().copy(panels = listOf(panel("A", 0.8)), nextPanelCounter = 1)
        val older = SchedulerStateCodec.encode(s).replace(Regex(",\"presence\":0\\.8"), "")
        assertTrue("presence\":0.8" !in older)
        assertNull(assertNotNull(SchedulerStateCodec.decode(older)).panels.first { it.id == "A" }.presence)
    }

    @Test
    fun a_task_with_children_has_no_block() {
        val parent = TaskId("p")
        val base = SchedulerState.empty()
        val s = base.copy(
            tasks = base.tasks + mapOf(
                parent to org.example.project.scheduler.model.Task(parent, "p", childTaskIds = listOf(TaskId("c"))),
                TaskId("c") to org.example.project.scheduler.model.Task(TaskId("c"), "c"),
            ),
        )
        val panels = listOf(panel("P").copy(taskId = parent), panel("C").copy(taskId = TaskId("c")))
        assertEquals(listOf("C"), SchedulerDomain.panelsWithABlock(s, panels).map { it.id })
    }

    @Test
    fun a_percentage_reads_as_typed() {
        assertEquals("80", blockPercentText(0.8))
        assertEquals("33.33", blockPercentText(1 / 3.0))
        assertEquals("12.5", blockPercentText(0.125))
        assertEquals(0.125, percentOf("12,5 %"))
        assertEquals(0.0, percentOf(""))
        assertNull(percentOf("0"))
        assertNull(percentOf("101"))
        assertNull(percentOf("a"))
    }
}
