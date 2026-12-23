package org.example.project

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import java.awt.Component
import java.awt.Point
import java.awt.Rectangle
import java.awt.Window
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.io.File
import java.io.PrintStream
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.system.exitProcess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.seconds
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.DetachedDrag
import org.example.project.ui.GeneralMdMarks
import org.example.project.ui.ListPart
import org.example.project.ui.ListPartKey
import org.example.project.ui.LocalAppWindow
import org.example.project.ui.LocalPopupDetacher
import org.example.project.ui.OptionSearchMenu
import org.example.project.ui.PopupDetacher
import org.example.project.ui.ScreenPoint
import org.example.project.ui.SearchOptions
import org.example.project.ui.TaskPickerMenu
import org.example.project.ui.TaskPickerOverlay
import org.example.project.ui.hasForeground
import org.example.project.ui.pointerOnScreen
import org.example.project.ui.workAreaAt

/**
 * `docs/general/window_row.md` § *Pop-up windows*, § *Caller* and *"Every window is resizable and movable"* **on the desktop's real windows** — the
 * menus' and the task picker's own ([org.example.project.ui.AppDropdownMenu], [TaskPickerOverlay]), which no scene draws. They open on a
 * desktop nobody sees ([UnseenDesktop]), in a JVM of their own, all of them once; each test reads its check's answer.
 */
class RealWindowPopupsTest {
    @Test fun a_drop_down_takes_the_size_of_its_rows_where_it_stands() = answerOf("sizeOfItsRows")
    @Test fun a_drop_downs_far_edges_resize_it_and_its_edge_on_its_caller_makes_it_a_window() = answerOf("edges")
    @Test fun the_task_picker_stands_at_the_pointer_as_large_as_its_rows() = answerOf("picker")
    @Test fun what_the_task_picker_opens_hangs_from_it_and_leaves_it_open() = answerOf("pickerMenus")
    @Test fun the_task_picker_is_moved_by_its_head_and_resized_by_its_edges() = answerOf("pickerByHand")

    private fun answerOf(check: String) {
        if (!UnseenDesktop.possible) return
        val said = answers
        val mine = said.substringAfter("== $check\n", "").substringBefore("\n== ")
        if (!mine.trimEnd().endsWith("OK")) fail("$check:\n${mine.ifEmpty { said }}")
    }

    private companion object {
        val answers: String by lazy { UnseenDesktop.run("org.example.project.RealWindowPopupsTestKt", emptyList(), 240.seconds) }
    }
}

/** The JVM on the unseen desktop: every check in turn (or those named after it), each with its own app window, its answer written in the file given. */
fun main(args: Array<String>) {
    UnseenDesktop.mustBeUnseen()
    val out = PrintStream(File(args[0]).outputStream(), true, Charsets.UTF_8)
    System.setOut(out)
    System.setErr(out)
    val checks: List<Pair<String, RealWindows.() -> Unit>> = listOf(
        "sizeOfItsRows" to { sizeOfItsRows() }, "edges" to { edges() }, "picker" to { picker() }, "pickerMenus" to { pickerMenus() }, "pickerByHand" to { pickerByHand() },
    )
    val asked = args.drop(1)
    for ((name, check) in checks) {
        if (asked.isNotEmpty() && name !in asked) continue
        println("== $name")
        val windows = RealWindows()
        val checked = runCatching { windows.check() }
        // The app's window closed with whatever is still open in it.
        val closed = runCatching { windows.close() }
        (checked.exceptionOrNull() ?: closed.exceptionOrNull())?.printStackTrace(out) ?: println("OK")
    }
    println("== end")
    exitProcess(0)
}

/** Real windows driven by AWT's own events, from a pointer of our own: that desktop has none. All in AWT units, on its screen. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private class RealWindows {
    private var at = Point(3, 3)
    private var pressedOn: Component? = null
    private val frame: ComposeWindow = edt { ComposeWindow() }

    init {
        pointerOnScreen = { Point(at) }
        hasForeground = { it.isFocused }
    }

    fun <T> edt(block: () -> T): T {
        var result: Result<T>? = null
        SwingUtilities.invokeAndWait { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    /** Every window of this check gone: the app's first, whose end takes down what it opened. */
    fun close() {
        edt { frame.dispose() }
        settle()
        edt { Window.getWindows().filter { it.isDisplayable }.forEach { runCatching { it.dispose() }.onFailure { e -> println("left open: $it ($e)") } } }
    }

    /** The app's window, [content] drawn in it in a row. */
    fun app(bounds: Rectangle, detacher: PopupDetacher?, content: @Composable () -> Unit) {
        edt {
            frame.bounds = bounds
            frame.setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalPopupDetacher provides detacher, LocalAppWindow provides frame) { InARow { Box(Modifier.fillMaxSize()) { content() } } }
                }
            }
            frame.isVisible = true
            frame.toFront()
        }
        settle()
    }

    /** Until every window has stood still for a while: its bounds the same, however long they took to come. */
    fun settle() {
        var before = emptyList<Rectangle>()
        var still = 0
        repeat(80) {
            Thread.sleep(50)
            val now = edt { Window.getWindows().filter { it.isShowing }.map { it.bounds } }
            still = if (now == before) still + 1 else 0
            before = now
            // Longer than a pop-up settles for ([org.example.project.ui.POPUP_SETTLES]).
            if (still >= 14) return
        }
        fail("windows that never stand still: $before")
    }

    /** What stands on the screen besides the app's window, a window after the one it hangs from. */
    fun popups(): List<Window> = edt { Window.getWindows().filter { it.isShowing && it !== frame && it.x > -10_000 && it.width > 2 }.sortedBy { w -> generateSequence(w) { it.owner }.count() } }

    fun popup(): Window = popups().singleOrNull() ?: fail("one pop-up, not ${popups().map { it.bounds }}")

    fun boundsOf(window: Window): Rectangle = edt { Rectangle(window.bounds) }

    @Suppress("UNCHECKED_CAST")
    private fun ownersOf(window: Window): Collection<SemanticsOwner> {
        val panel = window.javaClass.declaredFields.first { it.name == "composePanel" }.also { it.isAccessible = true }.get(window)
        val owners = panel.javaClass.methods.firstOrNull { it.name == "getSemanticsOwners" } ?: error("no semantics in ${panel.javaClass}")
        return owners.also { it.isAccessible = true }.invoke(panel) as Collection<SemanticsOwner>
    }

    fun nodes(window: Window): List<SemanticsNode> = edt { ownersOf(window).flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }

    fun textOf(node: SemanticsNode): String? = node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }

    fun scaleOf(window: Window): Double = window.graphicsConfiguration.defaultTransform.scaleX

    /** Where [node] is drawn in [window], on the screen. */
    fun onScreen(window: Window, node: SemanticsNode): Rectangle = edt {
        val s = scaleOf(window)
        val b = node.boundsInWindow
        Rectangle(window.x + (b.left / s).toInt(), window.y + (b.top / s).toInt(), (b.width / s).toInt(), (b.height / s).toInt())
    }

    /** § *Pop-up windows*: as large as what it holds — nothing of it cut, and nothing but its margins under its last row. */
    fun assertAsLargeAsItsRows(window: Window, said: String): Rectangle {
        val bounds = boundsOf(window)
        val nodes = nodes(window)
        val s = scaleOf(window)
        val surface = nodes.first { it.config.contains(GeneralMdMarks.SearchWindow) }.size
        assertTrue(abs(surface.width / s - bounds.width) <= 2 && abs(surface.height / s - bounds.height) <= 2, "$said: what it holds is ${surface.width / s} x ${surface.height / s}, its window $bounds")
        val last = nodes.filter { it.config.getOrNull(ListPartKey) == ListPart.Row && it.boundsInWindow.height > 0f }.maxOfOrNull { it.boundsInWindow.bottom } ?: fail("$said: it lists no row")
        assertTrue(bounds.height - last / s <= 24, "$said: ${bounds.height - last / s} under its last row, in $bounds")
        return bounds
    }

    fun widthOfWhatItHolds(window: Window): Int = (nodes(window).first { it.config.contains(GeneralMdMarks.SearchWindow) }.size.width / scaleOf(window)).toInt()

    /** Which window has the keyboard, and which the app thinks is active. */
    fun keyboard(): String = edt {
        val f = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
        "focused ${f.focusedWindow?.bounds}, active ${f.activeWindow?.bounds}"
    }

    fun setText(window: Window, text: String) {
        val field = nodes(window).last { it.config.contains(SemanticsActions.SetText) && it.boundsInWindow.height > 0f }
        edt { field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(text)) }
        settle()
    }

    // --- The pointer --------------------------------------------------------------------------------------

    private fun send(on: Component, id: Int, button: Int, modifiers: Int) = edt {
        val o = on.locationOnScreen
        on.dispatchEvent(MouseEvent(on, id, System.currentTimeMillis(), modifiers, at.x - o.x, at.y - o.y, at.x, at.y, 1, false, button))
    }

    /** What the pointer is over: in the window above the others there — the picker above the app's, one above what it hangs from. */
    private fun under(p: Point): Pair<Window, Component>? = edt {
        fun chain(w: Window) = generateSequence(w) { it.owner }
        val window = Window.getWindows().filter { it.isShowing && it.bounds.contains(p) }
            .maxWithOrNull(compareBy({ w -> chain(w).any { it.isAlwaysOnTop } }, { w -> chain(w).count() })) ?: return@edt null
        val deepest = SwingUtilities.getDeepestComponentAt(window, p.x - window.locationOnScreen.x, p.y - window.locationOnScreen.y) ?: return@edt null
        window to (generateSequence(deepest) { it.parent }.firstOrNull { it.mouseListeners.isNotEmpty() } ?: deepest)
    }

    fun moveTo(p: Point) {
        at = Point(p)
        val held = pressedOn
        if (held != null) send(held, MouseEvent.MOUSE_DRAGGED, MouseEvent.NOBUTTON, InputEvent.BUTTON1_DOWN_MASK)
        else under(p)?.let { send(it.second, MouseEvent.MOUSE_MOVED, MouseEvent.NOBUTTON, 0) }
        Thread.sleep(20)
    }

    fun press(p: Point, button: Int = MouseEvent.BUTTON1) {
        moveTo(p)
        val (window, on) = under(p) ?: fail("nothing at $p")
        // A press brings the window forward and gives it the keyboard first, as Windows does.
        if (edt { !window.isFocused && window.focusableWindowState }) {
            edt { window.toFront(); window.requestFocus() }
            Thread.sleep(150)
        }
        pressedOn = on
        send(on, MouseEvent.MOUSE_PRESSED, button, if (button == MouseEvent.BUTTON1) InputEvent.BUTTON1_DOWN_MASK else InputEvent.BUTTON3_DOWN_MASK)
        Thread.sleep(30)
    }

    fun release(button: Int = MouseEvent.BUTTON1) {
        pressedOn?.let { send(it, MouseEvent.MOUSE_RELEASED, button, 0) }
        pressedOn = null
    }

    fun click(p: Point, button: Int = MouseEvent.BUTTON1) {
        press(p, button)
        release(button)
        settle()
    }

    fun drag(from: Point, dx: Int, dy: Int) {
        press(from)
        for (step in 1..12) moveTo(Point(from.x + dx * step / 12, from.y + dy * step / 12))
        release()
        settle()
    }
}

private fun Rectangle.edge(which: Edge): Point = when (which) {
    Edge.Left -> Point(x + 2, y + height / 2)
    Edge.Right -> Point(x + width - 3, y + height / 2)
    Edge.Top -> Point(x + width / 2, y + 2)
    Edge.Bottom -> Point(x + width / 2, y + height - 3)
}

private enum class Edge { Left, Top, Right, Bottom }

private fun Rectangle.right() = x + width
private fun Rectangle.bottom() = y + height

/** The edges of [popup] on [caller]. */
private fun stuck(popup: Rectangle, caller: Rectangle): Set<Edge> = buildSet {
    fun near(a: Int, b: Int) = abs(a - b) <= 1
    val acrossX = popup.x <= caller.right() && caller.x <= popup.right()
    val acrossY = popup.y <= caller.bottom() && caller.y <= popup.bottom()
    if (acrossY && near(popup.x, caller.right())) add(Edge.Left)
    if (acrossY && near(popup.right(), caller.x)) add(Edge.Right)
    if (acrossX && near(popup.y, caller.bottom())) add(Edge.Top)
    if (acrossX && near(popup.bottom(), caller.y)) add(Edge.Bottom)
}

/** Where [edge] of this stands. */
private operator fun Rectangle.get(edge: Edge): Int = when (edge) {
    Edge.Left -> x
    Edge.Right -> right()
    Edge.Top -> y
    Edge.Bottom -> bottom()
}

// --- The checks ------------------------------------------------------------------------------------------

private class DropDown(val windows: RealWindows) {
    val names = mutableStateOf(listOf("Apple", "Banana", "Cherry"))
    val open = mutableStateOf(true)
    var became = 0
    private val made = { became++; DetachedDrag({}, {}) }

    init {
        windows.app(
            Rectangle(120, 40, 1100, 700),
            PopupDetacher(canDetach = { false }, detach = { _, _, _, _ -> made() }, detachSearch = { _, _, _, _, _ -> made() }, detachGiven = { _, _, _, _, _, _ -> made() }),
        ) {
            Box(Modifier.offset(420.dp, 200.dp).size(200.dp, 30.dp)) {
                OptionSearchMenu(
                    "real windows", open = open.value, onDismiss = { open.value = false },
                    options = SearchOptions(names.value.map { it to it }, checked = null, onClick = {}),
                )
            }
        }
    }

    /** The field it hangs from, on the screen. */
    val caller: Rectangle = windows.edt {
        val pane = (Window.getWindows().first { it is ComposeWindow && it.isShowing } as ComposeWindow).contentPane.locationOnScreen
        Rectangle(pane.x + 420, pane.y + 200, 200, 30)
    }

    fun lists(count: Int) {
        windows.edt { names.value = (1..count).map { "Row $it" } }
        windows.settle()
    }
}

private fun RealWindows.sizeOfItsRows() {
    val menu = DropDown(this)
    val window = popup()
    var at = assertAsLargeAsItsRows(window, "opened with 3 rows")
    val on = stuck(at, menu.caller).singleOrNull() ?: fail("stuck to its caller ${menu.caller} by one edge: $at")
    println("caller ${menu.caller}, opened $at, on it by its $on")
    for (count in listOf(2, 8, 1, 5)) {
        val before = at
        menu.lists(count)
        at = assertAsLargeAsItsRows(window, "$count rows")
        println("$count rows: $at")
        assertEquals(before.width, at.width)
        assertEquals(before[on], at[on], "$count rows: its edge on its caller stays, $before -> $at")
        // It does not move — but by as little as it must where, grown or shrunk from there, it would no longer be on its caller.
        val asLittle = at.bottom() == menu.caller.bottom() || at.y == menu.caller.y || at.right() == menu.caller.right() || at.x == menu.caller.x
        assertTrue(before.location == at.location || before.bottom() == at.bottom() && before.right() == at.right() || asLittle, "$count rows: it does not move, $before -> $at")
        assertTrue(on in stuck(at, menu.caller), "$count rows: on its caller still, $at")
    }
    menu.lists(200)
    val most = boundsOf(window)
    println("200 rows: $most")
    assertTrue(most.height > at.height && most.height <= 420, "200 rows: it scrolls past the most a list opens at, $most")
    assertTrue(on in stuck(most, menu.caller) && !most.intersects(menu.caller), "200 rows: on its caller, never over it, $most")
    menu.lists(5)
    assertEquals(at, assertAsLargeAsItsRows(window, "5 rows again"), "as with 5 rows before")
    assertTrue(menu.open.value, "open all along")
}

private fun RealWindows.edges() {
    val menu = DropDown(this)
    val window = popup()
    menu.lists(8)
    val start = assertAsLargeAsItsRows(window, "8 rows")
    val on = stuck(start, menu.caller).single()
    var at = start
    // Its two edges across the one on its caller, then the far one: each moves alone, by the drag.
    val far = when (on) { Edge.Left -> Edge.Right; Edge.Right -> Edge.Left; Edge.Top -> Edge.Bottom; Edge.Bottom -> Edge.Top }
    println("8 rows: $start, on its caller by its $on")
    for (edge in Edge.entries.filter { it != on }.sortedBy { it == far }) {
        val before = at
        val sideways = edge == Edge.Left || edge == Edge.Right
        // Inwards: smaller, whatever it lists.
        val inwards = if (edge == Edge.Left || edge == Edge.Top) 60 else -60
        drag(before.edge(edge), if (sideways) inwards else 0, if (sideways) 0 else inwards)
        at = boundsOf(window)
        println("its $edge 60 inwards: $at")
        assertTrue(abs(at[edge] - (before[edge] + inwards)) <= 1, "its $edge 60 inwards: $before -> $at")
        for (other in Edge.entries.filter { it != edge }) assertTrue(abs(at[other] - before[other]) <= 1, "its $other stays as its $edge is dragged: $before -> $at")
        assertEquals(at.width, widthOfWhatItHolds(window), "what it shows is as wide as it: its $edge 60 inwards")
        // Outwards: wider as asked; taller, never than its rows.
        drag(at.edge(edge), if (sideways) -inwards * 2 else 0, if (sideways) 0 else -inwards * 6)
        val larger = assertAsLargeAsItsRows(window, "its $edge outwards")
        println("then outwards: $larger")
        if (sideways) assertTrue(abs(larger.width - (before.width + 60)) <= 2, "its $edge 120 outwards: $at -> $larger")
        else assertTrue(abs(larger.height - before.height) <= 2, "never taller than its rows: $at -> $larger")
        for (other in Edge.entries.filter { it != edge }) assertTrue(abs(larger[other] - at[other]) <= 1, "its $other stays as its $edge is dragged: $at -> $larger")
        at = larger
    }
    // Resized by hand, it still follows its rows.
    menu.lists(3)
    val fewer = assertAsLargeAsItsRows(window, "3 rows, resized by hand before")
    println("3 rows: $fewer")
    assertEquals(at.width, fewer.width, "as wide as the hand made it")
    assertEquals(0, menu.became, "a pop-up all along")
    // Its edge on its caller: a window of the app.
    if (on !in stuck(fewer, menu.caller)) return
    val out = if (on == Edge.Left || on == Edge.Top) 40 else -40
    val sideways = on == Edge.Left || on == Edge.Right
    drag(fewer.edge(on), if (sideways) out else 0, if (sideways) 0 else out)
    assertEquals(1, menu.became, "its edge on its caller dragged: it became a window")
    assertTrue(!menu.open.value || popups().isEmpty(), "and is no pop-up any more")
}

private class RealPicker(val windows: RealWindows, val struckAt: Point = Point(700, 420)) {
    /** Open until it is dismissed, as the app keeps it. */
    private val open = mutableStateOf(true)
    val dismissed: Boolean get() = windows.edt { !open.value }
    private val dismiss = { open.value = false }
    private val tasks = listOf("Gardening", "Garage", "Piano", "Cooking").fold(SchedulerState.empty()) { state, title ->
        SchedulerReducer.reduce(state, SchedulerIntent.SetCellTitle(state.lists[state.rootListId]!!.cellIds.last(), title))
    }

    init {
        // The app's window stands apart from it: the picker is over another application.
        windows.app(Rectangle(20, 20, 500, 300), detacher = null) {
            if (open.value) TaskPickerOverlay(ScreenPoint(struckAt.x, struckAt.y), onDismiss = dismiss) {
                TaskPickerMenu(tasks, nowMillis = 0L, restrictionNowMillis = 0L, onPick = {}, onDismiss = dismiss)
            }
        }
    }

    val window: Window = windows.popup()
}

private fun RealWindows.picker() {
    val picker = RealPicker(this)
    val opened = assertAsLargeAsItsRows(picker.window, "the picker opened")
    println("struck at ${picker.struckAt}: $opened")
    val screen = workAreaAt(ScreenPoint(picker.struckAt.x, picker.struckAt.y))!!
    assertTrue(screen.contains(opened), "whole on its screen $screen: $opened")
    val point = Rectangle(picker.struckAt.x, picker.struckAt.y, 0, 0)
    assertTrue(stuck(opened, point).isNotEmpty(), "against the pointer: $opened")
    for ((typed, said) in listOf("Ga" to "two titles", "zz" to "no title", "" to "every title")) {
        setText(picker.window, typed)
        val at = assertAsLargeAsItsRows(picker.window, "\"$typed\" typed")
        println("$said: $at")
        assertEquals(opened.x to opened.width, at.x to at.width)
        assertTrue(at.y == opened.y || at.bottom() == opened.bottom(), "$said: it does not move, $opened -> $at")
        assertTrue(stuck(at, point).isNotEmpty(), "$said: against the pointer still, $at")
    }
    assertEquals(opened, boundsOf(picker.window), "nothing typed again: as it opened")
    assertTrue(!picker.dismissed, "open all along")
}

private fun RealWindows.pickerMenus() {
    val picker = RealPicker(this)
    val at = boundsOf(picker.window)
    // Its ▾: its configuration window, hung from the picker's.
    val arrow = nodes(picker.window).filter { textOf(it)?.endsWith("▾") == true && it.boundsInWindow.width > 0f }.minByOrNull { it.boundsInWindow.top } ?: fail("no ▾ in ${nodes(picker.window).mapNotNull(::textOf)}")
    val arrowAt = onScreen(picker.window, arrow)
    val onArrow = Point(arrowAt.centerX.toInt(), arrowAt.centerY.toInt())
    click(onArrow)
    val menu = popups().firstOrNull { it !== picker.window } ?: fail("its ▾ at $arrowAt opened nothing: ${popups().map { it.bounds }}, dismissed ${picker.dismissed}")
    val menuAt = boundsOf(menu)
    println("the picker $at, its ▾ $arrowAt, what it opened $menuAt")
    assertTrue(menu.owner === picker.window, "it hangs from the picker's window, not ${menu.owner}")
    assertTrue(stuck(menuAt, at).isNotEmpty() || menuAt.intersects(Rectangle(at.x - 2, at.y - 2, at.width + 4, at.height + 4)), "beside its ▾: $menuAt from $at")
    val screen = workAreaAt(ScreenPoint(menuAt.x + 1, menuAt.y + 1))!!
    assertTrue(screen.contains(menuAt), "whole on the screen, not held in the app's window: $menuAt in $screen")
    assertTrue(!picker.dismissed, "the picker is there still")
    println("with it open: ${keyboard()}")
    // A press in the picker closes it, the picker staying.
    val title = nodes(picker.window).first { textOf(it) == "Choose the task to do now" }.let { onScreen(picker.window, it) }
    click(Point(title.x + 20, title.centerY.toInt()))
    println("a press in the picker: ${keyboard()}")
    assertEquals(listOf(at), popups().map(::boundsOf), "its ▾'s window closed by a press in it")
    // A right-click on its margin: its window's menu.
    click(Point(at.right() - 3, at.y + at.height / 2), MouseEvent.BUTTON3)
    val right = popups().firstOrNull { it !== picker.window } ?: fail("a right-click on its margin opened nothing, dismissed ${picker.dismissed}")
    println("its right-click menu ${boundsOf(right)}: ${nodes(right).mapNotNull(::textOf)}")
    assertTrue(right.owner === picker.window)
    assertTrue(!picker.dismissed, "the picker is there still")
    click(Point(title.x + 20, title.centerY.toInt()))
    assertEquals(listOf(at), popups().map(::boundsOf), "its right-click menu closed by a press in it")
    // The keyboard gone to another window than its own: it leaves, with what it had open.
    click(onArrow)
    assertEquals(2, popups().size, "its ▾'s window open again")
    edt { Window.getWindows().first { it is ComposeWindow && it !== picker.window && it.isShowing }.let { it.toFront(); it.requestFocus() } }
    settle()
    assertTrue(picker.dismissed, "the keyboard elsewhere closes it")
    assertEquals(emptyList(), popups(), "and what hung from it")
}

private fun RealWindows.pickerByHand() {
    val picker = RealPicker(this)
    val opened = boundsOf(picker.window)
    // Its header, shown from its right-click menu as any window's.
    click(Point(opened.right() - 3, opened.y + opened.height / 2), MouseEvent.BUTTON3)
    val menu = popups().first { it !== picker.window }
    val show = nodes(menu).firstOrNull { textOf(it) == "Show the header" } ?: fail("no \"Show the header\" in ${nodes(menu).mapNotNull(::textOf)}")
    val showAt = onScreen(menu, show)
    click(Point(showAt.centerX.toInt(), showAt.centerY.toInt()))
    // Its menu stays open after a choice: closed by a press in the picker, under its list's first row's texts.
    val title = nodes(picker.window).first { textOf(it) == "Choose the task to do now" }.let { onScreen(picker.window, it) }
    click(listOf(Point(title.x + 20, title.centerY.toInt()), Point(opened.x + 20, opened.bottom() - 12)).first { !boundsOf(menu).contains(it) })
    assertEquals(1, popups().size, "its menu closed")
    val head = nodes(picker.window).firstOrNull { it.config.contains(GeneralMdMarks.Head) } ?: fail("no header shown: ${nodes(picker.window).mapNotNull(::textOf)}")
    val withHead = boundsOf(picker.window)
    val headAt = onScreen(picker.window, head)
    println("opened $opened, with its header $withHead (the header $headAt)")
    // Moved by it: by as much as the pointer, never off its screen, and it stays there as its rows change.
    fun held() = boundsOf(picker.window).let { Point(it.x + 150, it.y + headAt.y - withHead.y + headAt.height / 2) }
    drag(held(), -700, -300)
    val cornered = boundsOf(picker.window)
    println("moved past the corner of its screen: $cornered")
    val screen = workAreaAt(ScreenPoint(opened.x, opened.y))!!
    assertEquals(Rectangle(screen.x, screen.y, withHead.width, withHead.height), cornered)
    drag(held(), 330, 70)
    val moved = boundsOf(picker.window)
    println("moved by its header: $moved")
    assertEquals(Rectangle(cornered.x + 330, cornered.y + 70, withHead.width, withHead.height), moved)
    setText(picker.window, "zz")
    val fewer = assertAsLargeAsItsRows(picker.window, "moved, no title suggested")
    println("no title suggested: $fewer")
    assertEquals(moved.location, fewer.location, "where it was left")
    assertTrue(fewer.height < moved.height)
    // Its edges, each alone.
    drag(fewer.edge(Edge.Left), -70, 0)
    val wider = boundsOf(picker.window)
    println("its left edge 70 outwards: $wider")
    assertEquals(Rectangle(fewer.x - 70, fewer.y, fewer.width + 70, fewer.height), wider)
    drag(wider.edge(Edge.Top), 0, 50)
    val shorter = boundsOf(picker.window)
    println("its top edge 50 inwards: $shorter")
    assertEquals(Rectangle(wider.x, wider.y + 50, wider.width, wider.height - 50), shorter)
    drag(shorter.edge(Edge.Bottom), 0, 200)
    val longer = boundsOf(picker.window)
    println("its bottom edge 200 outwards: $longer")
    assertEquals(wider.height, longer.height, "never taller than its rows")
    assertEquals(shorter.y, longer.y)
    assertTrue(!picker.dismissed, "open all along")
}
