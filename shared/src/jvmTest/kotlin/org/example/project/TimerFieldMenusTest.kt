package org.example.project

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertTrue
import org.example.project.scheduler.model.TimerEntry
import org.example.project.ui.AlarmWindow
import org.example.project.ui.AlarmWindowSubject
import org.example.project.ui.RunPart

/**
 * Anomalies 2026-12-10: *"the right-click menu in a field of the countdown of a timer is empty. There should be actions to
 * add or remove time"* and *"the right-click menu in the field of the elapsed row of a timer doesn't seem to be a normal
 * window"*. Each field of a timer's run, as the actions section draws it (one [RunPart] a row), right-clicked: its menu is
 * a Search window (its bar) listing the time it adds and removes.
 */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class TimerFieldMenusTest {

    private fun menuOf(part: RunPart, pick: (List<SemanticsNode>) -> SemanticsNode): List<String> {
        val timer = TimerEntry(id = "t", label = "tea", durationSeconds = 600)
        val scene = onEdt {
            ImageComposeScene(900, 700, density = Density(1f)) {
                MaterialTheme {
                    AlarmWindow(
                        alarms = emptyList(), onChange = { _, _ -> },
                        timers = listOf(timer), onTimersChange = { _, _ -> },
                        onStartTimer = {}, onPauseTimer = {}, onResetTimer = {},
                        onSetTimerCountdownField = { _, _, _, _ -> }, onNudgeTimerRemaining = { _, _ -> },
                        nowMillis = { 1_000_000L }, onDismiss = {}, onUndo = {}, onRedo = {},
                        embeddedSubjects = setOf(AlarmWindowSubject("t", AlarmWindowSubject.Kind.Timer)),
                        embeddedRunOnly = true,
                        embeddedPart = part,
                    )
                }
            }
        }
        try {
            var time = 0L
            fun frames() = repeat(8) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
            fun nodes() = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
            fun texts() = nodes().flatMap { n ->
                n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                    listOfNotNull(n.config.getOrNull(SemanticsProperties.EditableText)?.text)
            }
            frames()
            val before = texts()
            val at: Offset = pick(nodes()).boundsInWindow.center
            onEdt {
                scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = ++time)
                scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = ++time, buttons = PointerButtons(isSecondaryPressed = true), button = PointerButton.Secondary)
                scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = ++time, buttons = PointerButtons(), button = PointerButton.Secondary)
            }
            frames()
            val after = texts().toMutableList()
            before.forEach { after.remove(it) }
            return after
        } finally {
            onEdt { scene.close() }
        }
    }

    private fun editable(text: String): (List<SemanticsNode>) -> SemanticsNode = { nodes ->
        nodes.first { it.config.getOrNull(SemanticsProperties.EditableText)?.text == text }
    }

    @Test
    fun each_countdown_field_s_menu_adds_and_removes_time_in_its_unit() {
        for ((text, unit) in listOf("0" to "h", "10" to "min", "00" to "s")) {
            val menu = menuOf(RunPart.Countdown, editable(text))
            for (step in listOf("+10 $unit", "+5 $unit", "+1 $unit", "−1 $unit", "−5 $unit", "−10 $unit")) {
                assertTrue(step in menu, "the $unit field's menu has \"$step\": $menu")
            }
        }
    }

    @Test
    fun the_elapsed_field_s_menu_is_a_search_window_that_moves_it() {
        val menu = menuOf(RunPart.Elapsed) { nodes -> nodes.first { it.config.getOrNull(SemanticsProperties.EditableText) != null } }
        assertTrue(menu.any { it.startsWith("+") } && menu.any { it.startsWith("−") }, "the Elapsed field's menu adds and removes time: $menu")
    }
}
