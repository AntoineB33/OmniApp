package org.example.project

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.foundation.layout.width
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertTrue
import org.example.project.claudelogs.ClaudeLogCatalog
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.AlarmEntry
import org.example.project.scheduler.model.ChronoEntry
import org.example.project.scheduler.model.TimerEntry
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.AddedActionHandlers
import org.example.project.ui.AlarmWindow
import org.example.project.ui.ArrowSearches
import org.example.project.ui.ListPart
import org.example.project.ui.ListPartKey
import org.example.project.ui.LocalArrowOwner
import org.example.project.ui.LocalArrowRoot
import org.example.project.ui.LocalArrowSearches
import org.example.project.ui.SearchRowOpeners
import org.example.project.ui.SearchSplits
import org.example.project.ui.SearchWindow

/**
 * Anomalies 2026-12-10, as rules any drawn Search window is held to — never one case at a time:
 *
 * - *"Under the row 'v Open or remove from the list', there is something that is not a row … Everything must be in rows"*
 *   (docs/general/window_row.md, *"The UI of the app is composed of rows"*): every text and control a list draws is inside one of
 *   its rows ([ListPart]).
 * - *"some elements, when not enough horizontal space, are squished and end up having one letter on each line … it should
 *   return on the line and increase the height of the row instead of being reshaped"*: no text is broken inside a word —
 *   a text too long for its room wraps between its words; a whole control goes to the next line.
 *
 * Drawn on the real handlers (the timers' run is the real [AlarmWindow]'s), every action of every element kind open, at
 * a wide and at a narrow width.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class EverythingInRowsTest {

    private val account: SchedulerState =
        SchedulerState.empty().copy(
            timers = listOf(TimerEntry(id = "t", label = "tea", durationSeconds = 600)),
            chronos = listOf(ChronoEntry(id = "c", label = "run")),
            alarms = listOf(AlarmEntry(id = "a", label = "wake")),
        )
    // Anomaly 2026-12-10, *"the calendar must be in a row"*: the calendar element too, its grid drawn by `App`
    // ([org.example.project.ui.LocalCalendarElement], here a stand-in grid with a text and a button).
    private val added = listOf("Timer/t", "Chrono/c", "Alarm/a", "Calendar/" + SearchDomain.CALENDAR_ID)

    private fun everyRowOpen(config: SearchDomain.Config): SearchDomain.Config {
        val resolved = SearchDomain.resolve(account, config.added, { emptyMap() })
        val sections = SearchDomain.actionsFor(SearchDomain.addedActions(config.actionQuery, Kind.entries.toSet(), SearchDomain.actionKindsOf(resolved)), resolved)
        // A toggle turns a row's own default over: the closed rows listed are opened, until every listed row is open.
        var open = config
        repeat(10) {
            val rows = SearchDomain.actionListRows(SearchDomain.shownActionGroups(sections, resolved, open, ClaudeLogCatalog.EMPTY), open)
            val closed = rows.filter { !it.open }.map { it.id }
            if (closed.isEmpty()) return open
            open = open.copy(toggledActionRows = open.toggledActionRows + closed)
        }
        return open
    }

    /** What a scan saw: every text, and what broke a rule, over every page of the actions section. */
    private class Scan(val texts: MutableSet<String> = LinkedHashSet(), val outside: MutableSet<String> = LinkedHashSet(), val squished: MutableSet<String> = LinkedHashSet(), val inOpened: MutableSet<String> = LinkedHashSet(), var rows: Int = 0)

    /**
     * The window drawn at [width] x [height] and read live — a layout read after the scene is closed is empty — then its
     * actions section scrolled a step at a time to its end, read at each step.
     */
    private fun scan(width: Int, height: Int): Scan {
        val initial = everyRowOpen(SearchDomain.Config(kinds = setOf(Kind.Timer, Kind.Chrono, Kind.Alarm, Kind.Calendar), added = added, actionsExpanded = true))
        val scene = onEdt {
            ImageComposeScene(width, height, density = Density(1f)) {
                var config by remember { mutableStateOf(initial) }
                val inside = remember { ArrowSearches(read = { config.inside }, write = { _, next -> config = config.copy(inside = next) }) }
                var splits by remember { mutableStateOf(SearchSplits(left = 0.3f, topRight = 0.8f)) }
                val calendar: @androidx.compose.runtime.Composable (org.example.project.ui.CalendarPart) -> Unit = { part ->
                    androidx.compose.foundation.layout.Column {
                        androidx.compose.material3.Text("CALENDAR $part")
                        androidx.compose.material3.TextButton(onClick = {}) { androidx.compose.material3.Text("calendar button") }
                    }
                }
                CompositionLocalProvider(
                    LocalArrowSearches provides inside, LocalArrowOwner provides "Search", LocalArrowRoot provides "Search",
                    org.example.project.ui.LocalCalendarElement provides calendar,
                ) {
                    SearchWindow(
                        state = account,
                        openers = SearchRowOpeners(onOpenTaskEdit = {}, onOpenCategory = {}, onOpenPeriodKind = {}, onEditAlarmOrTimer = {}, onEditReminder = {}),
                        onStartTaskNow = {},
                        onGoToTaskTree = { _, _ -> },
                        onDeepCopyCell = {},
                        actionHandlers = AddedActionHandlers(
                            onStartNow = {}, onEdit = {}, onGoToTaskTree = {}, onDeepCopyCell = {}, onOpenResilienceSearch = {},
                            onOpenKindSearch = {},
                            timerRun = { subjects, compact -> realRun(subjects, null, compact) },
                            timerRunPart = { subjects, part -> realRun(subjects, part, false) },
                            reminderEditor = {}, onCreate = {}, onDuplicate = { _, _ -> emptyList() }, onPlaceOnCalendar = {},
                        ),
                        onIntent = {},
                        onDismiss = {},
                        config = config,
                        onConfigChange = { config = it },
                        splits = splits,
                        onSplitsChange = { splits = it },
                        initialSize = Size(width.toFloat(), height.toFloat()),
                    )
                }
            }
        }
        try {
            var time = 0L
            fun frames() = repeat(4) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
            frames()
            val seen = Scan()
            var listId: Int? = null
            for (step in 0 until 400) {
                onEdt {
                    val nodes = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                    val texts = nodes.mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString { t -> t.text } }
                    seen.texts += texts
                    seen.rows += nodes.count { it.config.getOrNull(ListPartKey) == ListPart.Row }
                    seen.outside += outsideRows(nodes)
                    seen.squished += squished(nodes)
                    seen.inOpened += insideOpenedRows(nodes)
                }
                var atEnd = true
                // The actions section's own list: the scrollable one holding its first row.
                onEdt {
                    val nodes = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                    var list = listId?.let { id -> nodes.firstOrNull { it.id == id } }
                    if (list == null) {
                        list = nodes.firstOrNull { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Open or remove from the list" } == true }?.parent
                        while (list != null && list.config.getOrNull(SemanticsActions.ScrollBy) == null) list = list.parent
                        listId = list?.id
                    }
                    val range = list?.config?.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
                    atEnd = range == null || range.value() >= range.maxValue() - 0.5f
                    list?.config?.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(0f, height * 0.25f)
                }
                if (atEnd) break
                frames()
            }
            return seen
        } finally {
            onEdt { scene.close() }
        }
    }

    @androidx.compose.runtime.Composable
    private fun realRun(subjects: Set<org.example.project.ui.AlarmWindowSubject>, part: org.example.project.ui.RunPart?, compact: Boolean) =
        AlarmWindow(
            alarms = account.alarms, onChange = { _, _ -> },
            timers = account.timers, onTimersChange = { _, _ -> },
            onStartTimer = {}, onPauseTimer = {}, onResetTimer = {},
            onSetTimerCountdownField = { _, _, _, _ -> }, onNudgeTimerRemaining = { _, _ -> },
            chronos = account.chronos,
            nowMillis = { 1_000_000L }, onDismiss = {}, onUndo = {}, onRedo = {},
            embeddedSubjects = subjects, embeddedRunOnly = true, embeddedCompact = compact, embeddedPart = part,
        )

    private fun SemanticsNode.label(): String =
        (config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
            ?: config.getOrNull(SemanticsProperties.EditableText)?.text
            ?: config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            ?: "a control") + " at " + boundsInRoot

    /** What a list draws outside every row: a text or a control under one of its places ([ListPart.Item]) and in no row. */
    private fun outsideRows(nodes: List<SemanticsNode>): List<String> =
        nodes.filter { node ->
            val drawsSomething = node.config.getOrNull(SemanticsProperties.Text) != null ||
                node.config.getOrNull(SemanticsProperties.EditableText) != null ||
                node.config.getOrNull(SemanticsActions.OnClick) != null
            if (!drawsSomething) return@filter false
            var at: SemanticsNode? = node
            while (at != null) {
                when (at.config.getOrNull(ListPartKey)) {
                    ListPart.Row -> return@filter false
                    ListPart.Item -> return@filter true
                    null -> {}
                }
                at = at.parent
            }
            false
        }.map { it.label() }

    /** User 2026-12-13: the controls an opened row (its arrow ▾) holds below its own line: they belong in rows under it. */
    private fun insideOpenedRows(nodes: List<SemanticsNode>): List<String> =
        nodes.filter { it.config.getOrNull(ListPartKey) == ListPart.Row }.flatMap { row ->
            fun under(n: SemanticsNode): List<SemanticsNode> = n.children.flatMap { listOf(it) + under(it) }
            val inside = under(row)
            val arrow = inside.firstOrNull { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "▾" } == true }
                ?: return@flatMap emptyList()
            inside.filter {
                (it.config.getOrNull(SemanticsActions.OnClick) != null || it.config.getOrNull(SemanticsProperties.EditableText) != null) &&
                    it.positionInRoot.y > arrow.positionInRoot.y + arrow.size.height
            }.map { it.label() }
        }

    /** Texts broken inside a word: squished below the width of a word ([TextLayoutResult]'s lines). */
    private fun squished(nodes: List<SemanticsNode>): List<String> =
        nodes.mapNotNull { node ->
            val getLayout = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action ?: return@mapNotNull null
            val layouts = ArrayList<TextLayoutResult>()
            if (getLayout(layouts) != true) return@mapNotNull null
            val layout = layouts.firstOrNull() ?: return@mapNotNull null
            val text = layout.layoutInput.text.text
            val broken = (0 until layout.lineCount - 1).any { line ->
                val end = layout.getLineEnd(line)
                end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit()
            }
            if (broken) "\"$text\" on ${layout.lineCount} lines at ${node.boundsInRoot}, in \"${generateSequence(node.parent) { it.parent }.mapNotNull { p -> p.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: p.children.firstNotNullOfOrNull { c -> c.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } }?.takeIf { it != text } }.take(3).toList()}\"" else null
        }

    @Test
    fun every_text_and_control_of_a_list_is_in_a_row() {
        for (width in listOf(1600, 700)) {
            val seen = scan(width, 1400)
            assertTrue(seen.rows > 0, "rows are drawn at $width px")
            // The anomalies' own places are among what was read: "Open or remove from the list" and the timer's run rows.
            for (expected in listOf("Open all", "Remove from list", "Countdown", "Start", "Elapsed", "Would end", "CALENDAR Grid", "calendar button")) {
                assertTrue(expected in seen.texts, "\"$expected\" is drawn at $width px: ${seen.texts}")
            }
            assertTrue(seen.inOpened.isEmpty(), "at $width px, drawn inside an opened row, not in a row under it: ${seen.inOpened}")
            assertTrue(seen.outside.isEmpty(), "at $width px, drawn in a list outside every row: ${seen.outside}")
        }
    }

    @Test
    fun no_text_is_squished_inside_a_word() {
        for (width in listOf(1600, 900, 700, 560)) {
            val seen = scan(width, 1400)
            assertTrue("Countdown" in seen.texts && "Start" in seen.texts, "the run's Countdown row is drawn at $width px")
            assertTrue(seen.squished.isEmpty(), "at $width px, texts broken inside a word: ${seen.squished}")
        }
    }

    /** The two detectors find what they are for: a button under a list's place outside its row, a word squished in 30 px. */
    @Test
    fun the_detectors_find_a_control_outside_a_row_and_a_squished_word() {
        val scene = onEdt {
            ImageComposeScene(400, 300, density = Density(1f)) {
                androidx.compose.foundation.layout.Column(org.example.project.ui.TestListParts.item()) {
                    androidx.compose.material3.Text("in the row", org.example.project.ui.TestListParts.row())
                    androidx.compose.material3.TextButton(onClick = {}) { androidx.compose.material3.Text("loose") }
                    androidx.compose.material3.Text("Start", androidx.compose.ui.Modifier.width(androidx.compose.ui.unit.Dp(20f)))
                }
            }
        }
        try {
            onEdt { scene.render(16_000_000L) }
            val nodes = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
            val outside = outsideRows(nodes)
            assertTrue(outside.any { "loose" in it } && outside.none { "in the row" in it }, "outside: $outside")
            assertTrue(squished(nodes).any { "Start" in it }, "squished: ${squished(nodes)}")
        } finally {
            onEdt { scene.close() }
        }
    }
}
