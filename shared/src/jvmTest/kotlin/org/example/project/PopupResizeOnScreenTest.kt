package org.example.project

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.unit.dp
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Window
import java.awt.event.InputEvent
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertTrue
import org.example.project.ui.DetachedDrag
import org.example.project.ui.LocalPopupDetacher
import org.example.project.ui.OptionSearchMenu
import org.example.project.ui.PopupDetacher
import org.example.project.ui.SearchOptions

/**
 * `docs/general/window_row.md`: *"Every window is resizable and movable"* — **on a real screen**: a drop-down's menu window (its own
 * OS window, `MenuSession`) dragged by its far edge is resized where it stands, its edge on its caller staying — never taller than
 * its list (§ *Pop-up windows*); dragged by that edge, it becomes a window ([PopupDetacher]) and the menu goes. It TAKES THE
 * SCREEN: it runs only in `./gradlew :shared:popupScreenCheck` (`-Domniapp.screenTests=true`), never in `jvmTest`.
 * [RealWindowPopupsTest] checks more of the same windows where nobody sees them; this one has the real mouse.
 */
class PopupResizeOnScreenTest {
    private fun edt(block: () -> Unit) = SwingUtilities.invokeAndWait(block)

    @Test
    fun a_menu_windows_far_edge_resizes_it_and_its_stuck_edge_makes_it_a_window() {
        if (System.getProperty("omniapp.screenTests") != "true") return
        var detached = 0
        val detacher = PopupDetacher(
            canDetach = { false },
            detach = { _, _, _, _ -> DetachedDrag({}, {}) },
            detachSearch = { _, _, _, _, _ -> detached++; DetachedDrag({}, {}) },
            detachGiven = { _, _, _, _, _, _ -> detached++; DetachedDrag({}, {}) },
        )
        val open = mutableStateOf(true)
        val picked = java.util.concurrent.CopyOnWriteArrayList<String>()
        lateinit var frame: ComposeWindow
        edt {
            frame = ComposeWindow().apply {
                title = "popup resize check"
                setSize(1000, 800)
                setLocation(100, 100)
                setContent {
                    MaterialTheme {
                        CompositionLocalProvider(LocalPopupDetacher provides detacher, org.example.project.ui.LocalAppWindow provides this@apply) {
                            InARow {
                                Box(Modifier.fillMaxSize()) {
                                    Box(Modifier.offset(150.dp, 120.dp).size(200.dp, 30.dp)) {
                                        OptionSearchMenu(
                                            "resize check", open = open.value, onDismiss = { open.value = false },
                                            options = SearchOptions(listOf("a" to "Apple", "b" to "Banana", "c" to "Cherry"), checked = null, onClick = { picked += it }),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                isAlwaysOnTop = true
                isVisible = true
                toFront()
            }
        }
        val robot = Robot().apply { autoDelay = 15 }
        fun menu(): Window? {
            var found: Window? = null
            edt { found = Window.getWindows().firstOrNull { it.isShowing && it !== frame && it.width > 100 && it.height > 60 } }
            return found
        }
        fun bounds(w: Window): Rectangle { var r = Rectangle(); edt { r = Rectangle(w.bounds) }; return r }
        fun drag(fromX: Int, fromY: Int, dx: Int, dy: Int) {
            robot.mouseMove(fromX, fromY)
            robot.delay(300)
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
            for (step in 1..12) robot.mouseMove(fromX + dx * step / 12, fromY + dy * step / 12)
            robot.delay(200)
            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
            robot.delay(800)
        }
        try {
            robot.delay(2500)
            val window = menu() ?: run {
                var all = ""
                edt { all = Window.getWindows().joinToString { "${it.javaClass.simpleName} showing=${it.isShowing} ${it.bounds}" } }
                error("the drop-down opened no menu window: $all")
            }
            val before = bounds(window)
            var anchor = Rectangle()
            edt { val o = frame.contentPane.locationOnScreen; anchor = Rectangle(o.x + 150, o.y + 120, 200, 30) }
            println("[screen] anchor=$anchor menu=$before")
            // A press reaches it: a click on its middle row picks it.
            robot.mouseMove(before.x + before.width / 2, before.y + before.height / 2); robot.delay(300)
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.delay(60); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); robot.delay(600)
            println("[screen] clicked middle: picked=$picked showing=${window.isShowing} bounds=${bounds(window)}")
            // The edge on the caller, and the far edge opposite it.
            val below = kotlin.math.abs(before.y - (anchor.y + anchor.height)) <= 3
            val above = kotlin.math.abs(before.y + before.height - anchor.y) <= 3
            val right = kotlin.math.abs(before.x - (anchor.x + anchor.width)) <= 3
            val left = kotlin.math.abs(before.x + before.width - anchor.x) <= 3
            assertTrue(below || above || right || left, "the menu stands against its caller: $anchor, $before")
            // Far edge, the stuck one staying: 60 wider, or 60 shorter — it shows its whole list already, and is never taller. Its strip
            // is a few pixels inside the window (its surface's border).
            var inset = 0
            for (tried in listOf(2, 4, 6, 8, 10, 12)) {
                inset = tried
                when {
                    below -> drag(before.x + before.width / 2, before.y + before.height - inset, 0, -60)
                    above -> drag(before.x + before.width / 2, before.y + inset, 0, 60)
                    right -> drag(before.x + before.width - inset, before.y + before.height / 2, 60, 0)
                    else -> drag(before.x + inset, before.y + before.height / 2, -60, 0)
                }
                println("[screen] inset $tried: ${bounds(window)}")
                if (bounds(window) != before || !window.isShowing) break
            }
            val resized = bounds(window)
            println("[screen] after far edge: $resized")
            assertTrue(window.isShowing, "a pop-up still")
            assertTrue(detached == 0, "not made a window by its far edge")
            if (below || above) {
                assertTrue(resized.height in before.height - 75..before.height - 45, "60 px shorter: $before -> $resized")
                assertTrue(if (below) resized.y == before.y else resized.y + resized.height == before.y + before.height, "its edge on the caller stayed: $before -> $resized")
            } else {
                assertTrue(resized.width in before.width + 45..before.width + 75, "60 px wider: $before -> $resized")
                assertTrue(if (right) resized.x == before.x else resized.x + resized.width == before.x + before.width, "its edge on the caller stayed: $before -> $resized")
            }
            // Its edge on the caller: a window, the menu gone.
            when {
                below -> drag(resized.x + resized.width / 2, resized.y + inset, 0, -40)
                above -> drag(resized.x + resized.width / 2, resized.y + resized.height - inset, 0, 40)
                right -> drag(resized.x + inset, resized.y + resized.height / 2, -40, 0)
                else -> drag(resized.x + resized.width - inset, resized.y + resized.height / 2, 40, 0)
            }
            println("[screen] after stuck edge: detached=$detached open=${open.value} showing=${window.isShowing}")
            assertTrue(detached == 1, "its edge on its caller made it a window")
            assertTrue(!open.value || !window.isShowing, "and the menu is gone")
        } finally {
            edt { frame.dispose() }
        }
    }
}
