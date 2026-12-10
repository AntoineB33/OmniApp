package org.example.project

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * docs/general.md (anomalies 2026-12-10: *"Everything must be in rows"*, *"I won't be able to find something contradicting
 * docs/general.md"*): **every window of the app is a Search window, its content rows.** `AppWindowFrame` takes rows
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
    fun the_sleep_window_is_rows() = assertInRows("Sleep", listOf("Total sleep time", "No screen before bed")) {
        org.example.project.ui.SleepWindow(org.example.project.scheduler.model.SleepSchedule(), onSave = {}, onDismiss = {})
    }

    @Test
    fun the_online_window_is_rows() = assertInRows("Online", listOf("Cross-device sync")) {
        org.example.project.scheduler.ui.OnlineWindow(null, null, null, {}, { _, _ -> }, { _, _ -> }, {}, {}, onDismiss = {})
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
