package org.example.project

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.domain.PresenceEvolution
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TimerEntry
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.AddedActionHandlers
import org.example.project.ui.BACK_TO_DEFAULT_LABEL
import org.example.project.ui.DEFAULT_VALUE_LABEL
import org.example.project.ui.MAKE_DEFAULT_LABEL
import org.example.project.ui.AlarmWindow
import org.example.project.ui.AlarmWindowSubject
import org.example.project.ui.ArrowSearches
import org.example.project.ui.FieldSearchPopupHost
import org.example.project.ui.LocalArrowOwner
import org.example.project.ui.LocalArrowRoot
import org.example.project.ui.LocalArrowSearches
import org.example.project.ui.LocalEmbeddedSearch
import org.example.project.ui.LocalFieldSearchPopupHost
import org.example.project.ui.RunButtonWithB
import org.example.project.ui.NudgeMenu
import org.example.project.ui.LocalSelectorContext
import org.example.project.ui.RunButton
import org.example.project.ui.RunPart
import org.example.project.ui.SearchRowOpeners
import org.example.project.ui.SearchSplits
import org.example.project.ui.SearchWindow
import org.example.project.ui.SelectorContext

/**
 * User rule 2026-12-10, drawn and pressed: B of an action row that does something shows its "elements" row under it; B of a
 * menu's step shows it under the step, which then acts on the selector's elements; the countdown row's two Bs open pop-ups —
 * the start button's its pairs (two values), the reset button's its "elements" row and the "Reset" row.
 */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ElementSelectorSceneTest {

    /** A scene, pressed by text: [click] a text's middle, [rightClick] a node, [texts] what is drawn. */
    private class Scene(val scene: ImageComposeScene) {
        var time = 0L
        fun frames() = repeat(8) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
        fun nodes(): List<SemanticsNode> = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
        /** What a node is: its text, or a point's name (user 2026-12-12: a B is a point, its words its name). */
        fun named(n: SemanticsNode): List<String> =
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        fun texts(): List<String> = nodes().flatMap { n ->
            named(n) + listOfNotNull(n.config.getOrNull(SemanticsProperties.EditableText)?.text)
        }
        fun node(text: String, last: Boolean = false): SemanticsNode {
            val found = nodes().filter { n -> text in named(n) }
            check(found.isNotEmpty()) { "no \"$text\" in ${texts()}" }
            return if (last) found.last() else found.first()
        }
        fun press(at: Offset, secondary: Boolean = false) {
            onEdt {
                scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = ++time)
                scene.sendPointerEvent(
                    PointerEventType.Press, at, timeMillis = ++time,
                    buttons = PointerButtons(isPrimaryPressed = !secondary, isSecondaryPressed = secondary),
                    button = if (secondary) PointerButton.Secondary else PointerButton.Primary,
                )
                scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = ++time, buttons = PointerButtons(), button = if (secondary) PointerButton.Secondary else PointerButton.Primary)
            }
            frames()
        }
        fun click(text: String, last: Boolean = false) = press(node(text, last).boundsInWindow.center)
    }

    private fun <T> inScene(width: Int, height: Int, content: @Composable () -> Unit, test: Scene.() -> T): T {
        val scene = onEdt { ImageComposeScene(width, height, density = Density(1f)) { MaterialTheme { content() } } }
        return try {
            Scene(scene).apply { frames() }.test()
        } finally {
            onEdt { scene.close() }
        }
    }

    @Test
    fun b_of_a_countdown_step_shows_its_selector_and_the_step_acts_on_its_elements() {
        val timer = TimerEntry(id = "t", label = "tea", durationSeconds = 600)
        val state = SchedulerState.empty().let { it.copy(timers = listOf(timer), tasks = it.tasks + (TaskId("a") to Task(TaskId("a"), "Garden"))) }
        val written = mutableListOf<SchedulerIntent>()
        val nudgedByOwnField = mutableListOf<Long>()
        val popups = FieldSearchPopupHost()
        inScene(900, 900, {
            CompositionLocalProvider(
                LocalSelectorContext provides SelectorContext(state, { written += it }, { 1_000_000L }),
                LocalFieldSearchPopupHost provides popups,
                LocalEmbeddedSearch provides { _, _ -> },
            ) {
                AlarmWindow(
                    alarms = emptyList(), onChange = { _, _ -> },
                    timers = listOf(timer), onTimersChange = { _, _ -> },
                    onStartTimer = {}, onPauseTimer = {}, onResetTimer = {},
                    onSetTimerCountdownField = { _, _, _, _ -> }, onNudgeTimerRemaining = { _, d -> nudgedByOwnField += d },
                    nowMillis = { 1_000_000L }, onDismiss = {}, onUndo = {}, onRedo = {},
                    embeddedSubjects = setOf(AlarmWindowSubject("t", AlarmWindowSubject.Kind.Timer)),
                    embeddedRunOnly = true,
                    embeddedPart = RunPart.Countdown,
                )
            }
        }) {
            val minutes = nodes().first { it.config.getOrNull(SemanticsProperties.EditableText)?.text == "10" }
            press(minutes.boundsInWindow.center, secondary = true)
            val menu = texts()
            // User 2026-12-16: B is one row of the menu, "on other elements", not a point on each step.
            assertTrue("+1 min" in menu && menu.count { it == SearchDomain.ON_OTHERS_LABEL } == 1, "the steps and B's one row: $menu")
            assertTrue(SearchDomain.SELECTOR_ROW_TITLE !in menu, "no selector before B: $menu")
            assertTrue(node(SearchDomain.ON_OTHERS_LABEL).config.getOrNull(SemanticsProperties.Text) != null, "a row of words, not a point")
            // B: the selector row under it, holding the field's own timer.
            click(SearchDomain.ON_OTHERS_LABEL)
            val opened = texts()
            assertTrue(SearchDomain.SELECTOR_ROW_TITLE in opened && "tea" in opened, "the elements row, its timer first: $opened")
            assertTrue(node(SearchDomain.SELECTOR_ROW_TITLE).boundsInWindow.width > 0f, "its title keeps its room beside the field")
            // The step now acts on the selector's elements, through the account's intents.
            click("+1 min")
            assertEquals(listOf<SchedulerIntent>(SchedulerIntent.NudgeTimerRemaining("t", 60_000L, 1_000_000L)), written)
            assertEquals(emptyList(), nudgedByOwnField, "not the field's own nudge: its B is shown")
            // User 2026-12-12: the field's pop-up lists the timers and "New timer" alone, this timer in its added elements.
            click("tea", last = true)
            val popup = popups.requests.single().embedded.config
            assertEquals(setOf(Kind.Timer), popup.kinds)
            assertEquals(listOf("Timer/t"), popup.added)
            // User 2026-12-12: an element of another kind chosen there, the steps do nothing.
            val change = popups.requests.single().embedded.onConfigChange
            onEdt { change(popup.copy(added = listOf("Timer/t", "Task/a"))) }
            frames()
            // User 2026-12-16: B is one row for every step, their parent; it is red, said once on it, and every step does nothing.
            assertEquals(1, texts().count { it == "not a timer: Garden" }, "said once: ${texts()}")
            val warning = node("not a timer: Garden").boundsInWindow.center.y
            assertTrue(kotlin.math.abs(warning - node(SearchDomain.ON_OTHERS_HIDE_LABEL).boundsInWindow.center.y) < 20f, "said on B's row: ${texts()}")
            click("+1 min")
            assertEquals(1, written.size, "nothing done while red")
            // User 2026-12-16 (*"The red row can also get buttons to solve the issue"*): its button takes Garden out, and the
            // step acts again.
            click(org.example.project.scheduler.domain.RowProblem.TAKE_THEM_OUT)
            assertTrue("not a timer: Garden" !in texts(), "no longer red: ${texts()}")
            assertTrue(SearchDomain.SELECTOR_ROW_TITLE in texts(), "B stays shown: ${texts()}")
            click("+1 min")
            assertEquals(2, written.size, "the step acts on the timer left: $written")
        }
    }

    private fun searchWindow(state: SchedulerState, initial: SearchDomain.Config, onIntent: (SchedulerIntent) -> Unit, onOpenSearch: (SearchDomain.Config) -> Unit = {}, timerRunPart: @Composable (Set<AlarmWindowSubject>, RunPart) -> Unit): @Composable () -> Unit = {
        var config by remember { mutableStateOf(initial) }
        val inside = remember { ArrowSearches(read = { config.inside }, write = { _, next -> config = config.copy(inside = next) }) }
        var splits by remember { mutableStateOf(SearchSplits(left = 0.3f, topRight = 0.8f)) }
        CompositionLocalProvider(LocalArrowSearches provides inside, LocalArrowOwner provides "Search", LocalArrowRoot provides "Search") {
            SearchWindow(
                state = state,
                openers = SearchRowOpeners(onOpenTaskEdit = {}, onOpenCategory = {}, onOpenPeriodKind = {}, onEditAlarmOrTimer = {}, onEditReminder = {}),
                onStartTaskNow = {}, onGoToTaskTree = { _, _ -> }, onDeepCopyCell = {},
                actionHandlers = AddedActionHandlers(
                    onStartNow = {}, onEdit = {}, onGoToTaskTree = {}, onDeepCopyCell = {}, onOpenResilienceSearch = {},
                    onOpenKindSearch = {}, timerRun = { _, _ -> }, timerRunPart = timerRunPart, reminderEditor = {}, onCreate = {},
                    onDuplicate = { _, _ -> emptyList() }, onPlaceOnCalendar = {},
                    onOpenSearch = onOpenSearch,
                ),
                onIntent = onIntent, onDismiss = {},
                config = config, onConfigChange = { config = it },
                splits = splits, onSplitsChange = { splits = it },
                initialSize = Size(1600f, 1600f),
            )
        }
    }

    /**
     * User 2026-12-16 (*"filter for only intervals of elements, set the display mode to 'check box' mode, and W will show … a
     * check box on the left"*; *"only those that are not included in others, which result in a finite list"*): each row a
     * check box, checked while it is an added element; pressed, it is added.
     */
    @Test
    fun check_box_mode_draws_a_box_per_interval_and_checking_adds_it() {
        val hour = 3_600_000L
        val read = TaskId("read")
        val state = SchedulerState.empty().let { s ->
            s.copy(
                tasks = s.tasks + (read to Task(read, "Read")),
                panels = listOf(
                    org.example.project.scheduler.model.TaskPanel("p1", read, "Read", 10 * hour, 11 * hour),
                    org.example.project.scheduler.model.TaskPanel("p2", read, "Read", 13 * hour, 14 * hour),
                ),
            )
        }
        val config = SearchDomain.Config(kinds = setOf(Kind.Interval), checkBoxes = true, filters = SearchDomain.Filters(notIncludedInOthers = true))
        inScene(1600, 1600, searchWindow(state, config, {}) { _, _ -> }) {
            fun boxes() = nodes().filter { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }
            assertEquals(2, boxes().size, "one box per stretch: ${texts()}")
            assertTrue(boxes().all { it.config.getOrNull(SemanticsProperties.ToggleableState) == androidx.compose.ui.state.ToggleableState.Off })
            press(boxes().first().boundsInWindow.center)
            assertEquals(1, boxes().count { it.config.getOrNull(SemanticsProperties.ToggleableState) == androidx.compose.ui.state.ToggleableState.On }, "checked: added")
        }
    }

    @Test
    fun b_of_an_action_row_shows_its_elements_row_under_it() {
        val state = SchedulerState.empty().copy(timers = listOf(TimerEntry(id = "t", label = "tea")))
        val base = SearchDomain.Config(kinds = setOf(Kind.Timer), added = listOf("Timer/t"), actionsExpanded = true)
        val added = SearchDomain.resolve(state, listOf("Timer/t"), { emptyMap() })
        val sections = SearchDomain.actionsFor(SearchDomain.addedActions(base.actionQuery, Kind.entries.toSet(), SearchDomain.actionKindsOf(added)), added)
        val config = withActionRowOpen(base, sections, added, SearchDomain.AddedAction.TimerDelete)
        inScene(1600, 1600, searchWindow(state, config, {}) { _, _ -> }) {
            // A value's row ("Title") has "every element's value" in its right-click menu, an action's row "on other elements".
            press(node("Title").boundsInWindow.center, secondary = true)
            assertTrue("every element's value" in texts() && SearchDomain.ON_OTHERS_LABEL !in texts(), "a value's row: ${texts()}")
            press(Offset(100f, 1500f)) // a press outside the menu: it leaves
            assertTrue("every element's value" !in texts(), "the menu left: ${texts()}")
            // User 2026-12-16 (*"Replace the point buttons by a right-click option (a row in the right-click menu)"*): nothing
            // is drawn on the row; its right-click menu has B, "on other elements".
            assertTrue(SearchDomain.ON_OTHERS_LABEL !in texts(), "no point on the row: ${texts()}")
            val delete = node("Delete").boundsInWindow.center
            press(delete, secondary = true)
            click(SearchDomain.ON_OTHERS_LABEL)
            val shown = texts()
            assertTrue(SearchDomain.SELECTOR_ROW_TITLE in shown, "its elements row: $shown")
            assertTrue(SearchDomain.ON_OTHERS_LABEL !in shown, "the menu left: $shown")
            assertTrue("tea" in shown, "the row's own element first: $shown")
            assertTrue(node(SearchDomain.SELECTOR_ROW_TITLE).boundsInWindow.width > 0f, "its title keeps its room beside the field")
            // Found 2026-12-16, already so with "pin this row": in this scene the first right-click after a row menu's entry was
            // clicked opens nothing. A press outside first, until that is understood.
            press(Offset(100f, 1500f))
            press(node("Delete").boundsInWindow.center, secondary = true)
            click(SearchDomain.ON_OTHERS_HIDE_LABEL)
            assertTrue(SearchDomain.SELECTOR_ROW_TITLE !in texts(), "hidden again: ${texts()}")
        }
    }

    /**
     * User 2026-12-16 (*"every action … must also have an option to set the default value. This means that even the default
     * value has a default value and so on…"*): a value's right-click has its default — opened in a window of its own —,
     * this value made it, and back to it.
     */
    @Test
    fun a_value_s_right_click_sets_and_opens_its_default() {
        val state = SchedulerState.empty().copy(timers = listOf(TimerEntry(id = "t", label = "tea", durationSeconds = 180)))
        val base = SearchDomain.Config(kinds = setOf(Kind.Timer), added = listOf("Timer/t"), actionsExpanded = true)
        val added = SearchDomain.resolve(state, listOf("Timer/t"), { emptyMap() })
        val sections = SearchDomain.actionsFor(SearchDomain.addedActions(base.actionQuery, Kind.entries.toSet(), SearchDomain.actionKindsOf(added)), added)
        val config = withActionRowOpen(base, sections, added, SearchDomain.AddedAction.TimerDuration)
        val intents = ArrayList<SchedulerIntent>()
        var opened: SearchDomain.Config? = null
        inScene(1600, 1600, searchWindow(state, config, { intents += it }, { opened = it }) { _, _ -> }) {
            press(node("Duration").boundsInWindow.center, secondary = true)
            // Its menu may be shorter than its entries (docs/general/window_row.md § caller: its size comes last): wheeled to its end.
            val seen = LinkedHashSet(texts())
            val over = node(MAKE_DEFAULT_LABEL).boundsInWindow.center
            repeat(20) {
                if (BACK_TO_DEFAULT_LABEL !in seen) {
                    onEdt { scene.sendPointerEvent(PointerEventType.Scroll, over, scrollDelta = Offset(0f, 1f), timeMillis = ++time) }
                    frames()
                    seen += texts()
                }
            }
            assertTrue(listOf(DEFAULT_VALUE_LABEL, MAKE_DEFAULT_LABEL, BACK_TO_DEFAULT_LABEL).all { it in seen }, "its right-click: $seen")
            click(MAKE_DEFAULT_LABEL)
            assertEquals(180, intents.filterIsInstance<SchedulerIntent.SetNewTimerDefaults>().single().defaults.durationSeconds)
            press(Offset(100f, 1500f))
            press(node("Duration").boundsInWindow.center, secondary = true)
            click(DEFAULT_VALUE_LABEL)
            assertEquals(listOf("Creation/Timer"), opened?.added, "the default of an element is level 1, the \"New timer\" row")
        }
    }

    /** User 2026-12-12: goals that do not add up turn their action's row red, as any red row. */
    @Test
    fun incoherent_goals_turn_their_action_s_row_red() {
        var s = SchedulerState.empty().copy(sleep = null)
        fun id(title: String) = s.tasks.values.first { it.title == title }.id
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds.last(), "P"))
        for (title in listOf("A", "B")) {
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.tasks[id("P")]!!.childListId!!]!!.cellIds.last(), title))
        }
        val goals = listOf("A", "B").map { PresenceEvolution("e" + it, listOf(id(it)), null, 1, emptyList(), "0.7") }
        fun shown(state: SchedulerState): List<String> {
            val key = SearchDomain.taskKey(id("A"))
            val base = SearchDomain.Config(kinds = setOf(Kind.Task), added = listOf(key), actionsExpanded = true, actionSearch = "presence ratio target")
            val added = SearchDomain.resolve(state, listOf(key), { emptyMap() })
            val sections = SearchDomain.actionsFor(SearchDomain.addedActions("", Kind.entries.toSet(), SearchDomain.actionKindsOf(added)), added)
            val opened = withActionRowOpen(base, sections, added, SearchDomain.AddedAction.TaskPresenceFormula)
            return inScene(1600, 1600, searchWindow(state, opened, {}) { _, _ -> }) { texts() }
        }
        val red = shown(SchedulerReducer.reduce(s, SchedulerIntent.SetPresenceEvolutions(goals)))
        assertEquals(1, red.count { "add up to 140" in it }, "said on the row, once: $red")
        val fine = shown(SchedulerReducer.reduce(s, SchedulerIntent.SetPresenceEvolutions(goals.map { it.copy(formula = "0.5") })))
        assertTrue(fine.none { "add up to" in it }, "coherent, no red: $fine")
    }

    /**
     * User 2026-12-16 (*"right-clicking the minute field of the countdown row of a timer row in the action section of W shows a
     * row that when clicked shows element-value pairs"*): the field's own right-click has "every element's value"; clicked,
     * the pairs of the countdown's minutes are listed under the row, the timer's own first.
     */
    @Test
    fun the_minute_field_s_right_click_lists_the_minute_pairs() {
        val state = SchedulerState.empty().copy(
            timers = listOf(TimerEntry(id = "t", label = "tea", remainingMillis = 60_000L), TimerEntry(id = "u", label = "eggs", remainingMillis = 4 * 60_000L)),
        )
        val base = SearchDomain.Config(kinds = setOf(Kind.Timer), added = listOf("Timer/t"), actionsExpanded = true)
        val added = SearchDomain.resolve(state, listOf("Timer/t"), { emptyMap() })
        val sections = SearchDomain.actionsFor(SearchDomain.addedActions(base.actionQuery, Kind.entries.toSet(), SearchDomain.actionKindsOf(added)), added)
        val run = SearchDomain.actionListRows(SearchDomain.shownActionGroups(sections, added, base, org.example.project.claudelogs.ClaudeLogCatalog.EMPTY), base, expandAll = true)
            .first { it.action == SearchDomain.AddedAction.TimerRun }
        val written = mutableListOf<SchedulerIntent>()
        inScene(1600, 1600, searchWindow(state, base.copy(toggledActionRows = setOf(run.id)), { written += it }) { _, part ->
            if (part == RunPart.Countdown) {
                NudgeMenu(true, listOf(60_000L), {}, value = SearchDomain.countdownActionOf(org.example.project.scheduler.domain.TimerDomain.TimerField.MINUTES)) {
                    Text("minutes field")
                }
            } else Text("part " + part.name)
        }) {
            assertTrue("1 min" !in texts(), "no pairs yet: ${texts()}")
            press(node("minutes field").boundsInWindow.center, secondary = true)
            val menu = texts()
            assertEquals(1, menu.count { it == "every element's value" }, "the field's value row, once: $menu")
            click("every element's value")
            val shown = texts()
            assertTrue("tea" in shown && "eggs" in shown && "1 min" in shown && "4 min" in shown, "the minute pairs: $shown")
            assertEquals(emptyList(), written.filter { it !is SchedulerIntent.SelectInWindow }, "showing them writes nothing")
        }
    }

    @Test
    fun the_countdown_s_two_b_open_pop_ups() {
        val paused = TimerEntry(id = "t", label = "tea", remainingMillis = 60_000L)
        val state = SchedulerState.empty().copy(timers = listOf(paused, TimerEntry(id = "u", label = "eggs", endsAtMillis = 9_000_000_000_000L)))
        val written = mutableListOf<SchedulerIntent>()
        val base = SearchDomain.Config(kinds = setOf(Kind.Timer), added = listOf("Timer/t"), actionsExpanded = true)
        val added = SearchDomain.resolve(state, listOf("Timer/t"), { emptyMap() })
        val sections = SearchDomain.actionsFor(SearchDomain.addedActions(base.actionQuery, Kind.entries.toSet(), SearchDomain.actionKindsOf(added)), added)
        val run = SearchDomain.actionListRows(SearchDomain.shownActionGroups(sections, added, base, org.example.project.claudelogs.ClaudeLogCatalog.EMPTY), base, expandAll = true)
            .first { it.action == SearchDomain.AddedAction.TimerRun }
        val config = base.copy(toggledActionRows = setOf(run.id))
        inScene(1600, 1600, searchWindow(state, config, { written += it }) { _, part ->
            Row {
                Text("part " + part.name)
                RunButtonWithB(RunButton.Start) { Text("start button") }
                RunButtonWithB(RunButton.Reset) { Text("reset button") }
            }
        }) {
            // User 2026-12-16: the reset button's B is the row of its right-click menu; clicked, its elements row and the
            // Reset row acting on them.
            val countdown = node("part Countdown").boundsInWindow.center.y
            assertTrue(SearchDomain.ON_OTHERS_LABEL !in texts(), "no point beside the buttons: ${texts()}")
            val reset = nodes().filter { n -> "reset button" in named(n) }.minBy { kotlin.math.abs(it.boundsInWindow.center.y - countdown) }
            press(reset.boundsInWindow.center, secondary = true)
            click(SearchDomain.ON_OTHERS_LABEL)
            val popup = texts()
            assertTrue(SearchDomain.SELECTOR_ROW_TITLE in popup && popup.count { it == "Reset" } >= 2, "the elements row and the Reset row: $popup")
            assertTrue(node(SearchDomain.SELECTOR_ROW_TITLE).boundsInWindow.width > 0f, "its title keeps its room beside the field")
            click("Reset", last = true)
            assertEquals(listOf<SchedulerIntent>(SchedulerIntent.ResetTimer("t")), written.filter { it !is SchedulerIntent.SelectInWindow }, "the Reset row resets its elements")
        }
        written.clear()
        inScene(1600, 1600, searchWindow(state, config, { written += it }) { _, part ->
            Row {
                Text("part " + part.name)
                RunButtonWithB(RunButton.Start) { Text("start button") }
                RunButtonWithB(RunButton.Reset) { Text("reset button") }
            }
        }) {
            // The start button's B, the row of its right-click menu: the pairs of its two values, tea stopped, eggs running.
            val countdown = node("part Countdown").boundsInWindow.center.y
            val start = nodes().filter { n -> "start button" in named(n) }.minBy { kotlin.math.abs(it.boundsInWindow.center.y - countdown) }
            press(start.boundsInWindow.center, secondary = true)
            click("every element's value")
            val popup = texts()
            assertTrue("tea" in popup && "eggs" in popup && "a new pair" in popup, "its pairs and the +: $popup")
            assertTrue(SearchDomain.RUN_RUNNING in popup && SearchDomain.RUN_STOPPED in popup, "two values: $popup")
            assertTrue("idle" !in popup && "paused" !in popup, "no third value: $popup")
        }
    }
}
