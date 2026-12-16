package org.example.project.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.TimerDomain
import org.example.project.scheduler.model.TimerEntry
import org.example.project.scheduler.state.SchedulerIntent

/**
 * User 2026-12-16 (*"in the action section of W, in the group that involves the three timers, if one of the timers has a
 * different minute count, the minute field is empty there"*): **the countdown of several timers at once** — its hours, its
 * minutes, its seconds, each field showing the value its timers share ([SearchDomain.countdownComponent]) and empty where
 * they differ, as every field of a group ([SearchDomain.sharedValue]). Typed, a field is set on every timer
 * ([SchedulerIntent.SetTimerCountdownField], each from its own countdown, as its own field writes); its right-click steps
 * move every one ([NudgeMenu]), with the rows its value offers ([LocalOthersRows]); its start/pause and reset act on them
 * all ([SearchDomain.AddedCommand.TimersRun]). [write] sends an intent, [run] a command over [timers].
 *
 * What it shows is read at its own clock, a second at a time while one of them runs (as the timer window's countdown,
 * display-only): never a request, nothing written.
 */
@Composable
internal fun GroupCountdown(
    timers: List<TimerEntry>,
    nowMillis: () -> Long,
    write: (SchedulerIntent) -> Unit,
    run: (SearchDomain.AddedCommand) -> Unit,
    buttons: Boolean = true,
) {
    var shownNow by remember { mutableStateOf(nowMillis()) }
    val anyRunning = timers.any { it.running }
    LaunchedEffect(anyRunning) {
        shownNow = nowMillis()
        while (anyRunning) {
            delay(1_000L - (shownNow % 1_000L + 1_000L) % 1_000L + 20L)
            shownNow = nowMillis()
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TimerDomain.TimerField.entries.forEachIndexed { i, field ->
            if (i > 0) Text(":", style = MaterialTheme.typography.bodyMedium)
            val shared = timers.map { SearchDomain.countdownComponent(it, field, shownNow) }.distinct().singleOrNull()
            GroupCountdownField(
                field = field,
                shared = shared,
                onType = { value -> timers.forEach { write(SchedulerIntent.SetTimerCountdownField(it.id, field, value, nowMillis(), null)) } },
                onNudge = { delta -> timers.forEach { write(SchedulerIntent.NudgeTimerRemaining(it.id, delta, nowMillis())) } },
            )
        }
        if (buttons && timers.isNotEmpty()) {
            val allRunning = timers.all { it.running }
            RunButtonWithB(RunButton.Start) {
                if (allRunning) FrameButton("Pause") { run(SearchDomain.AddedCommand.TimersRun(SearchDomain.RunStep.Pause)) }
                else FrameButton("Start") { run(SearchDomain.AddedCommand.TimersRun(SearchDomain.RunStep.Start)) }
            }
            RunButtonWithB(RunButton.Reset) {
                FrameButton("Reset", enabled = timers.any { !it.idle }) { run(SearchDomain.AddedCommand.TimersRun(SearchDomain.RunStep.Reset)) }
            }
        }
    }
}

/** One field of [GroupCountdown]: [shared], padded, or empty where its timers differ; what is typed, while it has the caret. */
@Composable
private fun GroupCountdownField(
    field: TimerDomain.TimerField,
    shared: Int?,
    onType: (Int) -> Unit,
    onNudge: (Long) -> Unit,
) {
    var draft by remember { mutableStateOf<String?>(null) }
    val focusManager = LocalFocusManager.current
    val pad = if (field == TimerDomain.TimerField.HOURS) 1 else 2
    val shown = draft ?: shared?.let { (if (it < 0) "−" else "") + kotlin.math.abs(it).toString().padStart(pad, '0') }.orEmpty()
    NudgeMenu(
        enabled = true,
        stepsMillis = NUDGE_STEPS.map { it * field.unitMillis },
        onNudge = onNudge,
        value = SearchDomain.countdownActionOf(field),
    ) {
        BasicTextField(
            value = shown,
            onValueChange = { text ->
                val digits = text.filter(Char::isDigit).take(if (field == TimerDomain.TimerField.HOURS) 3 else 2)
                draft = digits
                digits.toIntOrNull()?.takeIf { field == TimerDomain.TimerField.HOURS || it < 60 }?.let(onType)
            },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface),
            modifier = Modifier
                .width(56.dp)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp))
                .padding(horizontal = 6.dp, vertical = 1.dp)
                .leaveOnOutsidePress(draft != null) {
                    focusManager.clearFocus()
                    draft = null
                }
                .onFocusChanged { if (!it.isFocused) draft = null },
        )
    }
}
