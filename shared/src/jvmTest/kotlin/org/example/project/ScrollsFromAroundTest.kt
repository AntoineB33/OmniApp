package org.example.project

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.asCoroutineDispatcher
import org.example.project.scheduler.domain.AudioElement
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskTreeView
import org.example.project.ui.scrollsFromAround

/**
 * **What is around a list scrolls it as its rows do** (`docs/invariants/task-tree.md`, `ui/ScrollsFromAround.kt`): by the wheel (user
 * rule 2026-11-12) and by a finger — and a finger that catches it still moving takes it along, rows or not.
 */
@OptIn(ExperimentalComposeUiApi::class)
class ScrollsFromAroundTest {

    /** Thrown from [at] by [by], caught at the same place while it still moves, then dragged on by [on]: how far [place] went since it was caught. */
    private fun caught(at: Offset, by: Float, on: Float, finger: (PointerEventType, Offset) -> Unit, frames: (Int) -> Unit, place: () -> Float): Float {
        finger(PointerEventType.Press, at)
        for (moved in swipeSteps(by, 4)) { finger(PointerEventType.Move, at + Offset(0f, moved)); frames(1) }
        finger(PointerEventType.Release, at + Offset(0f, by)); frames(3)
        val thrown = place()
        frames(1)
        assertTrue(abs(place() - thrown) > 1f, "it is still moving")
        finger(PointerEventType.Press, at); frames(2)
        val before = place()
        for (moved in swipeSteps(on, 10)) { finger(PointerEventType.Move, at + Offset(0f, moved)); frames(1) }
        // Held a moment before the lift, so that it throws nothing.
        repeat(10) { finger(PointerEventType.Move, at + Offset(0f, on)); frames(1) }
        finger(PointerEventType.Release, at + Offset(0f, on)); frames(60)
        return place() - before
    }

    @Test
    fun the_task_tree_caught_still_moving_follows_the_finger() {
        val tasks = (1..90).fold(SchedulerState.empty()) { state, n ->
            SchedulerReducer.reduce(state, SchedulerIntent.SetCellTitle(state.lists[state.rootListId]!!.cellIds.last(), "Task $n"))
        }
        val eventThread = java.util.concurrent.Executor { javax.swing.SwingUtilities.invokeLater(it) }.asCoroutineDispatcher()
        val scene = onEdt {
            ImageComposeScene(360, 500, density = Density(1f), coroutineContext = eventThread) {
                MaterialTheme { Box(Modifier.fillMaxSize()) { TaskTreeView(state = tasks, priorities = emptyMap(), onIntent = {}, keyboardActive = true, modifier = Modifier.fillMaxSize()) } }
            }
        }
        var time = 0L
        fun frames(n: Int) = repeat(n) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
        // A tree lays out every row, seen or not.
        fun place(): Float = onEdt {
            scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                .first { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Task 45" } == true }.positionInRoot.y
        }
        try {
            frames(8)
            val on = caught(Offset(60f, 400f), by = -100f, on = -150f, finger = { type, at -> scene.sendFinger(type, at, time) }, frames = ::frames, place = ::place)
            assertEquals(-150f, on, 3f, "dragged on by 150")
        } finally {
            onEdt { scene.close() }
        }
    }

    private val rain = SchedulerState.empty().copy(chronos = bells, audios = listOf(AudioElement("audio-1", "Rain")))

    private fun window(config: SearchDomain.Config, test: ShortWindow.() -> Unit) {
        val window = ShortWindow(rain, config)
        try {
            window.listed()
            window.test()
        } finally {
            window.close()
        }
    }

    /** (Opened [byFinger] for a finger: in a scene, the first press of one after the mouse's still holds the mouse, which the list follows.) */
    private fun actionsOfRain(byFinger: Boolean = false, test: ShortWindow.() -> Unit) = window(searchesBells.copy(added = listOf("Audio/audio-1"))) {
        arrow("Audio: Rain", ACTIONS).let { if (byFinger) tap(it) else click(it) }
        test()
    }

    private val first = "Open or remove from the list"

    private fun ShortWindow.title(): Offset = assertNotNull(row("Audio: Rain", ACTIONS)).center

    @Test
    fun a_search_list_caught_still_moving_follows_the_finger() = window(searchesBells) {
        // Where "Bell 10" is or would be, read off a row in the middle of what is in view.
        val apart = top("Bell 12") - top("Bell 11")
        fun place(): Float = bells.indices.filter { row(bells[it].label) != null }.let { it[it.size / 2] }.let { top(bells[it].label) - it * apart }
        val on = caught(Offset(200f, 480f), by = -60f, on = -150f, finger = ::finger, frames = ::frames, place = ::place)
        assertEquals(-150f, on, 3f, "dragged on by 150")
    }

    /** The title kept over the rows is no row of the list, which nothing that began on it ever reached. */
    @Test
    fun a_finger_scrolls_the_rows_from_the_title_kept_over_them() = actionsOfRain(byFinger = true) {
        swipe(OVER_ACTIONS, by = -90f)
        assertEquals(null, row(first, ACTIONS), "scrolled")
        swipe(title(), by = 120f)
        assertNotNull(row(first, ACTIONS), "back, from the title: ${texts()}")
        assertEquals(emptyList(), selected(ACTIONS), "and it selected nothing")
    }

    @Test
    fun the_wheel_scrolls_the_rows_over_the_title_kept_over_them() = actionsOfRain {
        wheelUntil(OVER_ACTIONS) { row(first, ACTIONS) == null }
        wheelUntil(title(), down = false) { row(first, ACTIONS) != null }
        wheelUntil(title()) { row(first, ACTIONS) == null }
    }

    /** User rule 2026-11-12: a section's sides, its bar and its scrollbar scroll its list — and never its neighbour's. */
    @Test
    fun the_wheel_anywhere_in_a_section_scrolls_its_list() = actionsOfRain {
        val head = assertNotNull(texts().firstOrNull { it.startsWith("Actions on the added elements") })
        val list = assertNotNull(row(first, ACTIONS))
        val results = top("Bell 12")
        val around = mapOf(
            "its head" to assertNotNull(row(head, ACTIONS)).center,
            "its bar" to assertNotNull(row("Search", ACTIONS)).center,
            "its margin" to Offset(ShortWindow.LINE + 2f, list.center.y),
            "its scrollbar" to Offset(ShortWindow.WIDTH - 24f, list.center.y),
        )
        for ((what, at) in around) {
            val before = top(first, ACTIONS)
            wheel(at, 1)
            assertTrue((row(first, ACTIONS)?.top ?: 0f) < before - 4f, "$what ($at) scrolls it: $before -> ${row(first, ACTIONS)}")
            wheel(at, -3)
            assertStill(before, top(first, ACTIONS), "$what, and back")
            assertStill(results, top("Bell 12"), "$what: the results on its left")
        }
    }

    @Test
    fun past_the_end_of_its_list_the_wheel_scrolls_what_holds_it() {
        val inner = LazyListState()
        val outer = LazyListState()
        fun LazyListState.place() = onEdt { firstVisibleItemIndex * 34 + firstVisibleItemScrollOffset }
        val eventThread = java.util.concurrent.Executor { javax.swing.SwingUtilities.invokeLater(it) }.asCoroutineDispatcher()
        val scene = onEdt {
            ImageComposeScene(300, 400, density = Density(1f), coroutineContext = eventThread) {
                LazyColumn(state = outer, modifier = Modifier.fillMaxSize()) {
                    item {
                        Column(Modifier.fillMaxWidth().height(200.dp).scrollsFromAround(inner)) {
                            Box(Modifier.fillMaxWidth().height(40.dp))
                            LazyColumn(state = inner, modifier = Modifier.fillMaxSize()) { items(6) { Box(Modifier.fillMaxWidth().height(34.dp)) } }
                        }
                    }
                    items(20) { Box(Modifier.fillMaxWidth().height(34.dp)) }
                }
            }
        }
        var time = 0L
        fun turnOverItsHead() {
            onEdt { time += 50L; scene.sendPointerEvent(PointerEventType.Scroll, Offset(150f, 20f), scrollDelta = Offset(0f, 1f), timeMillis = time) }
            repeat(20) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
        }
        try {
            onEdt { scene.render(0L) }
            turnOverItsHead()
            assertTrue(inner.place() > 0, "the list under its head")
            assertEquals(0, outer.place(), "and it alone")
            repeat(8) { turnOverItsHead() }
            assertEquals(6 * 34 - 160, inner.place(), "to its end")
            assertTrue(outer.place() > 0, "then what holds it")
        } finally {
            onEdt { scene.close() }
        }
    }
}
