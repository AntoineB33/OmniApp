package org.example.project

import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * docs/general/window_row.md: *"A search window can be called a pop-up"* — every pop-up and menu of the app is a Search window (user
 * rule 2026-11-12). Anomaly 2026-12-10: *"the right-click menu in the field of the elapsed row of a timer doesn't seem to be
 * a normal window"* — a text field's own menu drew bare items; the md editor's menu, a day field's drop-down and the
 * resilience values' drop-down did too. None may come back:
 *
 * - no bare menu item (`DropdownMenuItem`) and no platform menu (`DropdownMenu`, `CursorDropdownMenu`, `ContextMenuArea`)
 *   outside the one platform seam that hangs a Search window (`AppDropdownMenu.*.kt`);
 * - every `AppDropdownMenu(` is a Search window's: shown bare by its menu window ([org.example.project.ui.LocalBareMenu]),
 *   which the Search window drawn in it wears (`OptionSearchMenu`, the ▾ tree's pop-ups, a hover row's pop-up).
 */
class PopupsAreSearchWindowsTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
    private val sources =
        listOf("shared/src/commonMain", "shared/src/jvmMain", "shared/src/androidMain", "shared/src/jsMain", "shared/src/wasmJsMain", "desktopApp/src", "androidApp/src", "webApp/src")
            .map { File(root, it) }.filter { it.isDirectory }
            .flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }

    private fun code(line: String) = line.trimStart().let { !it.startsWith("//") && !it.startsWith("*") && !it.startsWith("/*") }

    @Test
    fun no_menu_is_drawn_of_bare_items() {
        val bare = Regex("""\b(DropdownMenuItem|DropdownMenu|CursorDropdownMenu|ContextMenuArea)\(""")
        val found = sources.filterNot { it.name.startsWith("AppDropdownMenu.") }.flatMap { file ->
            file.readLines().mapIndexedNotNull { i, line ->
                "${file.relativeTo(root)}:${i + 1}: ${line.trim()}".takeIf { code(line) && bare.containsMatchIn(line) && "AppDropdownMenu(" !in line }
            }
        }
        assertEquals(emptyList(), found, "menus drawn of bare items, no Search window")
    }

    @Test
    fun every_hanging_menu_shows_a_search_window() {
        val found = sources.flatMap { file ->
            val lines = file.readLines()
            lines.mapIndexedNotNull { i, line ->
                val call = code(line) && Regex("""\bAppDropdownMenu\(""").containsMatchIn(line) && "fun AppDropdownMenu" !in line
                val searchWindow = (maxOf(0, i - 3)..i).any { "LocalBareMenu provides true" in lines[it] }
                "${file.relativeTo(root)}:${i + 1}".takeIf { call && !searchWindow }
            }
        }
        assertEquals(emptyList(), found, "menus hanging something that is no Search window")
    }
}

/**
 * Anomaly 2026-12-10 (*"the calendar must be in a row"*): a day field's drop-down is a Search window — its bar — whose
 * rows are the week's days and the month's calendar, each inside its row.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class DayFieldMenuTest {
    @Test
    fun the_day_field_s_weekdays_and_calendar_are_rows_of_a_search_window() {
        val today = kotlinx.datetime.LocalDate(2026, 12, 10)
        val scene = onEdt {
            androidx.compose.ui.ImageComposeScene(700, 700, density = androidx.compose.ui.unit.Density(1f)) {
                androidx.compose.material3.MaterialTheme { InARow { org.example.project.ui.DayField(today, "day", today, enabled = true) {} } }
            }
        }
        try {
            var time = 0L
            fun frames() = repeat(6) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
            fun nodes() = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
            frames()
            val face = nodes().first { n -> n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.any { "▾" in it.text } == true }
            val at = face.boundsInWindow.center
            onEdt {
                scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Move, at, timeMillis = ++time)
                scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, at, timeMillis = ++time, buttons = androidx.compose.ui.input.pointer.PointerButtons(isPrimaryPressed = true), button = androidx.compose.ui.input.pointer.PointerButton.Primary)
                scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, at, timeMillis = ++time, button = androidx.compose.ui.input.pointer.PointerButton.Primary)
            }
            frames()
            val all = nodes()
            fun inRow(node: androidx.compose.ui.semantics.SemanticsNode): Boolean =
                generateSequence(node) { it.parent }.any { it.config.getOrNull(org.example.project.ui.ListPartKey) == org.example.project.ui.ListPart.Row }
            fun textNodes(text: String) = all.filter { n -> n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.any { it.text == text } == true }
            val texts = all.flatMap { n -> n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty().map { it.text } }
            kotlin.test.assertTrue("Search" in texts, "its bar: a Search window: $texts")
            for (text in listOf("Mon", "Sun", "15", "31")) {
                val found = textNodes(text)
                kotlin.test.assertTrue(found.isNotEmpty() && found.all(::inRow), "\"$text\" is drawn, in a row: $texts")
            }
        } finally {
            onEdt { scene.close() }
        }
    }
}
