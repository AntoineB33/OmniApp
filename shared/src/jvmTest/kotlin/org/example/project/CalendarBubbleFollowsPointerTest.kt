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
import org.example.project.ui.callerList
import org.example.project.ui.callerRow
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

    private fun at(hour: Int, minute: Int) = LocalDateTime(day.year, day.month, day.day, hour, minute).toInstant(tz).toEpochMilliseconds()

    /**
     * docs/general/window_row.md § caller (user 2026-12-20: the caller *"the current position of the mouse (e.g. the info bubble)"*),
     * anomaly 2026-12-20 (a screenshot: the bubble of "what to eat" at the calendar's top left, far from the pointer):
     * **the calendar's bubble sticks to the ELEMENT under the pointer** — the block it is the row of — hiding none of it,
     * then as near the pointer as it can; never to the row of the list holding the whole calendar. Drawn as the app draws
     * it: the calendar a row of a list ([callerRow], [callerList]), which the test before this one left out.
     */
    @Test
    fun in_a_row_of_a_list_the_calendar_bubble_sticks_to_the_block_under_the_pointer() {
        val noon = at(12, 0)
        val menus = org.example.project.ui.TransientMenuHost()
        val block = CalendarRecord(
            title = "Work", range = TaskTimeRange(at(12, 20), at(12, 40)), scheduled = true, manual = true,
            entryId = "panel-1", entryIds = listOf("panel-1"), taskId = TaskId("task-1"),
        )
        val scene = onEdt {
            ImageComposeScene(1000, 900, density = Density(1f)) {
                CompositionLocalProvider(org.example.project.ui.LocalTransientMenuHost provides menus) {
                    val list = org.example.project.ui.rememberCallerList()
                    org.example.project.ui.ProvideCallerList(list) {
                        Box(Modifier.fillMaxSize().transientMenuDismissRoot(menus).callerList(list)) {
                            Box(Modifier.fillMaxSize().callerRow(0, "calendar")) {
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
            }
        }
        var time = 0L
        fun frames(n: Int = 4) = repeat(n) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
        fun move(to: Offset) {
            onEdt { time += 16L; scene.sendPointerEvent(PointerEventType.Move, to, timeMillis = time) }
            frames()
        }
        // The bubble's window: in the semantics owner showing "Work · …", the largest box smaller than the scene.
        fun bubbleWindow(): Rect? = onEdt {
            val nodes = scene.semanticsOwners.firstOrNull { owner ->
                owner.getAllSemanticsNodes(mergingEnabled = false).any { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith("Work · ") } == true }
            }?.getAllSemanticsNodes(mergingEnabled = false) ?: return@onEdt null
            nodes.map { it.boundsInWindow }.filter { it.width in 1f..500f && it.height > 0f }.maxByOrNull { it.width * it.height }
        }
        // The block: the box the "Work" label stands in (the label's parent in the semantics tree).
        fun blockBox(): Rect = onEdt {
            scene.semanticsOwners.first().getAllSemanticsNodes(mergingEnabled = false)
                .first { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Work" } == true && n.boundsInWindow.width > 0f }
                .parent!!.boundsInWindow
        }
        // Which corner of the bubble the pointer is at: it changes as the pointer crosses the block's middle, the bubble
        // going to the side hiding less of the block (the doc's first term) — the same corner, it moved with the pointer.
        fun corner(r: Rect, p: Offset) = (kotlin.math.abs(p.x - r.left) < kotlin.math.abs(p.x - r.right)) to (kotlin.math.abs(p.y - r.top) < kotlin.math.abs(p.y - r.bottom))
        fun onEdge(r: Rect, p: Offset): Boolean {
            val near = { a: Float, b: Float -> kotlin.math.abs(a - b) <= 1.5f }
            val inX = p.x >= r.left - 1.5f && p.x <= r.right + 1.5f
            val inY = p.y >= r.top - 1.5f && p.y <= r.bottom + 1.5f
            return inX && inY && (near(p.x, r.left) || near(p.x, r.right) || near(p.y, r.top) || near(p.y, r.bottom))
        }
        try {
            frames(20)
            val box = blockBox()
            assertTrue(box.width in 100f..300f && box.height in 40f..200f, "the block found: $box")
            var p = box.center
            move(p)
            var was = assertNotNull(bubbleWindow(), "hovered, the block shows its bubble")
            // Not at the corner of the row holding the calendar (the screenshot's anomaly): against the pointer itself.
            assertTrue(onEdge(was, p), "the bubble stuck to the pointer $p (on its edge, not over it): $was")
            var followed = 0
            for ((i, d) in listOf(Offset(-9f, 0f), Offset(-9f, -6f), Offset(0f, -9f), Offset(5f, 4f), Offset(11f, 0f), Offset(7f, 8f)).withIndex()) {
                p += d
                move(p)
                val now = assertNotNull(bubbleWindow(), "step $i: the bubble still shown at $p")
                assertTrue(onEdge(now, p), "step $i: the bubble stuck to the pointer $p: $now")
                if (corner(now, p) == corner(was, p - d)) {
                    followed++
                    assertEquals(was.left + d.x, now.left, 1.5f, "step $i: the pointer moved by $d, the bubble with it: $was → $now")
                    assertEquals(was.top + d.y, now.top, 1.5f, "step $i: the pointer moved by $d, the bubble with it: $was → $now")
                }
                was = now
            }
            assertTrue(followed >= 3, "most steps keep the bubble's corner and check it moved with the pointer: $followed")
        } finally {
            onEdt { scene.close() }
        }
    }
}
