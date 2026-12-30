package org.example.project.general

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlinx.coroutines.asCoroutineDispatcher
import javax.swing.SwingUtilities
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.project.onEdt
import org.example.project.restoringAppSeams
import org.example.project.ui.GeneralMdMarks
import org.example.project.ui.ListPart
import org.example.project.ui.ListPartKey
import org.example.project.ui.RowListKey
import org.example.project.ui.UiContract

/**
 * **`docs/general/window_row.md`, judged on the whole app as it is drawn** (anomaly 2026-12-17: three clicks after a deploy found
 * the rule of § *caller* broken, which every test had passed). The real [org.example.project.App] is composed headless;
 * each entry of the left-side menu is clicked in turn, as a user would; after each, the scene is judged rule by rule by
 * [SceneJudge] and the checks below, read off what is drawn — and every ▾ and drop-down of every window that appeared is
 * opened and its pop-up judged by § *caller*.
 *
 * - § *types of windows*: every window of the app (a frame) and every pop-up holds a Search window.
 * - § *UI components*: every text of a list of rows is in one of its rows.
 * - § *window attributes*: every list that does not show all of its rows scrolls, and shows its scrollbar; every Search
 *   window has its search configuration button (its ▾), wherever its bar is shown.
 * - § *caller*: [SceneJudge.judge].
 */
@OptIn(androidx.compose.ui.InternalComposeUiApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
class GeneralMdOnTheAppTest {
    private val width = 1400
    private val height = 900
    private val judge = SceneJudge(width, height)
    private var clock = 0L

    /** How many of each thing the checks looked at: a check that looks at nothing proves nothing. */
    private val examined = LinkedHashMap<String, Int>()

    private fun ImageComposeScene.settle(n: Int = 30) = repeat(n) { clock += 16_000_000L; onEdt { render(clock) }; Thread.sleep(5) }
    private fun ImageComposeScene.nodes() = with(judge) { nodes() }
    private fun SemanticsNode.text(): String? = with(judge) { text() }
    private fun Rect.inside(o: Rect) = center.x >= o.left && center.x <= o.right && center.y >= o.top && center.y <= o.bottom

    private fun ImageComposeScene.press(at: Offset) = onEdt {
        val t = clock / 1_000_000L
        sendPointerEvent(PointerEventType.Move, at, timeMillis = t)
        sendPointerEvent(PointerEventType.Press, at, timeMillis = t + 1, buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
        sendPointerEvent(PointerEventType.Release, at, timeMillis = t + 2, button = PointerButton.Primary)
    }

    private fun ImageComposeScene.escape() = onEdt {
        sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyDown))
        sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyUp))
    }

    /** What the scene breaks of the rules this test reads itself (§ caller apart), read off the semantics tree. */
    private fun staticProblems(nodes: List<Pair<Int, SemanticsNode>>): List<String> {
        val problems = ArrayList<String>()
        for (layer in nodes.map { it.first }.distinct()) {
            val here = nodes.filter { it.first == layer }.map { it.second }
            fun under(n: SemanticsNode, a: SemanticsNode) = ancestorsOf(n).any { it.id == a.id }
            val windows = here.filter { it.config.contains(GeneralMdMarks.SearchWindow) }
            // § types of windows: a frame holds a Search window; a pop-up is one.
            for (frame in here.filter { it.config.contains(GeneralMdMarks.Frame) }) {
                if (windows.none { under(it, frame) || it.id == frame.id }) problems += "the window \"${frame.config[GeneralMdMarks.Frame]}\" holds no Search window"
            }
            if (layer > 0 && windows.isEmpty()) problems += "a pop-up that is no Search window: ${here.mapNotNull { it.text() }.take(12)}"
            // § UI components: every text of a list is in one of its rows (a head is the window's, no row of its list).
            for (t in here) {
                val text = t.text() ?: continue
                if (text.isBlank() || t.boundsInWindow.width <= 0f || t.boundsInWindow.height <= 0f) continue
                val up = ancestorsOf(t)
                // § UI components: *"The UI of the app is composed of rows … and windows"* — every text of a window is in a row of
                // it (or its head), a list or not.
                val list = up.indexOfFirst { it.config.contains(GeneralMdMarks.SearchWindow) || it.config.contains(GeneralMdMarks.Frame) }
                if (list < 0) continue
                examined["texts in windows"] = (examined["texts in windows"] ?: 0) + 1
                val row = up.indexOfFirst { it.config.getOrNull(ListPartKey) == ListPart.Row || it.config.getOrNull(ListPartKey) == ListPart.Item }
                val head = up.indexOfFirst { it.config.contains(GeneralMdMarks.Head) }
                if ((row < 0 || row > list) && (head < 0 || head > list) && t.config.getOrNull(ListPartKey) != ListPart.Row) {
                    problems += "a text of a window in no row of it: \"$text\" (in \"${up.firstNotNullOfOrNull { it.config.getOrNull(GeneralMdMarks.SearchWindow) }}\")"
                }
            }
            // § row attributes: *"A row has an id"*.
            for (r in here.filter { it.config.getOrNull(ListPartKey) == ListPart.Row }) {
                examined["rows"] = (examined["rows"] ?: 0) + 1
                if (r.config.getOrNull(org.example.project.ui.RowIdKey).isNullOrEmpty()) problems += "a row with no id: ${here.filter { under(it, r) }.mapNotNull { it.text() }.take(4)}"
            }
            // § UI components: *"The UI of the app is composed of rows … and windows that display those rows"* — no text of the
            // app stands outside a window; the left-side menu's hide/show button is that window's own (§ types of windows).
            for (t in here) {
                val text = t.text() ?: continue
                if (text.isBlank() || text in MENU_TOGGLE || t.boundsInWindow.width <= 0f || t.boundsInWindow.height <= 0f) continue
                examined["texts of the app"] = (examined["texts of the app"] ?: 0) + 1
                if (ancestorsOf(t).none { it.config.contains(GeneralMdMarks.SearchWindow) || it.config.contains(GeneralMdMarks.Frame) }) problems += "a text in no window: \"$text\" at ${t.boundsInWindow}"
            }
            // § window attributes: a list that scrolls past its room shows its scrollbar.
            val bars = here.filter { it.config.contains(GeneralMdMarks.Scrollbar) }
            for (s in here) {
                val range = s.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) ?: continue
                if (range.maxValue() <= 0.5f || s.boundsInWindow.height < 1f) continue
                examined["scrolling lists"] = (examined["scrolling lists"] ?: 0) + 1
                val parent = s.parent
                if (!s.config.contains(GeneralMdMarks.Scrollbar) && bars.none { b -> parent != null && under(b, parent) }) {
                    problems += "a list that does not show all of its rows has no scrollbar: ${s.boundsInWindow} in \"${ancestorsOf(s).firstNotNullOfOrNull { it.config.getOrNull(GeneralMdMarks.SearchWindow) }}\" ${here.filter { under(it, s) }.mapNotNull { it.text() }.take(5)}"
                }
            }
            // § window attributes: a row cut by its list's edge is in a list that scrolls.
            for (list in here.filter { it.config.contains(RowListKey) }) {
                val lb = list.boundsInWindow
                val cut = here.filter { it.config.getOrNull(ListPartKey) == ListPart.Row && under(it, list) }.map { it.boundsInWindow }
                    .filter { r -> r.top < lb.bottom - 1f && r.bottom > lb.bottom + 1f }
                val scrolls = here.any { under(it, list) && (it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 0.5f }
                if (cut.isNotEmpty() && !scrolls) problems += "a list cuts its rows and does not scroll: $lb"
            }
            // § window attributes: every Search window has its configuration button, its bar shown.
            for (w in windows) {
                if (w.boundsInWindow.width < 40f || w.boundsInWindow.height < 40f) continue
                examined["Search windows"] = (examined["Search windows"] ?: 0) + 1
                val inside = here.filter { under(it, w) }
                val bar = inside.any { it.text() == "Search" }
                val arrow = inside.any { it.text() == "▾" && it.config.contains(SemanticsActions.OnClick) }
                if (bar && !arrow) problems += "the Search window \"${w.config[GeneralMdMarks.SearchWindow]}\" has no configuration button"
            }
        }
        return problems
    }

    /**
     * The real app, composed headless, its effects dispatched as the deployed window dispatches them: queued on the AWT
     * event thread ([eventThread], as `Dispatchers.Swing` does), never run where they are launched. `ImageComposeScene`'s
     * default, `Dispatchers.Unconfined`, started a `LaunchedEffect` inside a frame's apply step: `SearchWindow`'s
     * `scrollToItem(0)` (a new row on top of a list read at its top) measured a lazy list whose items were recomposed
     * but not yet applied, *"pending composition has not been applied"* (2026-12-19, in the full suite only, where a
     * row arrived mid-walk). The broken composition opened no window ("two windows showing rows of the same ids at
     * once"), and its uncaught error failed the next `runTest` of the JVM (`DeviceWindowsSyncTest`:
     * `UncaughtExceptionsBeforeTest`). Unconfined, a coroutine resumed after a `delay` also ran scene code on
     * `DefaultExecutor` beside the event thread, and their locks crossed (the hang of the same day).
     */
    private val eventThread = java.util.concurrent.Executor { SwingUtilities.invokeLater(it) }.asCoroutineDispatcher()

    private fun appScene() = onEdt {
        ImageComposeScene(width, height, density = Density(1f), coroutineContext = eventThread) { org.example.project.App(store = null) }
    }

    private val MENU_TOGGLE = setOf("«", "»")

    private fun Rect.overlaps(o: Rect) = minOf(right, o.right) - maxOf(left, o.left) > 0.5f && minOf(bottom, o.bottom) - maxOf(top, o.top) > 0.5f

    private fun ImageComposeScene.layerCount() = nodes().map { it.first }.distinct().size

    /** Closes every pop-up down to [base] layers. */
    private fun ImageComposeScene.closeTo(base: Int) {
        repeat(4) { if (layerCount() > base) { escape(); settle(8) } }
        if (layerCount() > base) { press(Offset(width - 3f, 3f)); settle(8) }
    }

    /** The clickable ▾ of the top layer at [b], clicked: false when it is not there. */
    private fun ImageComposeScene.clickTop(b: Rect): Boolean {
        val all = nodes()
        val top = all.maxOf { it.first }
        val node = all.firstOrNull { (l, n) -> l == top && n.boundsInWindow == b && n.config.contains(SemanticsActions.OnClick) }?.second ?: return false
        onEdt { node.config[SemanticsActions.OnClick].action?.invoke() }
        settle()
        return true
    }

    /**
     * Every ▾ and drop-down of the top layer inside [area] opened, its pop-up judged by § *caller*, and — to
     * [depth] — every ▾ of that pop-up in turn (the anomaly of 2026-12-17 was a ▾ in the pop-up of a ▾). [path] is the
     * chain of callers that opens the top layer from [base] layers: re-opened before each caller, as a user would.
     */
    private fun ImageComposeScene.callers(base: Int, path: List<Rect>, area: Rect, depth: Int, problems: MutableList<String>, seen: MutableSet<String>) {
        fun reopen(): Boolean { closeTo(base); return path.all { clickTop(it) } }
        if (!reopen()) return
        val top = nodes().maxOf { it.first }
        val at = nodes().filter { (l, n) ->
            l == top && n.text()?.endsWith("▾") == true && n.config.contains(SemanticsActions.OnClick) && n.boundsInWindow.inside(area)
        }.map { it.second.boundsInWindow to it.second.text() }
        WalkLog.say("  ".repeat(path.size + 1) + "callers in $area, top layer $top of ${layerCount()}: ${at.size}")
        for ((b, name) in at) {
            if (!seen.add("${path.size}:${b.left.toInt()},${b.top.toInt()}")) continue
            if (nodes().maxOf { it.first } != top && !reopen()) return
            val before = layerCount()
            WalkLog.say("  ".repeat(path.size + 1) + "caller \"$name\" at $b")
            val callerNode = nodes().firstOrNull { (l, n) -> l == top && n.boundsInWindow == b && n.config.contains(SemanticsActions.OnClick) }?.second ?: continue
            if (!clickTop(b)) continue
            val now = nodes()
            if (layerCount() > before) {
                val layer = now.maxOf { it.first }
                val popup = judge.surfaceOf(now, layer)
                WalkLog.say("  ".repeat(path.size + 2) + "opened layer $layer at $popup")
                examined["pop-ups of callers"] = (examined["pop-ups of callers"] ?: 0) + 1
                if (area.left == 0f && area.right == 400f && path.isEmpty()) examined["left-side menu pop-ups"] = (examined["left-side menu pop-ups"] ?: 0) + 1
                if (path.isNotEmpty()) examined["pop-ups of pop-ups"] = (examined["pop-ups of pop-ups"] ?: 0) + 1
                problems += judge.judge(now, top, b, popup, callerNode).map { "\"$name\" at $b (after ${path.size} callers): $it" }
                problems += judge.biggerThanItsList(now, layer, popup).map { "\"$name\" at $b (after ${path.size} callers): $it" }
                problems += staticProblems(now).map { "with \"$name\" open: $it" }
                if (depth > 0) callers(base, path + b, popup, depth - 1, problems, seen)
            }
            reopen()
        }
        closeTo(base)
    }

    @Test
    fun the_app_as_drawn_keeps_docs_general_md() = restoringAppSeams {
        val scene = appScene()
        val problems = ArrayList<String>()
        val walked = ArrayList<String>()
        try {
            UiContract.take()
            WalkLog.say("composed")
            scene.settle(60)
            WalkLog.say("settled")
            problems += staticProblems(scene.nodes()).map { "at start: $it" }
            val menu = scene.nodes().filter { (l, n) -> l == 0 && n.boundsInWindow.left < 60f && n.text() != null && n.boundsInWindow.top > 40f }
                .map { it.second.text()!! to it.second.boundsInWindow.center }
            val skip = setOf("Mute all sound", "Voice", "Notifications", "Look away now", "Ping this time") + (System.getProperty("omniapp.generalMdSkip") ?: "").split(",")
            val seen = HashSet<String>()
            for ((entry, at) in menu) {
                if (entry in skip) continue
                val before = scene.nodes().filter { it.second.config.contains(GeneralMdMarks.SearchWindow) }.map { it.second.boundsInWindow }.toSet()
                WalkLog.say("menu entry $entry")
                scene.press(at)
                scene.settle()
                walked += entry
                WalkLog.say("  rendered")
                val now = scene.nodes()
                problems += staticProblems(now).map { "after \"$entry\": $it" }
                WalkLog.say("  judged ${now.size} nodes")
                val opened = now.filter { it.first == 0 && it.second.config.contains(GeneralMdMarks.SearchWindow) }.map { it.second.boundsInWindow }.filter { it !in before }
                for (w in opened) scene.callers(scene.layerCount(), emptyList(), w, 1, problems, seen)
            }
            // The left-side menu's own callers (the anomaly's first ▾ is one), and the ▾ of their pop-ups.
            scene.closeTo(1)
            scene.callers(1, emptyList(), Rect(0f, 0f, 400f, height.toFloat()), 1, problems, HashSet())
            problems += UiContract.take().map { "contract: $it" }
        } finally {
            onEdt { scene.close() }
        }
        println("WALKED $walked")
        WalkLog.say("examined $examined")
        for (what in listOf("texts in windows", "texts of the app", "rows", "scrolling lists", "Search windows", "pop-ups of callers", "pop-ups of pop-ups", "left-side menu pop-ups")) {
            assertTrue((examined[what] ?: 0) > 0, "the check of $what looked at none: $examined")
        }
        val distinct = problems.distinct()
        assertTrue(distinct.isEmpty(), "${distinct.size} breaks of docs/general/window_row.md:\n" + distinct.joinToString("\n"))
    }

    /**
     * § *caller*, from a tree a row holds (its children, drawn under it one level in): the pop-up a percentage opens there hides none of
     * its caller's row, and what it hides is judged among the rows of that row's level.
     */
    @Test
    fun a_pop_up_opened_in_a_rows_tree_keeps_docs_general_md() = restoringAppSeams {
        val scene = appScene()
        try {
            scene.settle(60)
            fun drawn() = scene.nodes().filter { it.first == 0 }.map { it.second }
            fun press(node: SemanticsNode) = node.also { scene.press(it.boundsInWindow.center); scene.settle() }
            fun pressIn(row: Rect, text: String) = press(drawn().first { it.text() == text && it.boundsInWindow.inside(row) })
            // The window of the root of every tree, the left-side menu off it.
            press(drawn().first { it.text() == "Task trees" })
            press(drawn().first { it.text() == "«" })
            pressIn(drawn().first { it.config.getOrNull(org.example.project.ui.RowIdKey) == "Task/task/root" }.boundsInWindow, "▸")
            val tree = drawn().filter { it.config.getOrNull(org.example.project.ui.RowDepthKey) == 1 }.minBy { it.boundsInWindow.top }.boundsInWindow
            val caller = pressIn(tree, "100%")
            val now = scene.nodes()
            val layer = now.maxOf { it.first }
            assertTrue(layer > 0, "the percentage of the tree's row opens its weights")
            val popup = judge.surfaceOf(now, layer)
            val problems = judge.judge(now, 0, caller.boundsInWindow, popup, caller) + judge.biggerThanItsList(now, layer, popup)
            assertTrue(problems.isEmpty(), "opened from $tree, it stands at $popup:\n" + problems.joinToString("\n"))
        } finally {
            onEdt { scene.close() }
        }
    }

    private fun ImageComposeScene.secondaryPress(at: Offset) {
        val t = clock / 1_000_000L
        onEdt {
            sendPointerEvent(PointerEventType.Move, at, timeMillis = t)
            sendPointerEvent(PointerEventType.Press, at, timeMillis = t + 1, buttons = PointerButtons(isSecondaryPressed = true), button = PointerButton.Secondary)
            sendPointerEvent(PointerEventType.Release, at, timeMillis = t + 40, button = PointerButton.Secondary)
        }
    }

    private fun ImageComposeScene.drag(from: Offset, by: Offset) {
        var t = clock / 1_000_000L
        onEdt {
            sendPointerEvent(PointerEventType.Move, from, timeMillis = t)
            sendPointerEvent(PointerEventType.Press, from, timeMillis = t + 1, buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
        }
        settle(2)
        for (i in 1..10) {
            t = clock / 1_000_000L
            onEdt { sendPointerEvent(PointerEventType.Move, from + by * (i / 10f), timeMillis = t, buttons = PointerButtons(isPrimaryPressed = true)) }
            settle(1)
        }
        t = clock / 1_000_000L
        onEdt { sendPointerEvent(PointerEventType.Release, from + by, timeMillis = t, button = PointerButton.Primary) }
        settle(8)
    }

    private fun ImageComposeScene.frames(): List<SemanticsNode> = nodes().filter { (l, n) -> l == 0 && n.config.contains(GeneralMdMarks.Frame) }.map { it.second }

    private fun rowIdsUnder(all: List<SemanticsNode>, top: SemanticsNode): Set<String> =
        all.filter { n -> ancestorsOf(n).any { it.id == top.id } }.mapNotNull { it.config.getOrNull(org.example.project.ui.RowIdKey) }.toSet()

    /**
     * § types of windows (the left-side menu's button at its top right to hide or show it; the system tray a row in a
     * window), § window attributes (*"Every window is resizable and movable"*), § row attributes (*"The same row id can be
     * displayed in several search windows at the same time"*) — on the real app.
     */
    @Test
    fun the_app_s_menu_tray_and_windows_keep_docs_general_md() = restoringAppSeams {
        val scene = appScene()
        try {
            scene.settle(60)
            fun menu() = scene.nodes().filter { (l, n) -> l == 0 && n.config.contains(GeneralMdMarks.SearchWindow) && n.boundsInWindow.left < 4f && n.boundsInWindow.height > 200f }
                .maxByOrNull { it.second.boundsInWindow.height }?.second?.boundsInWindow
            fun textAt(s: String) = scene.nodes().firstOrNull { (l, n) -> l == 0 && n.text() == s }?.second?.boundsInWindow
            // The left-side menu's button at its top right hides it, and shows it again.
            val shown = assertNotNull(menu(), "the left-side menu")
            val hide = assertNotNull(textAt("«"), "its hide button")
            // Its glyph stands in the button, against the menu's border (the menu's Search window inside it, a border and a margin in).
            assertTrue(hide.left >= shown.right - 6f && hide.left - shown.right <= 24f && hide.top <= shown.top + 40f, "the button at the menu's top right: $hide, the menu $shown")
            scene.press(hide.center); scene.settle()
            assertTrue(menu() == null, "hidden by its button")
            val show = assertNotNull(textAt("»"), "the button stays to show it again")
            scene.press(show.center); scene.settle()
            assertNotNull(menu(), "shown again by its button")

            // The same row id in two windows at once: a menu entry opening a window, clicked twice (a NEW window each).
            val entries = scene.nodes().filter { (l, n) -> l == 0 && n.boundsInWindow.left < 60f && n.text() != null && n.boundsInWindow.top > 40f }
                .map { it.second.text()!! to it.second.boundsInWindow.center }
            val skip = setOf("Mute all sound", "Voice", "Notifications", "Look away now", "Ping this time")
            var shared: Set<String> = emptySet()
            for ((entry, at) in entries) {
                if (entry in skip) continue
                val before = scene.frames().map { it.id }.toSet()
                scene.press(at); scene.settle()
                val first = scene.frames().filter { it.id !in before }
                if (first.isEmpty()) continue
                scene.press(at); scene.settle()
                val both = scene.frames().filter { it.id !in before }
                if (both.size < 2) continue
                val all = scene.nodes().map { it.second }
                shared = rowIdsUnder(all, both[0]) intersect rowIdsUnder(all, both[1])
                if (shared.isNotEmpty()) break
            }
            assertTrue(shared.isNotEmpty(), "two windows showing rows of the same ids at once")

            // The system tray: a row in a window.
            val tray = scene.nodes().filter { (l, n) -> l == 0 && n.boundsInWindow.top > height - 70f && n.text() != null }
            assertTrue(tray.isNotEmpty(), "the system tray, a window open")
            for ((_, t) in tray) {
                val up = ancestorsOf(t)
                assertTrue(up.any { it.config.contains(GeneralMdMarks.SearchWindow) } && (up.any { it.config.getOrNull(ListPartKey) == ListPart.Row } || t.config.getOrNull(ListPartKey) == ListPart.Row),
                    "the tray's \"${t.text()}\" in a row of a window")
            }

            // The left-side menu and the tray: not resized by their sides, no option to show a header or sections.
            val menuAt = assertNotNull(menu(), "the menu")
            scene.drag(Offset(188f, 700f), Offset(120f, 0f)); scene.settle()
            assertTrue(menu() == menuAt, "the menu is not resized by its side: $menuAt then ${menu()}")
            fun trayWindow() = assertNotNull(
                scene.nodes().map { it.second }.filter { n -> n.config.contains(GeneralMdMarks.SearchWindow) && n.boundsInWindow.top > height - 70f }.maxByOrNull { it.boundsInWindow.width },
                "the tray's window",
            ).boundsInWindow
            val trayAt = trayWindow()
            scene.drag(Offset(700f, trayAt.top), Offset(0f, -100f)); scene.settle()
            assertTrue(trayWindow() == trayAt, "the tray is not resized by its side")
            for ((what, at) in listOf("menu" to Offset(1f, 700f), "tray" to Offset(trayAt.left + 2f, trayAt.bottom - 2f))) {
                scene.secondaryPress(at); scene.settle()
                val entries = scene.nodes().filter { it.first > 0 }.mapNotNull { it.second.text() }
                assertTrue(entries.any { it.endsWith("the search bar") }, "the background menu of the $what: $entries")
                assertTrue(entries.none { e -> listOf("the header", "the search", "the actions", "the added elements", "the section headers").any { e == "Show $it" || e == "Hide $it" } },
                    "the $what shows no header nor sections: $entries")
                scene.closeTo(1)
            }

            // Every other window is movable (by its head) and resizable (by its edge).
            val frame = scene.frames().last()
            // Where it stands, the part behind the menu included ([boundsInWindow] is what is seen of it).
            fun whole(n: SemanticsNode) = androidx.compose.ui.geometry.Rect(n.positionInWindow, androidx.compose.ui.geometry.Size(n.size.width.toFloat(), n.size.height.toFloat()))
            val was = whole(frame)
            val head = assertNotNull(scene.nodes().map { it.second }.firstOrNull { n -> n.config.contains(GeneralMdMarks.Head) && ancestorsOf(n).any { it.id == frame.id } }, "the window's head")
            scene.drag(Offset(head.boundsInWindow.left + head.boundsInWindow.width * 0.4f, head.boundsInWindow.center.y), Offset(-60f, 40f))
            val moved = whole(assertNotNull(scene.frames().firstOrNull { it.id == frame.id }, "the window, still there"))
            assertTrue(kotlin.math.abs(moved.left - (was.left - 60f)) <= 6f && kotlin.math.abs(moved.top - (was.top + 40f)) <= 6f, "moved by its head: $was -> $moved")
            scene.drag(Offset(moved.right - 2f, moved.bottom - 2f), Offset(-50f, -30f))
            val sized = whole(scene.frames().first { it.id == frame.id })
            assertTrue(sized.width < moved.width - 20f && sized.height < moved.height - 10f, "resized by its corner: $moved -> $sized")
        } finally {
            onEdt { scene.close() }
        }
    }
}

/** Progress of the walk, flushed as it goes (`-Pomniapp.generalMdLog=<file>`): where a slow or stuck walk is. */
internal object WalkLog {
    private val file = java.io.File(System.getProperty("omniapp.generalMdLog") ?: (System.getProperty("java.io.tmpdir") + "/generalmd-walk.log")).also { it.delete() }
    private val start = System.nanoTime()
    fun say(what: String) { file.appendText("${(System.nanoTime() - start) / 1_000_000} ms  $what\n") }
}
