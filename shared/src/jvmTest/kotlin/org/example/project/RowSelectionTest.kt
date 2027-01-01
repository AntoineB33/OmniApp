package org.example.project

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.ChronoEntry
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.AddedActionHandlers
import org.example.project.ui.EMBEDDED_SEARCH_SPLITS
import org.example.project.ui.FieldSearchPopupHost
import org.example.project.ui.FieldSearchPopupLayer
import org.example.project.ui.SearchOptions
import org.example.project.ui.SearchRowOpeners
import org.example.project.ui.SearchSplits
import org.example.project.ui.SearchWindow
import org.example.project.ui.SectionSelections
import org.example.project.ui.TransparentRow
import org.example.project.ui.WindowInstance
import org.example.project.ui.raiseOnPress
import org.example.project.ui.transientMenuDismissRoot

/**
 * docs/general/window_row.md, clicked through on the Search window as drawn:
 *
 * - § *Row selection*: *"A row stops being selected if the user: clicks on the same section but not in a row, \[or\] left-clicks on
 *   another row in the same section."* — and for nothing else;
 * - § *Added elements list section*: *"When a row in the search result section of the window W gets selected, it gets added in the added
 *   elements list section of W, in "transparent" mode if it was not already added manually (e.g. via the right-click menu
 *   option "add")."*
 *
 * It took the place of `OneSelectionInSearchWindowTest`, which held the rule these words changed: one selection for the
 * whole window, taken by its last section clicked, or by a pop-up.
 */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class RowSelectionTest {

    private enum class Part { Results, Actions, Added }

    private val openers = SearchRowOpeners(onOpenTaskEdit = {}, onOpenCategory = {}, onOpenPeriodKind = {}, onEditAlarmOrTimer = {}, onEditReminder = {})
    private val handlers =
        AddedActionHandlers(
            onStartNow = {}, onEdit = {}, onGoToTaskTree = {}, onDeepCopyCell = {}, onOpenResilienceSearch = {},
            onOpenKindSearch = {}, timerRun = { _, _ -> }, reminderEditor = {}, onCreate = {},
            onDuplicate = { _, _ -> emptyList() }, onPlaceOnCalendar = {},
        )

    private val chronos = listOf("Clock", "Bell", "Drum", "Flute").map { ChronoEntry(id = it.lowercase(), label = it) }
    private val timed = SearchDomain.Config(kinds = setOf(Kind.Chrono))

    /** One Search window of the app: its id is "Search" and [suffix], its place [bounds]. */
    private class Frame(config: SearchDomain.Config, val bounds: Rect = Rect(0f, 0f, 1400f, 900f), val suffix: String = "", splits: SearchSplits = SearchSplits()) {
        var config by mutableStateOf(config)
        var splits by mutableStateOf(splits)
        /** Whether its page is the one shown. */
        var drawn by mutableStateOf(true)
        val id get() = "Search$suffix"
    }

    /** The windows [frames] over [start], under the app's own hosts of menus, fields and windows; [extra] drawn over them. */
    private inner class Drawn(start: SchedulerState, private vararg val frames: Frame, private val extra: @Composable (SchedulerState, (SchedulerIntent) -> Unit) -> Unit = { _, _ -> }) {
        var state by mutableStateOf(start)
        val selections = SectionSelections()
        private val fields = FieldSearchPopupHost()
        private val menus = org.example.project.ui.TransientMenuHost()
        private val windows = org.example.project.ui.WindowFrameHost()
        private val onIntent = { intent: SchedulerIntent -> state = SchedulerReducer.reduce(state, intent) }
        private val scene = onEdt { ImageComposeScene(1400, 900, density = Density(1f)) { Content() } }
        private var time = 0L

        @Composable
        private fun Content() {
            val embedded: @Composable (org.example.project.ui.EmbeddedSearchRequest, Modifier) -> Unit = { request, modifier ->
                SearchWindow(
                    state = state, openers = openers, onStartTaskNow = {}, onGoToTaskTree = { _, _ -> }, onDeepCopyCell = {},
                    actionHandlers = handlers, onIntent = onIntent, onDismiss = {}, config = request.config,
                    onConfigChange = request.onConfigChange, splits = EMBEDDED_SEARCH_SPLITS, embedded = true, onDrop = request.onDrop,
                    canDrop = request.canDrop, picker = request.picker, barOutside = request.barOutside, modifier = modifier,
                )
            }
            CompositionLocalProvider(
                org.example.project.ui.LocalFieldSearchPopupHost provides fields,
                org.example.project.ui.LocalTransientMenuHost provides menus,
                org.example.project.ui.LocalWindowFrameHost provides windows,
                org.example.project.ui.LocalSectionSelections provides selections,
            ) {
                Box(Modifier.fillMaxSize().transientMenuDismissRoot(menus).raiseOnPress { windows.blur() }) {
                    for (frame in frames) key(frame.id) {
                        val inside = remember {
                            org.example.project.ui.ArrowSearches(read = { frame.config.inside }, write = { _, inside -> frame.config = frame.config.copy(inside = inside) })
                        }
                        if (frame.drawn) CompositionLocalProvider(
                            org.example.project.ui.LocalEmbeddedSearch provides embedded,
                            org.example.project.ui.LocalArrowSearches provides inside,
                            org.example.project.ui.LocalArrowOwner provides frame.id,
                            org.example.project.ui.LocalArrowRoot provides frame.id,
                            org.example.project.ui.LocalWindowInstance provides WindowInstance(frame.suffix, null, null),
                        ) {
                            SearchWindow(
                                state = state, openers = openers, onStartTaskNow = {}, onGoToTaskTree = { _, _ -> }, onDeepCopyCell = {},
                                actionHandlers = handlers, onIntent = onIntent, onDismiss = {}, config = frame.config,
                                onConfigChange = { frame.config = it }, splits = frame.splits, onSplitsChange = { frame.splits = it },
                                initialOffset = frame.bounds.topLeft, initialSize = frame.bounds.size,
                            )
                        }
                    }
                    extra(state, onIntent)
                    FieldSearchPopupLayer(fields)
                }
            }
        }

        // --- What is drawn -------------------------------------------------------------------------------------------

        fun settle(frames: Int = 8) = repeat(frames) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }

        /** The results are searched off the UI thread: frames until they are in. */
        fun listed() = repeat(20) { settle(1); Thread.sleep(15) }

        /** Something of the test's own changed. */
        fun change(what: () -> Unit) { onEdt { what(); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }; listed() }

        /** The nodes drawn in the windows, not in a pop-up over them. */
        fun nodes(): List<SemanticsNode> = onEdt { scene.semanticsOwners.first().getAllSemanticsNodes(mergingEnabled = false) }
        fun popupNodes(): List<SemanticsNode> = onEdt { scene.semanticsOwners.drop(1).flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
        fun popups(): Int = onEdt { scene.semanticsOwners.size - 1 }
        fun textOf(n: SemanticsNode): String? = n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
        fun texts(): List<String> = nodes().mapNotNull(::textOf)

        /** The section [part] of [frame], its head included. */
        fun area(frame: Frame, part: Part): Rect {
            val b = frame.bounds
            val within = nodes().filter { b.contains(it.boundsInWindow.center) }
            fun head(text: String) = within.firstOrNull { textOf(it)?.startsWith(text) == true }?.boundsInWindow
            val actions = head("Actions on the added elements")
            val added = head("Added elements")
            val line = actions?.left ?: added?.left ?: b.right
            return when (part) {
                Part.Results -> Rect(b.left, b.top + 30f, line - 40f, b.bottom)
                Part.Actions -> Rect(line - 30f, assertNotNull(actions, "no actions section: ${texts()}").top - 4f, b.right, (added?.top ?: b.bottom) - 16f)
                Part.Added -> Rect(line - 30f, assertNotNull(added, "no added elements section: ${texts()}").top - 6f, b.right, b.bottom)
            }
        }

        private fun inside(frame: Frame, part: Part): List<SemanticsNode> = area(frame, part).let { area -> nodes().filter { area.contains(it.boundsInWindow.center) } }

        /** The rows drawn with [mark] in a section, by their names (the texts of the names used here they hold). */
        private fun marked(frame: Frame, part: Part, mark: androidx.compose.ui.semantics.SemanticsPropertyKey<Boolean>): List<String> {
            val all = inside(frame, part)
            val names = all.mapNotNull { n -> textOf(n)?.takeIf { t -> NAMES.any { it in t } }?.let { it to n.boundsInWindow.center } }
            return all.filter { it.config.getOrNull(mark) == true }.map { row -> names.firstOrNull { row.boundsInWindow.contains(it.second) }?.first ?: "(unnamed)" }
        }

        fun selected(part: Part = Part.Results, frame: Frame = frames[0]): List<String> = marked(frame, part, SemanticsProperties.Selected)
        fun transparent(part: Part = Part.Added, frame: Frame = frames[0]): List<String> = marked(frame, part, TransparentRow)
        fun rows(part: Part, frame: Frame = frames[0]): List<String> = inside(frame, part).mapNotNull(::textOf).filter { t -> NAMES.any { it in t } }

        fun at(name: String, part: Part = Part.Results, frame: Frame = frames[0]): Offset =
            assertNotNull(inside(frame, part).firstOrNull { textOf(it)?.let { t -> t == name || (part == Part.Actions && name in t) } == true }, "no \"$name\" in $part: ${texts()}").boundsInWindow.center

        /** In the section, under its last row. */
        fun blank(part: Part = Part.Results, frame: Frame = frames[0]): Offset = area(frame, part).let { Offset(it.center.x, it.bottom - 14f) }

        /** The window's own title bar. */
        fun header(frame: Frame = frames[0]): Offset = Offset(frame.bounds.left + 300f, frame.bounds.top + 14f)

        // --- What the user does ---------------------------------------------------------------------------------------

        fun click(at: Offset, secondary: Boolean = false, ctrl: Boolean = false, wait: Long = 1_000L, settle: Int = 8) {
            press(at, at, secondary, ctrl, wait)
            settle(settle)
        }

        private fun press(from: Offset, to: Offset, secondary: Boolean = false, ctrl: Boolean = false, wait: Long = 1_000L) = onEdt {
            val button = if (secondary) PointerButton.Secondary else PointerButton.Primary
            val held = PointerButtons(isPrimaryPressed = !secondary, isSecondaryPressed = secondary)
            val keys = PointerKeyboardModifiers(isCtrlPressed = ctrl)
            time += wait
            scene.sendPointerEvent(PointerEventType.Move, from, timeMillis = time, keyboardModifiers = keys)
            scene.sendPointerEvent(PointerEventType.Press, from, timeMillis = time, buttons = held, button = button, keyboardModifiers = keys)
            for (step in 1..4) if (from != to) {
                time += 16
                scene.sendPointerEvent(PointerEventType.Move, from + (to - from) * (step / 4f), timeMillis = time, buttons = held, keyboardModifiers = keys)
            }
            time += 30
            scene.sendPointerEvent(PointerEventType.Release, to, timeMillis = time, button = button, keyboardModifiers = keys)
        }

        fun drag(from: Offset, to: Offset) { press(from, to); settle() }

        fun key(key: Key) {
            onEdt {
                scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyDown))
                scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyUp))
            }
            settle()
        }

        /** The entry [name] of the menu open, scrolled to where its list is shorter than its entries. */
        fun choose(name: String) {
            // Whole: what shows of it at the pop-up's edge is under the edge, which resizes it.
            fun entry() = popupNodes().firstOrNull { textOf(it) == name && it.boundsInWindow.height >= it.size.height }
            for (turn in 1..20) {
                if (entry() != null) break
                // Its middle: a pop-up's edges resize it.
                val over = popupNodes().last { it.config.getOrNull(org.example.project.ui.GeneralMdMarks.SearchWindow) != null }.boundsInWindow.center
                onEdt { time += 50L; scene.sendPointerEvent(PointerEventType.Scroll, over, scrollDelta = Offset(0f, 1f), timeMillis = time) }
                settle(4)
            }
            click(assertNotNull(entry(), "no \"$name\" in the menu: ${popupNodes().mapNotNull(::textOf)}").boundsInWindow.center)
        }

        fun close() = onEdt { scene.close() }
    }

    private fun drawn(start: SchedulerState, vararg frames: Frame, extra: @Composable (SchedulerState, (SchedulerIntent) -> Unit) -> Unit = { _, _ -> }, test: Drawn.() -> Unit) {
        val app = Drawn(start, *frames, extra = extra)
        try {
            app.listed()
            app.test()
        } finally {
            app.close()
        }
    }

    private val account = SchedulerState.empty().copy(chronos = chronos)

    // --- § Row selection -------------------------------------------------------------------------------------------------

    @Test
    fun a_window_opens_with_no_row_selected() = drawn(account, Frame(timed)) {
        assertEquals(listOf("Clock", "Bell", "Drum", "Flute").toSet(), rows(Part.Results).toSet())
        assertEquals(emptyList(), selected())
        assertEquals(emptyList(), rows(Part.Added), "none selected, none added: ${texts()}")
    }

    @Test
    fun a_click_in_another_section_deselects_nothing_and_each_section_has_its_own() = drawn(account, Frame(timed.copy(added = listOf("Chrono/clock")))) {
        click(at("Bell"))
        assertEquals(listOf("Bell"), selected())
        // A row of the actions, then of the added elements: each section shows its own.
        click(at("Clock", Part.Actions))
        assertEquals(1, selected(Part.Actions).size, "the action row: ${texts()}")
        assertEquals(listOf("Bell"), selected(), "the result row still is")
        click(at("Clock", Part.Added))
        assertEquals(listOf("Clock"), selected(Part.Added))
        assertEquals(1, selected(Part.Actions).size)
        assertEquals(listOf("Bell"), selected())
        // The blank of each ends its own alone.
        click(blank(Part.Added))
        assertEquals(emptyList(), selected(Part.Added))
        assertEquals(1, selected(Part.Actions).size)
        assertEquals(listOf("Bell"), selected())
        click(blank(Part.Results))
        assertEquals(emptyList(), selected())
        assertEquals(1, selected(Part.Actions).size, "the action row is another section's")
        click(blank(Part.Actions))
        assertEquals(emptyList(), selected(Part.Actions))
    }

    @Test
    fun what_is_in_the_section_but_in_no_row_ends_the_selection_with_either_button() = drawn(account, Frame(timed)) {
        val head = nodes().first { textOf(it)?.startsWith("Search  ") == true }.boundsInWindow
        for (secondary in listOf(false, true)) for ((where, what) in listOf(blank() to "the blank under the rows", Offset(head.right + 60f, head.center.y) to "beside the section's title")) {
            click(at("Bell"))
            assertEquals(listOf("Bell"), selected())
            click(where, secondary = secondary)
            assertEquals(emptyList(), selected(), "$what, ${if (secondary) "right" else "left"}-clicked")
            assertEquals(emptyList(), rows(Part.Added), "and it leaves the added elements")
            // The background's menu, where one opened, closes.
            click(header())
            assertEquals(0, popups())
        }
    }

    @Test
    fun a_left_click_on_another_row_takes_the_selection_and_a_right_click_does_not() = drawn(account, Frame(timed)) {
        click(at("Bell"))
        click(at("Drum"), secondary = true)
        assertEquals(1, popups(), "the row's menu")
        assertEquals(listOf("Bell"), selected(), "a right-click on another row deselects nothing, and selects nothing")
        // The menu acts on the row it was opened on.
        choose("add")
        assertEquals(listOf("Bell"), selected(), "nor does a click in a pop-up")
        assertEquals(setOf("Drum", "Bell"), rows(Part.Added).toSet())
        assertEquals(listOf("Bell"), transparent(), "added because it is selected; Drum by hand")
        click(header())
        assertEquals(0, popups())
        assertEquals(listOf("Bell"), selected(), "nor one on the window's header")
        click(at("Drum"))
        assertEquals(listOf("Drum"), selected())
        assertEquals(listOf("Drum"), rows(Part.Added), "Bell is selected no more: ${texts()}")
        assertEquals(emptyList(), transparent(), "Drum was added by hand")
    }

    @Test
    fun a_left_click_on_a_part_of_another_row_that_selects_nothing_still_ends_the_selection() = drawn(account, Frame(timed)) {
        click(at("Bell"))
        // Drum's expansion arrow: it opens the row, and is a click on another row than Bell's.
        val name = nodes().first { textOf(it) == "Drum" }.boundsInWindow
        val arrow = nodes().filter { n -> textOf(n) in ARROWS && n.boundsInWindow.center.y in name.top..name.bottom && n.boundsInWindow.right < name.left }
            .maxByOrNull { it.boundsInWindow.right }
        click(assertNotNull(arrow, "Drum's arrow").boundsInWindow.center)
        assertEquals(emptyList(), selected())
        // The search bar is a row too (*"a search bar row at the top"*).
        click(at("Bell"))
        assertEquals(listOf("Bell"), selected())
        click(nodes().first { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.SetText) != null }.boundsInWindow.center)
        assertEquals(emptyList(), selected())
    }

    @Test
    fun the_menu_of_a_selected_row_acts_on_every_selected_row() = drawn(account, Frame(timed)) {
        click(at("Bell"))
        click(at("Drum"), ctrl = true)
        assertEquals(setOf("Bell", "Drum"), selected().toSet(), "Ctrl+click adds to the selection")
        click(at("Bell"), secondary = true)
        assertEquals(setOf("Bell", "Drum"), selected().toSet())
        choose("add")
        assertEquals(setOf("Bell", "Drum"), rows(Part.Added).toSet())
        assertEquals(emptyList(), transparent())
        click(header())
        // The arrow of a selected row is a click on another row than the ones selected beside it.
        val name = nodes().first { textOf(it) == "Drum" }.boundsInWindow
        click(nodes().filter { n -> textOf(n) in ARROWS && n.boundsInWindow.center.y in name.top..name.bottom && n.boundsInWindow.right < name.left }.maxBy { it.boundsInWindow.right }.boundsInWindow.center)
        assertEquals(listOf("Drum"), selected())
    }

    @Test
    fun two_windows_have_a_selection_each() {
        val left = Frame(timed, Rect(0f, 0f, 690f, 900f), splits = SearchSplits(actionsRemoved = true))
        val right = Frame(timed, Rect(700f, 0f, 1390f, 900f), suffix = "#2", splits = SearchSplits(actionsRemoved = true))
        drawn(account, left, right) {
            click(at("Bell", frame = left))
            click(at("Drum", frame = right))
            assertEquals(listOf("Bell"), selected(frame = left), "a click in another window deselects nothing")
            assertEquals(listOf("Drum"), selected(frame = right))
            assertEquals(listOf("Bell"), transparent(frame = left))
            assertEquals(listOf("Drum"), transparent(frame = right))
            click(blank(frame = right))
            assertEquals(listOf("Bell"), selected(frame = left))
            assertEquals(emptyList(), selected(frame = right))
        }
    }

    @Test
    fun a_question_a_hidden_section_and_a_page_left_deselect_nothing() {
        val frame = Frame(timed)
        drawn(account, frame) {
            click(at("Bell"))
            change { frame.config = frame.config.copy(query = "l") }
            assertEquals(listOf("Bell"), selected(), "listed still: ${texts()}")
            change { frame.config = frame.config.copy(query = "Drum") }
            assertEquals(listOf("Drum"), rows(Part.Results))
            assertEquals(emptyList(), selected(), "it is not listed, and no other row is selected for it")
            change { frame.config = frame.config.copy(query = "") }
            assertEquals(listOf("Bell"), selected(), "listed again, it is selected as it was left")
            assertEquals(listOf("Bell"), transparent())
            // Its page left, and come back to.
            change { frame.drawn = false }
            assertEquals(emptyList(), texts())
            change { frame.drawn = true }
            assertEquals(listOf("Bell"), selected())
            // Closed: it forgets.
            change { frame.drawn = false; selections.keepOnly(emptySet()) }
            change { frame.drawn = true }
            assertEquals(emptyList(), selected())
        }
    }

    @Test
    fun a_section_folded_and_opened_again_is_as_it_was_left() = drawn(account, Frame(timed.copy(added = listOf("Chrono/clock", "Chrono/drum")))) {
        click(at("Drum", Part.Added))
        assertEquals(listOf("Drum"), selected(Part.Added))
        click(at("Bell"))
        fun fold(part: Part) = click(
            nodes().filter { textOf(it) in ARROWS }.minBy { n -> (n.boundsInWindow.center - area(frameOf(), part).topLeft).getDistance() }.boundsInWindow.center,
        )
        fold(Part.Added)
        assertEquals(emptyList(), rows(Part.Added), "folded: ${texts()}")
        assertEquals(listOf("Bell"), selected())
        fold(Part.Added)
        assertEquals(listOf("Bell"), selected())
        assertTrue("Drum" in rows(Part.Added))
        assertEquals(listOf("Bell"), transparent())
    }

    @Test
    fun a_drag_is_no_click() {
        val many = account.copy(chronos = chronos + List(60) { ChronoEntry(id = "n$it", label = "Number $it") })
        drawn(many, Frame(timed)) {
            click(at("Bell"))
            // The scroll bar, at the right edge of the list; then the list itself, dragged from its blank side.
            val results = area(frameOf(), Part.Results)
            drag(Offset(results.right + 1f, results.top + 90f), Offset(results.right + 1f, results.top + 220f))
            drag(Offset(results.right + 1f, results.top + 220f), Offset(results.right + 1f, results.top + 60f))
            assertEquals(listOf("Bell"), selected(), "the list scrolled: ${rows(Part.Results)}")
        }
    }

    // --- The cells of a tree drawn in a section are its rows too ------------------------------------------------------------

    private class Tree(val state: SchedulerState, val ai: String, val kid: CellId, val brother: CellId)

    private fun tree(): Tree {
        fun r(s: SchedulerState, i: SchedulerIntent) = SchedulerReducer.reduce(s, i)
        var s = SchedulerState.empty()
        val aiCell = s.lists[s.rootListId]!!.cellIds.last()
        s = r(s, SchedulerIntent.SetCellTitle(aiCell, "AI"))
        val ai = s.cells[aiCell]!!.taskId!!
        fun free(): CellId = s.lists[s.tasks[ai]!!.childListId!!]!!.cellIds.last()
        val kid = free(); s = r(s, SchedulerIntent.SetCellTitle(kid, "Kid"))
        val brother = free(); s = r(s, SchedulerIntent.SetCellTitle(brother, "Brother"))
        return Tree(s, ai.value, kid, brother)
    }

    @Test
    fun a_cell_selected_in_a_tree_is_the_sections_one_selection_and_ends_as_a_rows() {
        val t = tree()
        val frame = Frame(SearchDomain.Config(kinds = setOf(Kind.Task), query = "AI"), splits = SearchSplits(expandedResults = setOf(t.ai)))
        drawn(t.state, frame) {
            click(at("Kid"))
            assertEquals(t.kid, state.cellsOfTheSection.main)
            assertEquals(listOf("Kid"), transparent())
            // In another section, or a pop-up: still selected.
            click(blank(Part.Added))
            click(at("Brother"), secondary = true)
            assertEquals(t.kid, state.cellsOfTheSection.main, "a right-click on another cell selects nothing")
            // (past the menu that press opened, which stands at the right of it over the title bar)
            click(header() + Offset(300f, 0f))
            assertEquals(t.kid, state.cellsOfTheSection.main)
            // Another cell takes it, then a row of the list, then a cell again.
            click(at("Brother"))
            assertEquals(t.brother, state.cellsOfTheSection.main)
            click(at("AI"))
            assertNull(state.cellsOfTheSection.main, "the row 'AI' is the section's one selection")
            assertEquals(listOf("AI"), transparent())
            click(at("Kid"))
            assertEquals(listOf("Kid"), transparent())
            // In no row: none, and the keys act on nothing.
            click(blank())
            assertNull(state.cellsOfTheSection.main)
            assertEquals(emptyList(), rows(Part.Added))
            key(Key.Delete)
            assertEquals("Kid", state.cells[t.kid]?.taskId?.let { state.tasks[it]?.title })
            assertEquals("Brother", state.cells[t.brother]?.taskId?.let { state.tasks[it]?.title })
        }
    }

    /** A cell's plain click is read as one once no second click came: a click on the blank in between has the last word. */
    @Test
    fun a_click_on_the_blank_right_after_one_on_a_cell_ends_it() {
        val t = tree()
        val frame = Frame(SearchDomain.Config(kinds = setOf(Kind.Task), query = "AI"), splits = SearchSplits(expandedResults = setOf(t.ai)))
        drawn(t.state, frame) {
            click(at("Kid"), settle = 1)
            assertEquals(t.kid, state.cellsOfTheSection.main)
            click(blank(), wait = 40L, settle = 1)
            settle(60)
            Thread.sleep(400)
            settle(10)
            assertNull(state.cellsOfTheSection.main)
        }
    }

    @Test
    fun the_menu_of_a_cell_that_is_not_selected_acts_on_that_cell_alone() {
        val t = tree()
        val frame = Frame(SearchDomain.Config(kinds = setOf(Kind.Task), query = "AI"), splits = SearchSplits(expandedResults = setOf(t.ai)))
        drawn(t.state, frame) {
            click(at("Kid"))
            click(at("Brother"), secondary = true)
            choose("remove from this list (del)")
            assertEquals("Kid", state.cells[t.kid]?.taskId?.let { state.tasks[it]?.title }, "the selected cell is not the menu's")
            assertTrue("Brother" !in rows(Part.Results), "removed: ${texts()}")
            assertEquals(t.kid, state.cellsOfTheSection.main)
        }
    }

    // --- § Added elements list section, whatever the window ------------------------------------------------------------------

    @Test
    fun a_row_selected_leaves_transparent_mode_once_added_and_stays_added() = drawn(account, Frame(timed)) {
        click(at("Bell"))
        assertEquals(listOf("Bell"), transparent())
        assertTrue(transparent(Part.Actions).isNotEmpty(), "an action on such a row alone is drawn so too")
        click(at("Bell"), secondary = true)
        choose("add")
        assertEquals(listOf("Bell"), rows(Part.Added))
        assertEquals(emptyList(), transparent())
        click(header())
        click(blank())
        assertEquals(listOf("Bell"), rows(Part.Added), "added by hand: it stays")
    }

    @Test
    fun the_sections_of_a_menu_and_of_the_actions_section_add_their_selected_rows_too() {
        // A list of entries given by its caller, as a menu's or a drop-down's, its three sections shown.
        var picked = 0
        drawn(account, extra = { state, onIntent ->
            var config by remember { mutableStateOf(SearchDomain.OPTION_SEARCH) }
            SearchWindow(
                state = state, openers = openers, onStartTaskNow = {}, onGoToTaskTree = { _, _ -> }, onDeepCopyCell = {},
                actionHandlers = handlers, onIntent = onIntent, onDismiss = {}, config = config, onConfigChange = { config = it },
                splits = SearchSplits(sectionHeadsRemoved = false), embedded = true,
                options = SearchOptions(options = listOf("a" to "Bell", "b" to "Drum"), checked = null, onClick = { picked++ }),
            )
        }) {
            val whole = Frame(timed)
            click(at("Drum", frame = whole))
            assertEquals(1, picked)
            assertEquals(listOf("Drum"), selected(frame = whole))
            assertEquals(listOf("Drum"), transparent(frame = whole), "in the menu's own added elements: ${texts()}")
        }
    }

    /** *"making it three sections: the search result section […], the action section, and the added elements list section"* — of every window: the actions section's own too. */
    @Test
    fun the_actions_section_adds_its_selected_row_to_its_own_added_elements() {
        val config = timed.copy(added = listOf("Chrono/clock"), actionsExpanded = true)
        val alone = SearchSplits(searchRemoved = true, addedRemoved = true)
        fun Drawn.actions(id: String? = null) = nodes().filter { n -> n.config.getOrNull(org.example.project.ui.RowIdKey)?.let { if (id == null) it.startsWith("Action/") else it == id } == true }
        var ids = emptyList<String>()
        drawn(account, Frame(config, splits = alone)) { ids = actions().map { it.config[org.example.project.ui.RowIdKey] } }
        assertTrue(ids.size > 3, "the actions on a chrono: $ids")
        // A row of it added there by hand: its own two sections show.
        val own = org.example.project.ui.ACTIONS_SECTION_OWN.copy(added = listOf(ids[1]))
        drawn(account, Frame(config.copy(inside = mapOf("/actions" to own.encode())), splits = alone)) {
            val listed = actions(ids[2]).also { assertEquals(1, it.size, "listed, not added: ${texts()}") }.single()
            click(Offset(listed.boundsInWindow.left + 120f, listed.boundsInWindow.center.y))
            assertTrue(actions(ids[2]).any { it.config.getOrNull(SemanticsProperties.Selected) == true })
            // Its own added elements: the row added by hand, then the selected one, faint.
            val head = nodes().single { textOf(it)?.startsWith("Added elements") == true }.boundsInWindow
            fun added(id: String) = actions(id).filter { it.boundsInWindow.top > head.top && it.boundsInWindow.right > head.left }.map { it.boundsInWindow.center }
            assertTrue(added(ids[1]).isNotEmpty() && added(ids[2]).isNotEmpty(), "${texts()}")
            val faint = nodes().filter { it.config.getOrNull(TransparentRow) == true }.map { it.boundsInWindow }
            assertTrue(added(ids[2]).all { at -> faint.any { at in it } }, "the selected one")
            assertTrue(added(ids[1]).none { at -> faint.any { at in it } }, "not the one added by hand")
        }
    }

    /** § *Added elements list section*, of a "New …" row too: it names no exception; the row a window starts at is still none the user selected. */
    @Test
    fun a_selected_creation_row_is_shown_added_and_faint() = drawn(account, Frame(timed)) {
        assertEquals(emptyList(), rows(Part.Added))
        fun creations(part: Part) = area(frameOf(), part).let { a -> nodes().filter { a.contains(it.boundsInWindow.center) && textOf(it)?.startsWith("New ") == true } }
        assertEquals(0, creations(Part.Added).size, "not selected yet")
        click(creations(Part.Results).first().boundsInWindow.center)
        val added = creations(Part.Added)
        assertTrue(added.isNotEmpty(), "shown added: ${texts()}")
        val faint = nodes().filter { it.config.getOrNull(TransparentRow) == true }.map { it.boundsInWindow }
        assertTrue(added.any { row -> faint.any { row.boundsInWindow.center in it } })
    }

    /** docs/general/window_row.md § *Elements*: *"The action section of the element can be customized directly from it"*. */
    @Test
    fun an_action_row_is_hidden_moved_and_shown_again_by_its_own_menu() =
        drawn(account, Frame(timed.copy(added = listOf("Chrono/clock"), actionsExpanded = true), splits = SearchSplits(topRight = 0.9f))) {
            val rows = org.example.project.scheduler.domain.ElementActionRows
            val hide = org.example.project.scheduler.domain.ContextDomain
            val name = SearchDomain.AddedAction.OpenEach.label
            click(at(name, Part.Actions), secondary = true)
            choose(hide.HIDE_ROW_ENTRY)
            assertEquals(listOf(SearchDomain.AddedAction.OpenEach), rows.hidden(state.contextDefaults, listOf("Chrono/clock")))
            assertTrue(texts().none { it == name }, "still drawn: ${texts()}")
            // From any other row of the element: every hidden one back.
            click(at("Clock", Part.Actions), secondary = true)
            assertTrue(popupNodes().mapNotNull(::textOf).any { it == hide.SHOW_ROWS_ENTRY }, "${popupNodes().mapNotNull(::textOf)}")
            choose(hide.SHOW_ROWS_ENTRY)
            settle(40)
            choose("every hidden row")
            assertEquals(emptyList(), rows.hidden(state.contextDefaults, listOf("Chrono/clock")))
            assertTrue(texts().any { it == name }, "not back: ${texts()}")
        }

    private fun Drawn.frameOf(): Frame = Frame(timed)

    private companion object {
        val NAMES = listOf("Clock", "Bell", "Drum", "Flute", "AI", "Kid", "Brother", "Number")
        val ARROWS = listOf("▸", "▾", "▶", "▼", "›", "⌄")
    }
}
