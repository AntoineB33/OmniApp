package org.example.project.ui

import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import java.awt.Window

/**
 * docs/general/window_row.md § *Characteristics of some windows*: *"The info bubble: it is the only window that can't be touched or
 * hovered over. If the info bubble is too slow to follow the mouse, and the mouse reaches it, the clicks and hovering
 * behave like the info bubble doesn't exist."* — **a window the pointer goes through**: Windows gives its moves, its clicks
 * and its wheel to whatever is under it. Elsewhere nothing is done: the bubble steps from under the pointer
 * ([HoverBubbleWindow]).
 */
internal object ClickThrough {
    private val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows")

    /** Makes [window] one, for good. Its native window is created if it has none yet; it is not shown. */
    fun apply(window: Window) {
        if (!isWindows) return
        runCatching {
            if (!window.isDisplayable) window.addNotify()
            val user32 = User32.INSTANCE
            val hwnd = WinDef.HWND(Native.getWindowPointer(window))
            val style = user32.GetWindowLong(hwnd, WinUser.GWL_EXSTYLE)
            // Transparent to the pointer only as a layered window, which is drawn only once its opacity is said.
            user32.SetWindowLong(hwnd, WinUser.GWL_EXSTYLE, style or WinUser.WS_EX_LAYERED or WinUser.WS_EX_TRANSPARENT)
            user32.SetLayeredWindowAttributes(hwnd, 0, 255.toByte(), WinUser.LWA_ALPHA)
        }
    }
}
