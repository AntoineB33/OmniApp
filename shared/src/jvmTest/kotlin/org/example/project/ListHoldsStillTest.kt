package org.example.project

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.asCoroutineDispatcher
import org.example.project.scheduler.domain.AudioElement
import org.example.project.scheduler.domain.ElementLink
import org.example.project.scheduler.domain.ElementTree
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.ChronoEntry
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.AddedActionHandlers
import org.example.project.ui.ArrowSearches
import org.example.project.ui.EMBEDDED_SEARCH_SPLITS
import org.example.project.ui.EmbeddedSearchRequest
import org.example.project.ui.FieldSearchPopupHost
import org.example.project.ui.FieldSearchPopupLayer
import org.example.project.ui.LocalArrowOwner
import org.example.project.ui.LocalArrowRoot
import org.example.project.ui.LocalArrowSearches
import org.example.project.ui.LocalEmbeddedSearch
import org.example.project.ui.LocalFieldSearchPopupHost
import org.example.project.ui.LocalTransientMenuHost
import org.example.project.ui.SearchPicker
import org.example.project.ui.SearchRowOpeners
import org.example.project.ui.SearchSplits
import org.example.project.ui.SearchWindow
import org.example.project.ui.TransientMenuHost
import org.example.project.ui.transientMenuDismissRoot

/** A Search window too short for its lists, driven by a mouse, the keys, or a finger as a touch screen reports one. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
internal class ShortWindow(start: SchedulerState, config: SearchDomain.Config, private val splits: SearchSplits = SearchSplits(), picker: SearchPicker? = null) {
    var state by mutableStateOf(start)
    var config by mutableStateOf(config)
    var kept: SearchSplits = splits
        private set

    private val openers = SearchRowOpeners(onOpenTaskEdit = {}, onOpenCategory = {}, onOpenPeriodKind = {}, onEditAlarmOrTimer = {}, onEditReminder = {})
    private val handlers =
        AddedActionHandlers(
            onStartNow = {}, onEdit = {}, onGoToTaskTree = {}, onDeepCopyCell = {}, onOpenResilienceSearch = {},
            onOpenKindSearch = {}, timerRun = { _, _ -> }, reminderEditor = {}, onCreate = {},
            onDuplicate = { _, _ -> emptyList() }, onPlaceOnCalendar = {},
        )
    private val fields = FieldSearchPopupHost()
    private val menus = TransientMenuHost()
    private var time = 0L
    private val eventThread = java.util.concurrent.Executor { javax.swing.SwingUtilities.invokeLater(it) }.asCoroutineDispatcher()

    private val scene = onEdt {
        // Its effects run between two frames, as the app's do: by default they run inside the composition that starts them.
        ImageComposeScene(WIDTH, HEIGHT, density = Density(1f), coroutineContext = eventThread) {
            val embedded: @androidx.compose.runtime.Composable (EmbeddedSearchRequest, Modifier) -> Unit = { request, modifier ->
                SearchWindow(
                    state = state, openers = openers, onStartTaskNow = {}, onGoToTaskTree = { _, _ -> }, onDeepCopyCell = {},
                    actionHandlers = handlers, onIntent = { state = SchedulerReducer.reduce(state, it) }, onDismiss = {}, config = request.config,
                    onConfigChange = request.onConfigChange, splits = EMBEDDED_SEARCH_SPLITS, embedded = true, onDrop = request.onDrop,
                    canDrop = request.canDrop, picker = request.picker, barOutside = request.barOutside, modifier = modifier,
                )
            }
            val inside = remember { ArrowSearches(read = { this@ShortWindow.config.inside }, write = { _, inside -> this@ShortWindow.config = this@ShortWindow.config.copy(inside = inside) }) }
            CompositionLocalProvider(
                LocalFieldSearchPopupHost provides fields, LocalTransientMenuHost provides menus, LocalEmbeddedSearch provides embedded,
                LocalArrowSearches provides inside, LocalArrowOwner provides "Search", LocalArrowRoot provides "Search",
            ) {
                Box(Modifier.fillMaxSize().transientMenuDismissRoot(menus)) {
                    SearchWindow(
                        state = state, openers = openers, onStartTaskNow = {}, onGoToTaskTree = { _, _ -> }, onDeepCopyCell = {},
                        actionHandlers = handlers, onIntent = { state = SchedulerReducer.reduce(state, it) }, onDismiss = {},
                        config = this@ShortWindow.config, onConfigChange = { this@ShortWindow.config = it },
                        splits = splits, onSplitsChange = { kept = it }, picker = picker,
                        initialOffset = Offset.Zero, initialSize = Size(WIDTH.toFloat(), HEIGHT.toFloat()),
                    )
                    FieldSearchPopupLayer(fields)
                }
            }
        }
    }

    fun frames(n: Int = 30) = repeat(n) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }

    /** The results are searched off the UI thread: frames until they are in. */
    fun listed() = repeat(20) { frames(1); Thread.sleep(10) }

    /** What the window gave to be kept last: where its list stands is told once the scroll is over, not as it ends. */
    fun lastKept(): SearchSplits {
        do { val before = kept; listed() } while (kept !== before)
        return kept
    }

    fun change(what: () -> Unit) { onEdt { what(); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }; listed() }

    // --- What is drawn ------------------------------------------------------------------------------------------------

    private fun nodes(): List<SemanticsNode> = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
    private fun textOf(n: SemanticsNode): String? = n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
    private fun List<SemanticsNode>.named(text: String) = filter { textOf(it) == text && it.boundsInWindow.height > 0f }
    fun popups(): Int = onEdt { scene.semanticsOwners.size - 1 }
    fun texts(): List<String> = nodes().filter { it.boundsInWindow.height > 0f }.mapNotNull(::textOf)

    /** Where the row [text] is drawn in the window's half [right] (its actions and added elements) or the other (its results); null: out of view. */
    fun row(text: String, right: Boolean = false): Rect? =
        nodes().named(text).map { it.boundsInWindow }.filter { (it.left > LINE) == right }.minByOrNull { it.top }

    fun top(text: String, right: Boolean = false): Float = assertNotNull(row(text, right), "no \"$text\" in view: ${texts()}").top

    /** The arrow on the line of [text], left of it. */
    fun arrow(text: String, right: Boolean = false): Offset {
        val row = assertNotNull(row(text, right), "no \"$text\" in view: ${texts()}")
        return assertNotNull(
            nodes().filter { textOf(it) in ARROWS && abs(it.boundsInWindow.center.y - row.center.y) < 10f && it.boundsInWindow.right <= row.left + 1f }
                .maxByOrNull { it.boundsInWindow.left },
            "no arrow before \"$text\"",
        ).boundsInWindow.center
    }

    /** The ✕ at the end of the line of [text]. */
    fun cross(text: String): Offset {
        val row = assertNotNull(row(text), "no \"$text\" in view: ${texts()}")
        return assertNotNull(
            nodes().firstOrNull { textOf(it) == "✕" && abs(it.boundsInWindow.center.y - row.center.y) < 10f && it.boundsInWindow.left > row.right && it.boundsInWindow.right < LINE },
            "no ✕ after \"$text\"",
        ).boundsInWindow.center
    }

    /** Where the selected row's own text is drawn; null: it is out of view. */
    fun selectedAt(right: Boolean = false): Rect? = selected(right).singleOrNull()?.takeIf { it != "?" }?.let { row(it, right) }

    fun selected(right: Boolean = false): List<String> {
        val all = nodes()
        val rows = all.filter { it.config.getOrNull(SemanticsProperties.Selected) == true && it.boundsInWindow.height > 0f && (it.boundsInWindow.left > LINE) == right }
        return rows.map { row -> all.firstOrNull { n -> textOf(n)?.let { it !in ARROWS && it != "chrono" } == true && row.boundsInWindow.contains(n.boundsInWindow.center) }?.let(::textOf) ?: "?" }
    }

    /** The one field whose text this writes: the results' search bar. */
    fun type(text: String) {
        val bar = nodes().filter { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.SetText) != null && it.boundsInWindow.left < LINE }.minBy { it.boundsInWindow.top }
        onEdt { bar.config[androidx.compose.ui.semantics.SemanticsActions.SetText].action!!.invoke(androidx.compose.ui.text.AnnotatedString(text)) }
        listed()
    }

    // --- The mouse and the keys ---------------------------------------------------------------------------------------

    fun click(at: Offset, secondary: Boolean = false) {
        val button = if (secondary) PointerButton.Secondary else PointerButton.Primary
        onEdt {
            time += 1_000L
            scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = time)
            scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = time, buttons = PointerButtons(isPrimaryPressed = !secondary, isSecondaryPressed = secondary), button = button)
            time += 30
            scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = time, button = button)
        }
        frames()
    }

    fun wheel(at: Offset, notches: Int) {
        repeat(abs(notches)) {
            onEdt { time += 50L; scene.sendPointerEvent(PointerEventType.Scroll, at, scrollDelta = Offset(0f, if (notches > 0) 1f else -1f), timeMillis = time) }
            frames(8)
        }
        frames()
    }

    /** The wheel turned over [at] until [there], a notch at a time (a notch is a twentieth of the list). */
    fun wheelUntil(at: Offset, down: Boolean = true, there: () -> Boolean) {
        var turns = 0
        while (!there() && turns++ < 80) wheel(at, if (down) 1 else -1)
        assertTrue(there(), "the wheel never got there: ${texts()}")
    }

    fun key(key: Key) {
        onEdt {
            scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyUp))
        }
        frames()
    }

    // --- A finger -----------------------------------------------------------------------------------------------------

    fun finger(type: PointerEventType, at: Offset) = scene.sendFinger(type, at, time)

    private fun lift(at: Offset) { time += 40L; finger(PointerEventType.Release, at) }

    fun tap(at: Offset) { time += 1_000L; finger(PointerEventType.Press, at); frames(2); lift(at); frames() }

    fun doubleTap(at: Offset) {
        time += 1_000L
        finger(PointerEventType.Press, at); frames(2); lift(at); frames(4)
        finger(PointerEventType.Press, at); frames(2); lift(at); frames()
    }

    /** Held still until the platform's long-press, then lifted. */
    fun hold(at: Offset) { time += 1_000L; finger(PointerEventType.Press, at); repeat(50) { frames(1); Thread.sleep(12) }; lift(at); frames() }

    fun swipe(from: Offset, by: Float) {
        time += 1_000L
        finger(PointerEventType.Press, from)
        for (moved in swipeSteps(by, 24)) { time += 16L; finger(PointerEventType.Move, from + Offset(0f, moved)); frames(1) }
        // Held a moment before the lift, so that it throws nothing.
        repeat(8) { time += 16L; finger(PointerEventType.Move, from + Offset(0f, by)); frames(1) }
        lift(from + Offset(0f, by))
        frames()
    }

    fun close() = onEdt { scene.close() }

    companion object {
        const val WIDTH = 900
        const val HEIGHT = 560
        /** Between the results and the two sections on their right. */
        const val LINE = 460f
        private val ARROWS = setOf("▸", "▾")
    }
}

private val sounds = listOf(AudioElement("audio-1", "Rain"), AudioElement("audio-2", "Sea"))
internal val bells = (10..39).map { ChronoEntry(id = "c$it", label = "Bell $it") }
/** "Bell 25" holds four others. */
private val held = (30..33).map { ElementLink(ElementTree.linkId("Chrono/c25", "Chrono/c$it"), "Chrono/c25", "Chrono/c$it") }
private val account = SchedulerState.empty().copy(chronos = bells, audios = sounds, elementLinks = held)
internal val searchesBells = SearchDomain.Config(kinds = setOf(Kind.Chrono))

internal fun shown(config: SearchDomain.Config, splits: SearchSplits = SearchSplits(), test: ShortWindow.() -> Unit) {
    val window = ShortWindow(account, config, splits)
    try {
        window.listed()
        window.test()
    } finally {
        window.close()
    }
}

/** In the middle of the actions' list, of the results' one. */
internal val OVER_ACTIONS = Offset(700f, 190f)
private val OVER_RESULTS = Offset(250f, 260f)
internal const val ACTIONS = true
private const val LINE_HEIGHT = 34f

/** (Two pixels apart are a row's text and its copy's over the list.) */
internal fun assertStill(before: Float, after: Float, what: String) = assertTrue(abs(before - after) <= 2.5f, "$what: it was at $before, it is at $after")

/**
 * Anomaly 2027-01-02, on a phone's screen: the actions scrolled, one opened, and the list went back to the row touched
 * before, or to its top, with what was opened out of view. **A list scrolls to its selected row when the selection MOVES**
 * (`docs/invariants/task-tree.md`) — never because rows opened, closed or arrived around it.
 */
class ListHoldsStillTest {

    private fun actionsOfRain(test: ShortWindow.() -> Unit) = shown(searchesBells.copy(added = listOf("Audio/audio-1"))) {
        click(arrow("Audio: Rain", ACTIONS))
        test()
    }

    @Test
    fun an_action_opened_after_a_scroll_stays_under_the_pointer() = actionsOfRain {
        wheelUntil(OVER_ACTIONS) { row("Copy, create & delete", ACTIONS) != null }
        val before = top("In the playlists", ACTIONS)
        click(arrow("In the playlists", ACTIONS))
        assertStill(before, top("In the playlists", ACTIONS), "opened")
        assertNotNull(row("No playlist yet.", ACTIONS), "what it holds is shown: ${texts()}")
        click(arrow("In the playlists", ACTIONS))
        assertStill(before, top("In the playlists", ACTIONS), "closed again")
    }

    @Test
    fun it_does_with_a_row_selected_out_of_view() = actionsOfRain {
        click(assertNotNull(row("Open or remove from the list", ACTIONS)).center)
        assertEquals(1, selected(ACTIONS).size, "a row is selected")
        wheelUntil(OVER_ACTIONS) { row("Copy, create & delete", ACTIONS) != null }
        val before = top("In the playlists", ACTIONS)
        click(arrow("In the playlists", ACTIONS))
        assertStill(before, top("In the playlists", ACTIONS), "opened")
    }

    @Test
    fun an_action_closed_by_its_title_kept_in_view_stays_in_view() = actionsOfRain {
        click(arrow("From YouTube", ACTIONS))
        // Scrolled until its own title is the one pinned over its fields.
        wheelUntil(OVER_ACTIONS) { row("Audio: Rain", ACTIONS) == null }
        val pinned = top("From YouTube", ACTIONS)
        click(arrow("From YouTube", ACTIONS))
        // What it hangs from is kept over the list now, where it was: it stands right under, not behind.
        assertStill(pinned, top("Audio: Rain", ACTIONS), "the title of its group")
        assertStill(pinned + LINE_HEIGHT, top("From YouTube", ACTIONS), "closed by its title")
        assertStill(pinned + 2 * LINE_HEIGHT, top("Start and end", ACTIONS), "the next one right under it")
    }

    /** ↓ past the bottom left the selected row out of view near the end of the list; ↑ hid it behind the title kept at the top. */
    @Test
    fun every_row_the_keys_reach_is_seen() = actionsOfRain {
        click(assertNotNull(row("Title", ACTIONS)).center)
        for (down in listOf(true, false)) repeat(8) {
            key(if (down) Key.DirectionDown else Key.DirectionUp)
            val name = selected(ACTIONS).singleOrNull()
            val at = assertNotNull(selectedAt(ACTIONS), "${if (down) "↓" else "↑"} ${it + 1}: the selected row is out of view")
            val title = assertNotNull(row("Audio: Rain", ACTIONS))
            assertTrue(name == "Audio: Rain" || at.top >= title.bottom, "\"$name\" at $at is behind the title at $title")
        }
    }

    @Test
    fun a_row_open_on_others_is_still_under_its_click_wherever_they_end() = shown(searchesBells) {
        wheelUntil(OVER_RESULTS) { (row("Bell 25")?.top ?: Float.MAX_VALUE) < ShortWindow.HEIGHT - 2 * LINE_HEIGHT }
        val before = top("Bell 25")
        click(arrow("Bell 25"))
        assertStill(before, top("Bell 25"), "opened")
        // Its last children stand past the bottom.
        click(assertNotNull(row("Bell 25")).center)
        assertEquals(listOf("Bell 25"), selected())
        assertStill(before, top("Bell 25"), "clicked")
    }

    @Test
    fun a_row_taken_off_by_its_cross_leaves_the_others_where_they_are() = shown(searchesBells.copy(dropButtons = true)) {
        wheelUntil(OVER_RESULTS) { row("Bell 12") == null }
        val above = bells.map { it.label }.first { row(it) != null && top(it) > 180f }
        val before = top(above)
        click(cross("Bell 18"))
        assertEquals(setOf("Chrono/c18"), config.filters.excludedElements)
        assertEquals(null, row("Bell 18"))
        assertStill(before, top(above), "one below taken off")
    }

    @Test
    fun rows_arriving_or_leaving_move_nothing_that_is_shown() = shown(searchesBells) {
        wheelUntil(OVER_RESULTS) { row("Bell 12") == null }
        val seen = bells.map { it.label }.first { row(it) != null && top(it) > 180f }
        val before = top(seen)
        change { state = state.copy(chronos = listOf(ChronoEntry(id = "new", label = "Bell 05")) + state.chronos) }
        assertStill(before, top(seen), "one arrived above")
        change { state = state.copy(chronos = state.chronos.drop(3)) }
        assertStill(before, top(seen), "three left")
    }

    @Test
    fun a_row_clicked_at_the_edge_is_shown_whole_and_nothing_else_moves_it() = shown(searchesBells) {
        // Scrolled until its last row in view is cut by its bottom, above the window's own edge.
        fun last() = bells.last { row(it.label) != null }.label
        wheelUntil(OVER_RESULTS) { top(last()) in ShortWindow.HEIGHT - 24f..ShortWindow.HEIGHT - 12f }
        val cut = last()
        val before = assertNotNull(row(cut))
        click(Offset(before.left + 4f, before.top + 2f))
        assertEquals(listOf(cut), selected())
        val after = assertNotNull(row(cut))
        assertTrue(after.bottom <= ShortWindow.HEIGHT && after.top < before.top, "shown whole: $before -> $after")
        // A row whole in view is clicked where it is, and stays there.
        val middle = bells.mapNotNull { b -> row(b.label)?.let { b.label to it } }[4]
        click(middle.second.center)
        assertEquals(listOf(middle.first), selected())
        assertEquals(middle.second, row(middle.first))
    }

    @Test
    fun the_selection_moved_by_the_keys_is_brought_into_view() = shown(searchesBells) {
        click(assertNotNull(row("Bell 10")).center)
        repeat(14) { key(Key.DirectionDown) }
        assertEquals(listOf("Bell 24"), selected())
        val down = assertNotNull(row("Bell 24"))
        assertTrue(down.bottom <= ShortWindow.HEIGHT, "the row the keys reached is in view: $down")
        // Scrolled away by hand, the next step of the keys comes back to it.
        wheelUntil(OVER_RESULTS, down = false) { row("Bell 24") == null }
        key(Key.DirectionDown)
        assertEquals(listOf("Bell 25"), selected())
        assertNotNull(row("Bell 25"), "the keys bring the selection back into view")
    }

    @Test
    fun another_element_s_actions_start_at_their_top() = actionsOfRain {
        wheelUntil(OVER_ACTIONS) { row("Open or remove from the list", ACTIONS) == null }
        change { config = config.copy(added = listOf("Chrono/c10")) }
        val title = assertNotNull(row("Chrono: Bell 10", ACTIONS), "its actions: ${texts()}")
        assertTrue(title.top < 130f, "from their top: $title")
    }

    @Test
    fun a_new_order_starts_at_its_first_row() = shown(searchesBells) {
        wheelUntil(OVER_RESULTS) { row("Bell 12") == null }
        change { config = config.copy(sorts = listOf(SearchDomain.SortMethod(null, SearchDomain.SortKey.Name, descending = true))) }
        assertNotNull(row("Bell 39"), "a new question is answered from its top: ${texts()}")
    }

    @Test
    fun what_was_typed_deleted_the_list_is_back_where_it_was() = shown(searchesBells) {
        wheelUntil(OVER_RESULTS) { row("Bell 12") == null }
        val seen = bells.map { it.label }.first { row(it) != null && top(it) > 180f }
        val before = top(seen)
        type("Bell 3")
        assertNotNull(row("Bell 30"), "the list found is shown from its top: ${texts()}")
        type("")
        assertStill(before, top(seen), "the bar emptied")
    }

    @Test
    fun a_window_opens_scrolled_where_it_was_left() {
        var left: SearchSplits? = null
        var seen = ""
        var at = 0f
        shown(searchesBells) {
            wheelUntil(OVER_RESULTS) { row("Bell 12") == null }
            seen = bells.map { it.label }.first { row(it) != null && top(it) > 180f }
            at = top(seen)
            left = lastKept()
        }
        shown(searchesBells, splits = assertNotNull(left)) { assertStill(at, top(seen), "opened again") }
    }
}
