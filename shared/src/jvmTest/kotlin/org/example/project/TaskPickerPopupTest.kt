package org.example.project

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import org.example.project.general.SceneJudge
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.GeneralMdMarks
import org.example.project.ui.LocalPopupResizer
import org.example.project.ui.PickerPlace
import org.example.project.ui.PopupEdge
import org.example.project.ui.PopupResizer
import org.example.project.ui.StandingPopup
import org.example.project.ui.TaskPickerMenu

/**
 * `docs/general/window_row.md` for the task picker, the one pop-up outside the app's window: *"The pop-up window must never be bigger than its
 * list. If the number of rows in the pop-up changes, the size is adjusted, but doesn't move, except if it is impossible
 * otherwise"* (until 2026-12-23 it was 460 x 520 whatever it listed), *"Every window is resizable and movable"*, *"It must never be
 * hidden by the sides of the app"* — here its screen's. What it shows, drawn in a scene; and where it stands ([PickerPlace]).
 */
@OptIn(ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class TaskPickerPopupTest {
    private val judge = SceneJudge(900, 800)

    private fun account(titles: List<String>): SchedulerState = titles.fold(SchedulerState.empty()) { state, title ->
        SchedulerReducer.reduce(state, SchedulerIntent.SetCellTitle(state.lists[state.rootListId]!!.cellIds.last(), title))
    }

    private class Hand : PopupResizer {
        val size = mutableStateOf<IntSize?>(null)
        override fun stuckEdges() = emptySet<PopupEdge>()
        override fun resizeBy(edge: PopupEdge, delta: Offset) = Unit
        override val asked: IntSize? get() = size.value
    }

    private inner class Picker(state: SchedulerState) {
        val hand = Hand()
        private val scene = onEdt {
            ImageComposeScene(900, 800, density = Density(1f)) {
                MaterialTheme {
                    CompositionLocalProvider(LocalPopupResizer provides hand) {
                        Box(Modifier.fillMaxSize()) { TaskPickerMenu(state, nowMillis = 0L, restrictionNowMillis = 0L, onPick = {}, onDismiss = {}) }
                    }
                }
            }
        }
        private var time = 0L
        fun settle() = repeat(12) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
        fun nodes(): List<Pair<Int, SemanticsNode>> = with(judge) { scene.nodes() }

        /** Where its window is drawn. */
        fun window(): Rect = nodes().filter { it.first == 0 && it.second.config.getOrNull(GeneralMdMarks.SearchWindow) != null }
            .map { it.second.boundsInWindow }.maxBy { it.width * it.height }

        fun type(text: String) {
            val field = nodes().last { it.second.config.contains(SemanticsActions.SetText) && it.second.boundsInWindow.height > 0f }.second
            onEdt { field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(text)) }
            settle()
        }
        fun close() = onEdt { scene.close() }
    }

    private fun picker(state: SchedulerState, check: Picker.() -> Unit) = Picker(state).run {
        try {
            settle()
            check()
        } finally {
            close()
        }
    }

    private fun Picker.assertAsLargeAsItsRows(said: String): Rect = window().also {
        assertEquals(emptyList(), judge.biggerThanItsList(nodes(), 0, it), said)
        assertEquals(Offset.Zero, it.topLeft, "$said: laid out from its window's corner")
    }

    @Test
    fun it_is_as_tall_as_its_rows() {
        val none = picker0(emptyList())
        val few = picker0(listOf("Gardening", "Piano"))
        val many = picker0((1..60).map { "Task $it" })
        assertTrue(none.height < few.height && few.height < many.height, "taller with more tasks to list: $none, $few, $many")
        assertTrue(many.height <= 520f, "its list scrolls past the most it opens at: $many")
        assertEquals(setOf(460f), setOf(none.width, few.width, many.width))
    }

    private fun picker0(titles: List<String>): Rect {
        var at = Rect.Zero
        picker(account(titles)) { at = assertAsLargeAsItsRows("${titles.size} tasks") }
        return at
    }

    @Test
    fun it_shrinks_and_grows_with_what_is_typed() = picker(account(listOf("Gardening", "Garage", "Piano"))) {
        val before = assertAsLargeAsItsRows("nothing typed: every title suggested")
        type("Ga")
        val two = assertAsLargeAsItsRows("two titles suggested")
        assertTrue(two.height < before.height, "one row less: $before -> $two")
        type("zzz")
        val nothing = assertAsLargeAsItsRows("nothing to suggest")
        assertTrue(nothing.height < two.height, "$two -> $nothing")
        type("")
        assertEquals(before, assertAsLargeAsItsRows("nothing typed again"))
    }

    @Test
    fun resized_by_hand_it_is_as_wide_as_asked_and_never_taller_than_its_rows() = picker(account(listOf("Gardening", "Piano"))) {
        val before = window()
        hand.size.value = IntSize(600, 700)
        settle()
        val larger = assertAsLargeAsItsRows("made larger")
        assertEquals(600f, larger.width)
        assertTrue(larger.height <= before.height + 1f, "$before -> $larger")
        hand.size.value = IntSize(300, 150)
        settle()
        assertEquals(Rect(0f, 0f, 300f, 150f), window(), "made smaller: its rows scroll in it")
    }

    // --- Where it stands -------------------------------------------------------------------------------

    private val screen = IntRect(100, 40, 1920, 1040)
    private val clock = TestTimeSource()

    @Test
    fun it_sticks_to_the_pointer_whole_on_its_screen_at_every_edge_and_corner() {
        val size = IntSize(460, 480)
        for (x in listOf(100, 101, 559, 560, 900, 1459, 1460, 1919, 1920)) for (y in listOf(40, 41, 519, 520, 560, 561, 1039, 1040)) {
            val at = PickerPlace(IntOffset(x, y), screen).bounds(size, scale = 1.0)
            assertEquals(size, at.size, "a chord struck at ($x, $y): $at")
            assertTrue(at.left >= screen.left && at.top >= screen.top && at.right <= screen.right && at.bottom <= screen.bottom, "on its screen, from ($x, $y): $at")
            assertTrue(x in at.left..at.right && y in at.top..at.bottom, "against the pointer, from ($x, $y): $at")
        }
    }

    @Test
    fun open_it_keeps_its_place_as_its_rows_change() {
        val place = PickerPlace(IntOffset(900, 700), screen, StandingPopup(clock))
        val opened = place.bounds(IntSize(460, 300), scale = 1.0)
        clock += 700.milliseconds
        for (tall in listOf(400, 120, 300)) {
            val now = place.bounds(IntSize(460, tall), scale = 1.0)
            assertEquals(IntSize(460, tall), now.size)
            assertEquals(opened.left, now.left, "$tall tall: $opened -> $now")
            assertTrue(now.bottom == opened.bottom || now.top == opened.top, "its edge on the pointer stays: $opened -> $now")
        }
        assertEquals(opened, place.bounds(IntSize(460, 300), scale = 1.0))
    }

    /** Its rows are measured in pixels, its window sized in AWT units: at 150 % and 125 %, whole and unchanged from one layout to the next. */
    @Test
    fun on_a_scaled_screen_its_window_holds_its_rows() {
        for (scale in listOf(1.0, 1.25, 1.5, 1.75, 2.0)) {
            val place = PickerPlace(IntOffset(900, 700), screen, StandingPopup(clock))
            for (tall in 201..260) {
                val pixels = IntSize((460 * scale).toInt(), tall)
                val at = place.bounds(pixels, scale)
                assertTrue(at.width * scale >= pixels.width && at.height * scale >= pixels.height, "$pixels px at $scale: $at")
                assertTrue(at.height * scale < pixels.height + scale + 1e-6, "no more than a unit too tall: $pixels px at $scale: $at")
                assertEquals(at, place.bounds(pixels, scale), "laid out again: unchanged")
            }
        }
    }

    @Test
    fun moved_by_its_head_it_stays_where_it_was_left() {
        val place = PickerPlace(IntOffset(900, 700), screen, StandingPopup(clock))
        place.bounds(IntSize(460, 300), scale = 1.0)
        clock += 700.milliseconds
        val left = IntRect(IntOffset(200, 600), IntSize(460, 300))
        place.movedTo(left, screen)
        assertEquals(left, place.bounds(IntSize(460, 300), scale = 1.0), "laid out again: where it was left")
        assertEquals(IntRect(IntOffset(200, 600), IntSize(460, 420)), place.bounds(IntSize(460, 420), scale = 1.0), "more rows: down from there")
        assertEquals(IntRect(IntOffset(200, 540), IntSize(460, 500)), place.bounds(IntSize(460, 500), scale = 1.0), "too many: up by what the screen would cut")
        assertEquals(emptySet(), place.standing.stuckEdges(), "stuck to nothing")
        // On another screen: whole on that one.
        val beside = IntRect(IntOffset(screen.right, 0), IntSize(1280, 1000))
        val there = IntRect(IntOffset(screen.right + 100, 650), IntSize(460, 300))
        place.movedTo(there, beside)
        assertEquals(there, place.bounds(IntSize(460, 300), scale = 1.0), "where it was left, on the screen beside")
        assertEquals(IntRect(IntOffset(screen.right + 100, 580), IntSize(460, 420)), place.bounds(IntSize(460, 420), scale = 1.0), "more rows: up by what that screen would cut")
    }

    @Test
    fun moved_as_soon_as_it_opens_it_is_not_put_back() {
        val place = PickerPlace(IntOffset(900, 700), screen, StandingPopup(clock))
        place.bounds(IntSize(460, 300), scale = 1.0)
        clock += 100.milliseconds
        val left = IntRect(IntOffset(1200, 100), IntSize(460, 300))
        place.movedTo(left, screen)
        assertEquals(left, place.bounds(IntSize(460, 300), scale = 1.0))
        assertEquals(IntRect(IntOffset(1200, 100), IntSize(460, 340)), place.bounds(IntSize(460, 340), scale = 1.0))
    }

    @Test
    fun an_edge_dragged_by_hand_moves_that_edge_alone() {
        val place = PickerPlace(IntOffset(900, 700), screen, StandingPopup(clock))
        /** Laid out in the room it is given, a list [rows] tall in all; until nothing changes. */
        fun laidOut(rows: Int): IntRect {
            var at = IntRect.Zero
            repeat(4) {
                val room = place.room(1.0)
                at = place.bounds(IntSize((place.standing.resizer.asked?.width ?: 460).coerceIn(room.minWidth, room.maxWidth), minOf(rows, room.maxHeight)), 1.0)
            }
            return at
        }
        val opened = laidOut(300)
        clock += 700.milliseconds
        place.standing.resizer.resizeStarts()
        place.standing.resizer.resizeBy(PopupEdge.Left, Offset(-80f, 0f))
        assertEquals(IntRect(opened.left - 80, opened.top, opened.right, opened.bottom), laidOut(300), "its left edge, 80 to the left")
        place.standing.resizer.resizeStarts()
        place.standing.resizer.resizeBy(PopupEdge.Top, Offset(0f, 100f))
        assertEquals(IntRect(opened.left - 80, opened.top + 100, opened.right, opened.bottom), laidOut(300), "its top edge, 100 down")
        place.standing.resizer.resizeStarts()
        place.standing.resizer.resizeBy(PopupEdge.Top, Offset(0f, -400f))
        assertEquals(IntRect(opened.left - 80, opened.top, opened.right, opened.bottom), laidOut(300), "never taller than its rows")
    }
}
