package org.example.project

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * docs/general/window_row.md (anomalies 2026-12-10: *"Everything must be in rows"*, *"I won't be able to find something contradicting
 * docs/general/window_row.md"*): **every window of the app is a Search window, its content rows.** `AppWindowFrame` takes rows
 * ([org.example.project.ui.WindowRow]) and draws them as a Search window's ([org.example.project.ui.WindowRows]); the frame
 * around free content (`AppWindowFrameContent`) is a Search window's own alone, or a frame whose whole content is a Search
 * window — listed here, each with what it holds.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class WindowsAreRowsTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }

    /** Where a frame around free content may be drawn, and the Search window it holds. */
    private val frameOfASearchWindow = mapOf(
        // A Search window's own frame: its content is its sections of rows.
        "SearchWindow.kt" to "content = windowContent",
        // The rows of every other window ([org.example.project.ui.AppWindowFrame]).
        "WindowFrame.kt" to "WindowRows(",
        "PopupWindows.kt" to "NoticeSearch(",
        "ConfigurationTree.kt" to "EmbeddedSearchRequest(",
    )

    @Test
    fun a_frame_holds_rows_or_a_search_window() {
        val sources = listOf("shared/src", "desktopApp/src", "androidApp/src", "webApp/src").map { File(root, it) }.filter { it.isDirectory }
            .flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.extension == "kt" && "Test" !in it.path }.toList() }
        val call = Regex("""\bAppWindowFrameContent\(""")
        val found = sources.flatMap { file ->
            val lines = file.readLines()
            lines.mapIndexedNotNull { i, line ->
                val code = line.trimStart().let { !it.startsWith("//") && !it.startsWith("*") } && call.containsMatchIn(line) && "fun AppWindowFrameContent" !in line
                if (!code) return@mapIndexedNotNull null
                val holds = frameOfASearchWindow[file.name]
                // What it holds is said within the 40 lines after the call.
                val ok = holds != null && lines.subList(i, minOf(lines.size, i + 40)).any { holds in it }
                "${file.relativeTo(root)}:${i + 1}".takeIf { !ok }
            }
        }
        assertEquals(emptyList(), found, "a window frame around free content, no rows and no Search window")
    }

    private fun texts(node: SemanticsNode) =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.text)

    private fun inRow(node: SemanticsNode) =
        generateSequence(node) { it.parent }.any { it.config.getOrNull(org.example.project.ui.ListPartKey) == org.example.project.ui.ListPart.Row }

    /** Draws [window], and gives what it shows under its bar that stands in no row, with every text it shows. */
    private fun outsideRows(window: @androidx.compose.runtime.Composable () -> Unit): Pair<List<String>, List<String>> {
        val scene = onEdt {
            androidx.compose.ui.ImageComposeScene(900, 800, density = androidx.compose.ui.unit.Density(1f)) {
                androidx.compose.material3.MaterialTheme { window() }
            }
        }
        try {
            var time = 0L
            repeat(6) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
            val all = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
            val shown = all.flatMap(::texts)
            val bar = all.firstOrNull { "Search" in texts(it) } ?: return listOf("no search bar") to shown
            val under = all.filter { it.boundsInWindow.top >= bar.boundsInWindow.bottom && it.boundsInWindow.height > 0f }
            val controls = under.filter {
                texts(it).any(String::isNotBlank) || it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick) != null
            }
            return controls.filterNot(::inRow).map { texts(it).joinToString(" ").ifBlank { "a control at ${it.boundsInWindow}" } } to shown
        } finally {
            onEdt { scene.close() }
        }
    }

    private fun assertInRows(name: String, mustShow: List<String>, window: @androidx.compose.runtime.Composable () -> Unit) {
        val (outside, shown) = outsideRows(window)
        assertEquals(emptyList(), outside, "$name: drawn outside a row")
        for (text in mustShow) assertTrue(shown.any { text in it }, "$name shows \"$text\": $shown")
    }

    @Test
    fun the_sleep_window_is_a_row_per_field() = assertSplit("Sleep", 3, listOf("Goal wake up time", "Goal wake up date")) {
        org.example.project.ui.SleepWindow(org.example.project.scheduler.model.SleepSchedule(), onSave = {}, onDismiss = {})
    }

    @Test
    fun the_online_window_is_a_row_per_part() = assertSplit("Online", 3, listOf("Status", "Work offline", "Account")) {
        org.example.project.scheduler.ui.OnlineWindow(
            org.example.project.scheduler.sync.SyncState.Idle, null, false, {}, { _, _, _ -> }, { _, _ -> }, {}, {}, onDismiss = {},
        )
    }

    /**
     * docs/general/window_row.md (user 2026-12-10, *"split them"*): **a window is a row per field, entry or part** — never one
     * row holding the whole window. A window of ONE row is a single table or tree (its own grid, scrolled as one), named
     * here; any other one-row window fails.
     */
    @Test
    fun no_window_is_one_row_holding_it_all() {
        val oneRowWindows = setOf("relative priority", "weight table")
        val single = Regex("""rows = listOf\((?:org\.example\.project\.ui\.)?WindowRow\("([^"]+)"""")
        val found = File(root, "shared/src/commonMain").walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { file ->
            file.readLines().mapIndexedNotNull { i, line ->
                val id = single.find(line)?.groupValues?.get(1) ?: return@mapIndexedNotNull null
                // `rows = listOf(WindowRow(…) {…})` on one call: one row, unless another follows the first.
                "${file.name}:${i + 1} ($id)".takeIf { id !in oneRowWindows }
            }
        }.toList()
        assertEquals(emptyList(), found, "a window drawn as one row holding all of it")
    }

    /** How many rows a window draws in view ([org.example.project.ui.ListPart.Row]). */
    private fun rowsOf(window: @androidx.compose.runtime.Composable () -> Unit): Int {
        val scene = onEdt {
            androidx.compose.ui.ImageComposeScene(900, 800, density = androidx.compose.ui.unit.Density(1f)) {
                androidx.compose.material3.MaterialTheme { window() }
            }
        }
        try {
            var time = 0L
            repeat(6) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
            return onEdt {
                scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                    .count { it.config.getOrNull(org.example.project.ui.ListPartKey) == org.example.project.ui.ListPart.Row }
            }
        } finally {
            onEdt { scene.close() }
        }
    }

    /** User 2026-12-10 (*"split them"*): a list window's entries are each a row, not one row holding the list. */
    private fun assertSplit(name: String, atLeast: Int, mustShow: List<String>, window: @androidx.compose.runtime.Composable () -> Unit) {
        assertInRows(name, mustShow, window)
        val rows = rowsOf(window)
        assertTrue(rows >= atLeast, "$name draws $rows rows in view, at least $atLeast wanted: one per entry")
    }

    @Test
    fun the_categories_window_is_a_row_per_category() {
        val state = org.example.project.scheduler.state.SchedulerState.empty().copy(
            categories = listOf(
                org.example.project.scheduler.model.Category(org.example.project.scheduler.model.CategoryId("c1"), "Sport"),
                org.example.project.scheduler.model.Category(org.example.project.scheduler.model.CategoryId("c2"), "Reading"),
            ),
        )
        // Two categories and the "Add a category" row.
        assertSplit("Categories", 3, listOf("Sport", "Reading", "Add a category", "carried by no task")) {
            org.example.project.ui.CategoriesWindow(state, onIntent = {}, onOpenCategoryEdit = {}, onDismiss = {})
        }
    }

    @Test
    fun the_shortcuts_window_is_a_row_per_chord() {
        val first = org.example.project.scheduler.platform.GlobalShortcut.entries.first()
        assertSplit("Keyboard shortcuts", 1 + org.example.project.scheduler.platform.GlobalShortcut.entries.size, listOf(first.action, "Rebind")) {
            org.example.project.ui.ShortcutsWindow(
                claim = org.example.project.scheduler.platform.GlobalHotkeyClaim.Exclusive,
                bindings = emptyMap(), onRebind = { _, _ -> }, onDismiss = {},
            )
        }
    }

    @Test
    fun the_history_window_is_a_row_per_entry() {
        val log = (1..4).map { org.example.project.scheduler.state.NotificationLogEntry(timeMillis = 1_000L * it, title = "Cue $it", message = "said $it") }
        // The filter and the four notifications.
        assertSplit("History", 5, listOf("Filter", "said 1", "said 4")) {
            org.example.project.ui.HistoryManagerWindow(
                histories = org.example.project.scheduler.state.SchedulerHistories(), onDismiss = {}, notificationLog = log,
                savedFilter = org.example.project.ui.HistoryFilterStore.encode(
                    org.example.project.ui.HistoryFilterConfig(filterBySource = true, source = org.example.project.scheduler.state.HistorySource.Notification),
                ),
            )
        }
    }

    @Test
    fun the_alarms_window_is_a_row_per_element() {
        val alarms = listOf(
            org.example.project.scheduler.model.AlarmEntry(id = "a1", label = "wake"),
            org.example.project.scheduler.model.AlarmEntry(id = "a2", label = "lunch"),
        )
        val timers = listOf(org.example.project.scheduler.model.TimerEntry(id = "t", label = "tea", durationSeconds = 600))
        val chronos = listOf(org.example.project.scheduler.model.ChronoEntry(id = "c", label = "run"))
        // "Alarms" and its two alarms, each a row of its own (an alarm's editor is tall: the rest is further down).
        assertSplit("Alarms", 3, listOf("Alarms", "wake", "lunch")) {
            org.example.project.ui.AlarmWindow(
                alarms = alarms, onChange = { _, _ -> },
                timers = timers, onTimersChange = { _, _ -> },
                onStartTimer = {}, onPauseTimer = {}, onResetTimer = {},
                onSetTimerCountdownField = { _, _, _, _ -> }, onNudgeTimerRemaining = { _, _ -> },
                chronos = chronos,
                nowMillis = { 1_000_000L }, onDismiss = {}, onUndo = {}, onRedo = {},
            )
        }
    }

    /**
     * docs/general/window_row.md: *"A row has an id and can show buttons of different kinds, check boxes, input fields"* — each
     * answers its own press, a mouse's and a finger's, and a press on none of them is the row's. Anomaly 2027-01-02: the row
     * took a mouse's press before them, so no click reached a button or a field of an alarm, of the sleep schedule…
     */
    @Test
    fun what_a_window_s_row_holds_is_pressed_for_itself() {
        for (finger in listOf(false, true)) {
            val by = if (finger) "a finger" else "a mouse"
            val pressed = ArrayList<String>()
            val scene = onEdt {
                androidx.compose.ui.ImageComposeScene(700, 560, density = androidx.compose.ui.unit.Density(1f)) {
                    androidx.compose.material3.MaterialTheme {
                        org.example.project.ui.AppWindowFrame(
                            title = "Sleep",
                            state = org.example.project.ui.WindowFrameState("Sleep#1", Offset.Zero, androidx.compose.ui.geometry.Size(640f, 520f)),
                            onClose = {},
                            sizeContext = org.example.project.scheduler.domain.ContextDomain.frameContextId("Sleep"),
                            rows = listOf(
                                org.example.project.ui.WindowRow("first", "First") {
                                    androidx.compose.material3.Button(onClick = { pressed += "button" }) { androidx.compose.material3.Text("a button") }
                                    androidx.compose.foundation.text.BasicTextField("a field", {})
                                },
                                org.example.project.ui.WindowRow("second", "Second") {
                                    androidx.compose.material3.Text("a text")
                                    androidx.compose.material3.Checkbox(checked = false, onCheckedChange = { pressed += "box" })
                                },
                            ),
                        )
                    }
                }
            }
            var time = 0L
            fun frames(n: Int) = repeat(n) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
            fun nodes() = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
            fun node(what: String, of: (SemanticsNode) -> Boolean) = nodes().firstOrNull(of) ?: error("no $what drawn: ${nodes().flatMap(::texts)}")
            fun text(text: String) = node("\"$text\"") { text in texts(it) }
            fun press(node: SemanticsNode) {
                val at = node.boundsInWindow.center
                time += 1_000L
                for (type in listOf(PointerEventType.Press, PointerEventType.Release)) {
                    if (finger) scene.sendFinger(type, at, time)
                    else onEdt { scene.sendPointerEvent(type, at, timeMillis = time, buttons = PointerButtons(isPrimaryPressed = type == PointerEventType.Press), button = PointerButton.Primary) }
                    frames(2)
                }
                frames(8)
            }
            fun selected() = nodes().filter { it.config.getOrNull(SemanticsProperties.Selected) == true }.mapNotNull { it.config.getOrNull(org.example.project.ui.RowIdKey) }
            try {
                frames(12)
                press(text("a button"))
                assertEquals(listOf("button"), pressed, by)
                press(node("check box") { it.config.getOrNull(SemanticsProperties.ToggleableState) != null })
                assertEquals(listOf("button", "box"), pressed, by)
                press(text("a field"))
                assertEquals(true, text("a field").config.getOrNull(SemanticsProperties.Focused), "$by: the field is written in")
                press(text("a text"))
                assertEquals(listOf("button", "box"), pressed, by)
                assertTrue(selected().singleOrNull()?.endsWith("second") == true, "$by: a press on no control is the row's: ${selected()}")
            } finally {
                onEdt { scene.close() }
            }
        }
    }

    /** The one surface in an OS window of its own (`TaskPickerOverlay`): its list and its field are rows too. */
    @Test
    fun the_task_picker_is_rows() = assertInRows("Task picker", listOf("No other task to switch to.", "Find a task")) {
        org.example.project.ui.TaskPickerMenu(
            org.example.project.scheduler.state.SchedulerState.empty(), nowMillis = 0L, restrictionNowMillis = 0L, onPick = {}, onDismiss = {},
        )
    }

    @Test
    fun the_task_relations_window_is_rows() = assertInRows("Task relations", listOf("Task relations")) {
        org.example.project.ui.TaskRelationsWindow(org.example.project.scheduler.state.SchedulerState.empty(), onIntent = {}, onDismiss = {})
    }
}
