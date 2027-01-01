package org.example.project

import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.window.Window
import org.example.project.scheduler.platform.DesktopAppWindow
import androidx.compose.ui.window.application
import org.example.project.perf.Perf
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.persistence.WindowPlacementStore
import org.example.project.scheduler.persistence.createDefaultSchedulerStore
import org.example.project.ui.KeepAppWindowPlacement
import org.example.project.ui.rememberPersistedAppWindow

/**
 * The `omniapp.break.<name>.*` property prefix of each screen break, by its stable [ScreenBreak.key]. The
 * property names are readable rather than key-shaped (`pose5`, not `5min_break`) because they are typed by
 * hand into `/scripts` launchers.
 */
private val BREAK_PROPERTY_PREFIXES: List<Pair<String, String>> = listOf(
    SchedulerDomain.LOOK_AWAY_KEY to "omniapp.break.lookAway",
    SchedulerDomain.FIVE_MIN_BREAK_KEY to "omniapp.break.pose5",
    SchedulerDomain.FIFTEEN_MIN_BREAK_KEY to "omniapp.break.pose15",
)

/** Reads one break's two debug timing properties; absent/unparsable ones stay `null` (production). */
private fun screenBreakOverrideFrom(prefix: String): ScreenBreakOverride = ScreenBreakOverride(
    durationMillis = System.getProperty("$prefix.durationMs")?.toLongOrNull(),
    intervalMillis = System.getProperty("$prefix.intervalMs")?.toLongOrNull(),
)

fun main(arguments: Array<String>) {
    // Opened by the task that opens it again after the sleep, before anything reads where the state is.
    if (!org.example.project.scheduler.platform.DesktopReopen.begin(arguments)) return
    // Debug tooling (time simulation) is off unless the `omniapp.timeSim` property is set. The dev `run`
    // task sets it (defaulting true); the packaged release never does, so it ships without the debug panel.
    DebugFlags.TIME_SIMULATION = System.getProperty("omniapp.timeSim").toBoolean()
    // The performance recorder + overlay (`-Pomniapp.perf=true`, or scripts/perf-profile.bat). Independent
    // of the time simulation on purpose: what is worth profiling is the app on the REAL clock against the
    // real account, and an accelerated now-line inflates every per-tick cost. Never set by the release, so
    // the packaged build pays only one static boolean read per instrumented site.
    DebugFlags.PERF = System.getProperty("omniapp.perf").toBoolean()
    Perf.enabled = DebugFlags.PERF
    // Debug fast-break override (for testing the pause-cue voice message, and for watching the break rules on
    // an accelerated calendar): retime a screen break with `-Pomniapp.break.<lookAway|pose5|pose15>.durationMs`
    // (its drawn length) and `.intervalMs` (its recurrence bar). ALL THREE BREAKS are tweakable and
    // independent; an absent property leaves that rule at its production value. Never set by the release.
    // The unprefixed `-Pomniapp.break{Duration,Interval}Ms` pair is the older 5-min-pose-only spelling, still
    // honored (account2-open-fast-break.bat and the Android deploys pass it); it is read FIRST so an explicit
    // `omniapp.break.pose5.*` wins on the rare launch that passes both.
    System.getProperty("omniapp.breakDurationMs")?.toLongOrNull()?.let { DebugFlags.breakDurationMillisOverride = it }
    System.getProperty("omniapp.breakIntervalMs")?.toLongOrNull()?.let { DebugFlags.breakIntervalMillisOverride = it }
    BREAK_PROPERTY_PREFIXES.forEach { (key, prefix) ->
        DebugFlags.mergeScreenBreakOverride(key, screenBreakOverrideFrom(prefix))
    }
    // Opened once, before the window: the window's own placement is read from it, and the app runs on it.
    val store = createDefaultSchedulerStore()
    // User rule 2026-10-15: every action on the computer, recorded to the second beside the state, for the calendar windows
    // that show them (`InputActivity`). Fed by the global-hotkey claim's hooks once the app installs them.
    org.example.project.scheduler.platform.InputActivityRecorder.start(
        org.example.project.scheduler.persistence.stateDirectory(),
    )
    application {
        // The app's own window comes back where, and as big as, it was left (local-only, like its windows).
        val appWindow = rememberPersistedAppWindow(store as? WindowPlacementStore)
        val keyFallback = androidx.compose.runtime.remember { AppKeyFallback() }
        Window(
            onCloseRequest = ::exitApplication,
            title = "OmniApp",
            state = appWindow.state,
            onPreviewKeyEvent = { keyFallback.onKey(it) },
        ) {
            KeepAppWindowPlacement(appWindow)
            // PRD §11: a click on a notification brings this window to the front, out of the taskbar if it was
            // minimized. Windows refuses a plain `toFront` to a process that is not in the foreground, so the window
            // is put on top for an instant first — the usual way an app answers its own notification there.
            val awtWindow = window
            // A menu is a window of its own on the desktop: this window's is made ahead, so the first right-click
            // does not wait for it (`AppDropdownMenu.jvm.kt`).
            androidx.compose.runtime.LaunchedEffect(awtWindow) { org.example.project.ui.warmMenuWindows(awtWindow) }
            DisposableEffect(awtWindow) {
                // Sleep time (user 2027-01-01) closes the app as its window's own button does.
                org.example.project.scheduler.platform.DesktopAppClose.close = { java.awt.EventQueue.invokeLater { exitApplication() } }
                DesktopAppWindow.bringToFront = {
                    java.awt.EventQueue.invokeLater {
                        appWindow.state.isMinimized = false
                        awtWindow.isAlwaysOnTop = true
                        awtWindow.toFront()
                        awtWindow.isAlwaysOnTop = false
                        awtWindow.requestFocus()
                        // …and the keyboard with it: a chord mapped to a window is struck from another application.
                        DesktopAppWindow.takeForeground(awtWindow)
                    }
                }
                onDispose { DesktopAppWindow.bringToFront = {} }
            }
            // Whether the APP has the focus, as the OS says it — what "a notification fired while the app was not in
            // focus" is asked of ([LocalAppInFocus]). Not the Compose window's own flag, which a menu inside the app
            // turns off.
            androidx.compose.runtime.CompositionLocalProvider(
                LocalAppInFocus provides rememberAppInFocus(),
                LocalAppKeyFallback provides keyFallback,
                // The window its menus hang from: never the active window, which may be a menu just hidden.
                org.example.project.ui.LocalAppWindow provides awtWindow,
                // A paused calendar drag resumed puts the mouse back where it was ([org.example.project.ui.CalendarElementDrag]).
                org.example.project.ui.LocalPointerPlace provides org.example.project.ui.ScreenPointerPlace,
                org.example.project.ui.LocalInputActivity provides org.example.project.scheduler.platform.InputActivityRecorder,
                // A text field's own right-click menu is a window of its own, as every menu of the app is on the
                // desktop (`AppDropdownMenu.jvm.kt`): over another application's always-on-top window.
                androidx.compose.foundation.LocalContextMenuRepresentation provides
                    org.example.project.ui.OwnWindowContextMenuRepresentation,
            ) {
                App(store = store)
            }
        }
    }
}

/**
 * Whether one of THIS app's windows is the active one — the main window, or one it opens beside it (the task picker's
 * overlay). AWT's `activeWindow` is null exactly while another application has the focus. Event-driven: the focus
 * manager tells every change; nothing is polled.
 */
@androidx.compose.runtime.Composable
private fun rememberAppInFocus(): Boolean {
    val manager = androidx.compose.runtime.remember { java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager() }
    val inFocus = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(manager.activeWindow != null) }
    DisposableEffect(manager) {
        val listener = java.beans.PropertyChangeListener { inFocus.value = manager.activeWindow != null }
        manager.addPropertyChangeListener("activeWindow", listener)
        // The window may have become the active one between the first reading and the listener.
        inFocus.value = manager.activeWindow != null
        onDispose { manager.removePropertyChangeListener("activeWindow", listener) }
    }
    return inFocus.value
}
