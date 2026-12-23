package org.example.project

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.ui.CalendarDisplayMode
import org.example.project.ui.CalendarElementDrag
import org.example.project.ui.CalendarElementGrid
import org.example.project.ui.CalendarElementView
import org.example.project.ui.CalendarRecord
import org.example.project.ui.LocalCalendarElementDrag
import org.example.project.ui.PAUSED_DRAG_TEXT
import org.example.project.ui.callerList
import org.example.project.ui.calendarDragPointer
import org.example.project.ui.transientMenuDismissRoot

/**
 * `docs/scheduler/calendar_requirements.md` § *Drag in the calendar* (user 2026-12-22): *"if there is an ambiguity on what
 * to resize or move, a pop-up window P opens … The drag is not cancelled, as it is done with the default option checked in
 * P"*, and what the user checks or unchecks in P then is what that drag moved — on the real grid: a task inside a period.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class AmbiguousDragTest {
    private val tz = TimeZone.currentSystemDefault()
    private val day = LocalDate(2026, 11, 21)
    private fun at(hour: Int) = LocalDateTime(day.year, day.month, day.day, hour, 0).toInstant(tz).toEpochMilliseconds()

    private val task = CalendarRecord(
        title = "Work", range = TaskTimeRange(at(12), at(16)), scheduled = true, manual = true,
        entryId = "panel-1", entryIds = listOf("panel-1"), taskId = TaskId("task-1"),
    )
    private val period = CalendarRecord(
        title = "Away", range = TaskTimeRange(at(9), at(19)), manual = true, entryId = "period-1", entryIds = listOf("period-1"),
        restrictiveKind = PeriodKinds.NO_SCREEN,
    )

    private fun onTheGrid(records: List<CalendarRecord> = listOf(task, period), run: Steps.() -> Unit) {
        val noon = at(12)
        val menus = org.example.project.ui.TransientMenuHost()
        val teleports = mutableListOf<Any>()
        val drag = CalendarElementDrag().apply {
            pointerPlace = object : org.example.project.ui.PointerPlace {
                override fun here(): Any = "back"
                override fun goTo(place: Any): Boolean { teleports += place; return true }
            }
        }
        val commits = mutableListOf<Triple<String?, Long, Long>>()
        val scene = onEdt {
            ImageComposeScene(1000, 900, density = Density(1f)) {
                CompositionLocalProvider(org.example.project.ui.LocalTransientMenuHost provides menus, LocalCalendarElementDrag provides drag) {
                    val list = org.example.project.ui.rememberCallerList()
                    org.example.project.ui.ProvideCallerList(list) {
                    // The calendar is a row of its window, as the app draws it.
                    Box(Modifier.fillMaxSize().calendarDragPointer(drag).transientMenuDismissRoot(menus).callerList(list)) {
                        CompositionLocalProvider(org.example.project.ui.LocalInCallerRow provides true) { CalendarElementGrid(
                            view = CalendarElementView(day), selectedDate = day, today = day, nowMillis = noon, nowExactMillis = { noon },
                            records = records, pieces = null, realMillisFor = { it },
                            taskColors = emptyMap(), taskSheetColors = emptyMap(), calculating = false,
                            onFocus = {}, onAddAt = {},
                            onCommitBounds = { r, start, end, _ -> commits += Triple(r.entryId, start, end) },
                            onEditChoice = {}, onEditElementsAt = { _, _ -> }, onGoToTaskTree = { _, _ -> }, onToggleReminder = {},
                            onAdjustWeights = {}, overlapArmed = false, onToggleOverlap = {},
                            displayMode = CalendarDisplayMode.Day, lockTaskMillis = null, lockOnTask = false,
                            onLockOnTaskChange = {}, lockOnTaskNonce = 0, openingSpan = null,
                            onVisibleDaysChanged = { _, _ -> }, onNowLineResolutionChanged = {},
                        ) }
                    }
                    }
                }
            }
        }
        try {
            Steps(scene, drag, commits, teleports).run()
        } finally {
            onEdt { scene.close() }
        }
    }

    private inner class Steps(val scene: ImageComposeScene, val drag: CalendarElementDrag, val commits: List<Triple<String?, Long, Long>>, val teleports: List<Any>) {
        var time = 0L
        fun frames(n: Int = 6) = repeat(n) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
        fun send(type: PointerEventType, to: Offset, down: Boolean = false) {
            onEdt {
                time += 16L
                scene.sendPointerEvent(
                    type, to, timeMillis = time, buttons = PointerButtons(isPrimaryPressed = down),
                    button = if (type == PointerEventType.Move) null else PointerButton.Primary,
                )
            }
            frames()
        }
        fun rows() = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
            .mapNotNull { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }?.let { it to n.boundsInWindow } }
        /** A row of P: an interval by its name and its times. */
        fun inP(title: String) = rows().filter { it.first.startsWith("$title  ") }

        /** Where [hour] is on the column, read off the column itself. */
        fun pointAt(hour: Int): Offset = onEdt {
            // The day in strips side by side: the hour is in one of them, never the last here.
            (90..990 step 20).flatMap { x -> (150..440 step 3).map { Offset(x.toFloat(), it.toFloat()) } }
                .first { p -> drag.timeAt(p)?.let { it >= at(hour) && it < at(hour + 1) } == true }
        }
        fun dragFrom(hour: Int, by: Offset): Offset {
            val from = pointAt(hour)
            send(PointerEventType.Move, from)
            send(PointerEventType.Press, from, down = true)
            for (i in 1..4) send(PointerEventType.Move, from + by * (i / 4f), down = true)
            send(PointerEventType.Release, from + by)
            return from + by
        }
        fun click(at: Offset) {
            send(PointerEventType.Move, at)
            send(PointerEventType.Press, at, down = true)
            send(PointerEventType.Release, at)
        }
        fun closeP() = click(Offset(5f, 5f))
        fun ctrl() {
            onEdt { drag.onKey(isCtrl = true, down = true) }
            frames()
            onEdt { drag.onKey(isCtrl = true, down = false) }
            frames()
        }
        fun message() = rows().firstOrNull { it.first == PAUSED_DRAG_TEXT }
    }

    @Test
    fun an_ambiguous_press_drags_the_default_option_and_opens_P() = onTheGrid {
        frames(20)
        dragFrom(13, Offset(0f, 40f))
        assertEquals(1, inP("Work").size, "P is open: ${rows().map { it.first }}")
        assertEquals(1, inP("Away").size, "with the period too: ${rows()}")
        // P opens over the calendar, its caller's row, so as small as it may be: its rows are read all the same.
        for (name in listOf("Work", "Away")) inP(name).single().second.let { assertTrue(it.width > 4 * it.height, "\"$name\" on one line: $it") }
        val moved = commits.single().second - at(12)
        assertTrue(moved > 0L, "it moved with the hand")
        assertEquals(listOf(Triple<String?, Long, Long>("panel-1", at(12) + moved, at(16) + moved)), commits, "the likeliest is dragged, and done")
        closeP()
        assertEquals(1, commits.size, "closing P does nothing more")
    }

    @Test
    fun checking_and_unchecking_in_P_does_the_same_drag_again() = onTheGrid {
        frames(20)
        dragFrom(13, Offset(0f, 40f))
        val moved = commits.single().second - at(12)
        click(inP("Away").single().second.center)
        // The click opened the row's pop-up, pinned ([HoverPopupRow]): in a scene the press that closes it does only that.
        click(inP("Work").single().second.center)
        click(inP("Work").single().second.center)
        assertEquals(
            listOf(
                Triple<String?, Long, Long>("panel-1", at(12) + moved, at(16) + moved),
                Triple<String?, Long, Long>("panel-1", at(12) + moved, at(16) + moved),
                Triple<String?, Long, Long>("period-1", at(9) + moved, at(19) + moved),
                Triple<String?, Long, Long>("period-1", at(9) + moved, at(19) + moved),
            ),
            commits, "both, then the period alone — by the same drag",
        )
    }

    @Test
    fun a_press_let_go_where_it_was_made_drags_nothing_and_asks_nothing() = onTheGrid {
        frames(20)
        dragFrom(13, Offset.Zero)
        assertTrue(inP("Work").isEmpty(), "no drag, no P")
        assertTrue(commits.isEmpty(), "$commits")
    }

    @Test
    fun ctrl_pauses_the_drag_and_the_next_one_resumes_it_until_the_click_is_released() = onTheGrid {
        frames(20)
        val from = pointAt(13)
        send(PointerEventType.Move, from)
        send(PointerEventType.Press, from, down = true)
        send(PointerEventType.Move, from + Offset(0f, 20f), down = true)
        send(PointerEventType.Move, from + Offset(0f, 40f), down = true)
        ctrl()
        assertTrue(message() != null, "the message is on the calendar")
        assertEquals(1, commits.size, "what was dragged stays where it is")
        send(PointerEventType.Move, from + Offset(0f, 90f), down = true)
        assertEquals(1, commits.size)
        assertTrue(drag.blocks.isEmpty(), "paused: the pointer carries nothing")
        ctrl()
        assertTrue(message() == null)
        assertEquals(listOf<Any>("back"), teleports, "the mouse is where it was")
        send(PointerEventType.Move, from + Offset(0f, 60f), down = true)
        send(PointerEventType.Release, from + Offset(0f, 60f))
        val first = commits[0].second - at(12)
        val second = commits[1].second - at(12)
        assertEquals(2, commits.size)
        assertTrue(second in first + 1..first * 2, "$first then $second: from where the block first stood")
    }

    @Test
    fun a_click_on_the_message_resumes_the_drag_until_the_next_click() = onTheGrid {
        frames(20)
        val from = pointAt(13)
        send(PointerEventType.Move, from)
        send(PointerEventType.Press, from, down = true)
        send(PointerEventType.Move, from + Offset(0f, 20f), down = true)
        send(PointerEventType.Move, from + Offset(0f, 40f), down = true)
        ctrl()
        send(PointerEventType.Release, from + Offset(0f, 40f))
        assertEquals(1, commits.size, "the release of a paused drag does nothing")
        click(message()!!.second.center)
        assertTrue(message() == null, "resumed")
        assertEquals(1, commits.size)
        send(PointerEventType.Move, from + Offset(0f, 60f))
        assertEquals(listOf("panel-1"), drag.blocks.map { it.entryId }, "it follows with no button down")
        click(from + Offset(0f, 60f))
        assertEquals(2, commits.size)
        assertTrue(commits[1].second > commits[0].second)
        send(PointerEventType.Move, from + Offset(0f, 80f))
        assertTrue(drag.blocks.isEmpty(), "the click let it go")
    }

    @Test
    fun ctrl_pauses_a_drag_the_block_holds_by_its_own_gesture() = onTheGrid(listOf(task)) {
        frames(20)
        val from = pointAt(13)
        send(PointerEventType.Move, from)
        send(PointerEventType.Press, from, down = true)
        send(PointerEventType.Move, from + Offset(0f, 20f), down = true)
        send(PointerEventType.Move, from + Offset(0f, 40f), down = true)
        assertTrue(drag.blocks.isEmpty() && drag.heldInCalendar != null, "its own gesture has it")
        ctrl()
        assertTrue(message() != null)
        assertEquals(1, commits.size)
        send(PointerEventType.Move, from + Offset(0f, 90f), down = true)
        send(PointerEventType.Release, from + Offset(0f, 90f))
        assertEquals(1, commits.size, "the gesture it was taken from commits nothing")
        ctrl()
        send(PointerEventType.Move, from + Offset(0f, 60f))
        click(from + Offset(0f, 60f))
        assertEquals(2, commits.size, "$commits")
        assertEquals("panel-1", commits[1].first)
        assertTrue(commits[1].second > commits[0].second)
    }

    @Test
    fun another_paused_drag_takes_the_message_and_a_chord_is_no_stroke_of_ctrl() = onTheGrid {
        frames(20)
        val from = pointAt(13)
        repeat(2) {
            send(PointerEventType.Move, from)
            send(PointerEventType.Press, from, down = true)
            send(PointerEventType.Move, from + Offset(0f, 20f), down = true)
            send(PointerEventType.Move, from + Offset(0f, 40f), down = true)
            val held = drag.drag
            ctrl()
            send(PointerEventType.Release, from + Offset(0f, 40f))
            assertTrue(drag.paused === held && held != null)
        }
        assertEquals(1, rows().count { it.first == PAUSED_DRAG_TEXT }, "one message")
        onEdt {
            drag.onKey(isCtrl = true, down = true)
            drag.onKey(isCtrl = false, down = true)
            drag.onKey(isCtrl = false, down = false)
            drag.onKey(isCtrl = true, down = false)
        }
        frames()
        assertTrue(message() != null, "Ctrl+C resumes nothing")
    }
}
