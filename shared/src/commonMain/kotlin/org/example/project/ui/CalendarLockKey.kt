package org.example.project.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor

/** Whether an input field of the app is being typed in: every text field opens an input session while it holds the keyboard. */
class TypingWatch {
    private var sessions = 0
    val typing: Boolean get() = sessions > 0

    @OptIn(ExperimentalComposeUiApi::class)
    internal val interceptor = PlatformTextInputInterceptor { request, next ->
        sessions++
        try {
            next.startInputMethod(request)
        } finally {
            sessions--
        }
    }
}

/** [content], whose input fields [watch] follows. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun WatchTyping(watch: TypingWatch, content: @Composable () -> Unit) {
    InterceptPlatformTextInput(remember(watch) { watch.interceptor }, content)
}

/**
 * `docs/scheduler/calendar_requirements.md` § *Lock calendar window*: the press of Space that locks the focused window's
 * calendar to the now-line — no chord, and no input field there to take it.
 */
fun locksCalendar(event: KeyEvent, watch: TypingWatch): Boolean =
    event.type == KeyEventType.KeyDown && event.key == Key.Spacebar && !watch.typing &&
        !event.isCtrlPressed && !event.isMetaPressed && !event.isAltPressed && !event.isShiftPressed
