package org.example.project

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.ui.CalendarDisplayMode
import org.example.project.ui.CalendarElementGrid
import org.example.project.ui.CalendarElementView
import org.example.project.ui.CalendarRecord
import org.example.project.ui.transientMenuDismissRoot

/**
 * docs/general/window_row.md § caller (user 2026-12-20: *"the current position of the mouse (e.g. the info bubble)"*), anomaly
 * 2026-12-20 (*"the info bubble in the calendar is not following the mouse"*): **the calendar's bubble moves with every move
 * of the pointer over a block, whichever way it goes** — on the real grid ([CalendarElementGrid]), whose blocks stand in no
 * list of rows: the pointer is the bubble's whole caller, so the bubble stands against the pointer itself, and a move
 * TOWARD it (left, up) puts the pointer on the bubble, not the block. The bubble reports those moves itself
 * ([org.example.project.ui.HoverBubbleWindow]'s `onPointerMoved`); before, the block heard nothing and the bubble stood still.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class CalendarBubbleFollowsPointerTest {
    private val tz = TimeZone.currentSystemDefault()
    private val day = LocalDate(2026, 11, 21)
    private fun at(hour: Int) = LocalDateTime(day.year, day.month, day.day, hour, 0).toInstant(tz).toEpochMilliseconds()

    @Test
    fun the_calendar_bubble_follows_every_move_of_the_pointer_and_has_no_search_bar() {
        val noon = at(12)
        val menus = org.example.project.ui.TransientMenuHost()
        val block = CalendarRecord(
            title = "Work", range = TaskTimeRange(at(2), at(22)), scheduled = true, manual = true,
            entryId = "panel-1", entryIds = listOf("panel-1"), taskId = TaskId("task-1"),
        )
        val scene = onEdt {
            ImageComposeScene(1000, 900, density = Density(1f)) {
                CompositionLocalProvider(org.example.project.ui.LocalTransientMenuHost provides menus) {
                    Box(Modifier.fillMaxSize().transientMenuDismissRoot(menus)) {
                        CalendarElementGrid(
                            view = CalendarElementView(day), selectedDate = day, today = day, nowMillis = noon, nowExactMillis = { noon },
                            records = listOf(block), pieces = null, realMillisFor = { it },
                            taskColors = emptyMap(), taskSheetColors = emptyMap(), calculating = false,
                            onFocus = {}, onAddAt = {}, onCommitBounds = { _, _, _, _ -> }, onEditChoice = {},
                            onEditElementsAt = { _, _ -> }, onGoToTaskTree = { _, _ -> }, onToggleReminder = {},
                            onAdjustWeights = {}, overlapArmed = false, onToggleOverlap = {},
                            displayMode = CalendarDisplayMode.Day, lockTaskMillis = null, lockOnTask = false,
                            onLockOnTaskChange = {}, lockOnTaskNonce = 0, openingSpan = null,
                            onVisibleDaysChanged = { _, _ -> }, onNowLineResolutionChanged = {},
                        )
                    }
                }
            }
        }
        var time = 0L
        fun frames(n: Int = 4) = repeat(n) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
        fun nodes() = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
        // The bubble's row: the block's title and its times ("Work · …"), the block's own label being "Work" alone.
        fun bubble(): Rect? = nodes().lastOrNull { n ->
            n.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith("Work · ") } == true
        }?.boundsInWindow
        fun move(to: Offset) {
            onEdt { time += 16L; scene.sendPointerEvent(PointerEventType.Move, to, timeMillis = time) }
            frames()
        }
        try {
            frames(20)
            var p = Offset(700f, 450f)
            move(p)
            var was = assertNotNull(bubble(), "hovered, the block shows its bubble")
            // Toward the bubble (it stands up and left of the pointer, far from the bottom right) and away from it.
            val steps = listOf(Offset(-9f, 0f), Offset(-9f, -6f), Offset(0f, -9f), Offset(-4f, -4f), Offset(11f, 0f), Offset(7f, 8f))
            for ((i, d) in steps.withIndex()) {
                p += d
                move(p)
                val now = assertNotNull(bubble(), "step $i: the bubble still shown, the pointer at $p")
                assertEquals(was.left + d.x, now.left, 1.5f, "step $i: the pointer moved by $d, the bubble with it: $was → $now")
                assertEquals(was.top + d.y, now.top, 1.5f, "step $i: the pointer moved by $d, the bubble with it: $was → $now")
                assertTrue(!now.contains(p), "step $i: the bubble never under the pointer $p: $now")
                was = now
            }
            val fields = nodes().filter { it.config.getOrNull(SemanticsActions.SetText) != null }
            assertTrue(fields.isEmpty(), "no search bar in the calendar's bubble: ${fields.map { it.boundsInWindow }}")
        } finally {
            onEdt { scene.close() }
        }
    }
}
