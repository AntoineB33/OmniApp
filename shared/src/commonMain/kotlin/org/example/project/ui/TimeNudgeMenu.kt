package org.example.project.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.PopupProperties

/** What the `HH:MM` fields' right-click menu adds or removes, in minutes, in the order it lists them. */
internal val TIME_NUDGE_MINUTES: List<Int> = listOf(60, 10, 1, -1, -10, -60)

/** How the menu names a step: `+1 h`, `−10 min`. */
internal fun timeNudgeLabel(deltaMinutes: Int): String {
    val size = kotlin.math.abs(deltaMinutes)
    return (if (deltaMinutes > 0) "+" else "−") + if (size % 60 == 0) "${size / 60} h" else "$size min"
}

/** A time of day [deltaMinutes] later (earlier when negative), round the clock: 23:30 + 1 h is 00:30. */
internal fun nudgedTimeOfDay(minutes: Int, deltaMinutes: Int): Int = ((minutes + deltaMinutes) % 1440 + 1440) % 1440

/**
 * **The right-click menu of a field that holds a time as `HH:MM`** (user rule 2026-10-05): add or remove 1 h, 10 min
 * or 1 min ([TIME_NUDGE_MINUTES]). ONE menu for every such field — a quota's and "Add to the calendar"'s times, an
 * alarm's, a reminder's, the sleep schedule's — wrapped round the [field], whatever it is drawn with.
 *
 * The right-click is taken on the Initial pass and consumed: it is this menu's, never the text field's own. The menu
 * STAYS OPEN, like a timer's countdown fields' (`AlarmWindow`): "+10 min" three times is three clicks, not three
 * right-clicks. It leaves like any menu, on the first press outside it (`popups.md`). With [enabled] false (no time
 * to step from) the right-click opens nothing.
 */
@Composable
internal fun TimeNudgeMenu(
    enabled: Boolean = true,
    onNudge: (deltaMinutes: Int) -> Unit,
    /** User 2026-12-10: each step's B ([NudgeMenu]); null: none. */
    others: NudgeOthers? = null,
    field: @Composable () -> Unit,
) = NudgeMenu(enabled, TIME_NUDGE_MINUTES.map { it * 60_000L }, { delta -> onNudge((delta / 60_000L).toInt()) }, others, field)

/**
 * What the right-click menu of a field that holds a LENGTH to the second ("Add to the calendar"'s end, user rule
 * 2026-10-14) adds or removes, in millis: the time fields' steps, and 10 s and 1 s between them.
 */
internal val LENGTH_NUDGE_MILLIS: List<Long> =
    listOf(3_600_000L, 600_000L, 60_000L, 10_000L, 1_000L).let { up -> up + up.reversed().map { -it } }

/** How the menu names a step of [deltaMillis]: `+1 h`, `−10 min`, `+10 s`. */
internal fun nudgeLabel(deltaMillis: Long): String {
    val seconds = kotlin.math.abs(deltaMillis) / 1_000L
    if (seconds % 60L == 0L) return timeNudgeLabel((deltaMillis / 60_000L).toInt())
    return (if (deltaMillis > 0) "+" else "−") + "$seconds s"
}

/**
 * The right-click steps round a field that holds its time of day as `HH:mm:ss` TEXT (to the second, user rule
 * 2026-10-14), kept by the window until it saves (the calendar's own edit windows: a panel's, a reminder tag's): the
 * text stepped round the clock, seconds steps included ([LENGTH_NUDGE_MILLIS]). A text that is not a time opens nothing.
 */
@Composable
internal fun TimeTextNudgeMenu(text: String, onText: (String) -> Unit, field: @Composable () -> Unit) {
    val seconds = editorSecondsOf(text)
    NudgeMenu(
        enabled = seconds != null,
        stepsMillis = LENGTH_NUDGE_MILLIS,
        onNudge = { delta -> seconds?.let { onText(timeOfDaySecondsText((((it + delta / 1_000L) % 86_400L + 86_400L) % 86_400L).toInt())) } },
        field = field,
    )
}

/** The menu itself, over any steps ([stepsMillis], in the order it lists them); [TimeNudgeMenu]'s rules. */
@Composable
internal fun NudgeMenu(
    enabled: Boolean,
    stepsMillis: List<Long>,
    onNudge: (deltaMillis: Long) -> Unit,
    /**
     * User 2026-12-10 (*"the user right-clicks on the minute field of the countdown, finds the row to add 1 minute, clicks
     * on B on this row, which displays an element selector row below"*): each step's B, where the field stands on elements
     * a step can be given to; null: none (a form's field, kept by its window until it saves, or one for the account).
     */
    others: NudgeOthers? = null,
    field: @Composable () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    // The step whose B is shown, and the elements its selector holds — the field's own first.
    var shownFor by remember { mutableStateOf<Long?>(null) }
    var keys by remember(others?.ownKeys) { mutableStateOf(others?.ownKeys.orEmpty()) }
    val problem = if (others != null && shownFor != null) {
        val chosen = remember(keys, others.state) { org.example.project.scheduler.domain.SearchDomain.resolve(others.state, keys, { emptyMap() }) }
        org.example.project.scheduler.domain.SearchDomain.selectorProblem(others.kind, others.label, chosen)
    } else null
    Box(
        Modifier.pointerInput(enabled) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                        event.changes.forEach { it.consume() }
                        if (enabled) open = true
                    }
                }
            }
        },
    ) {
        field()
        // User rule 2026-11-12: the menu is a Search window of its entries.
        // The menu stays open: a nudge is pressed in turn.
        ActionMenu("NudgeMenu",
            open = open,
            onDismiss = { open = false },
            actions = stepsMillis.flatMap { delta ->
                val shown = others != null && shownFor == delta
                // Its B shown: the step acts on every element of its selector (user 2026-12-10), nothing while it is red.
                val step = MenuAction(
                    nudgeLabel(delta),
                    enabled = !(shown && problem != null),
                    keepsOpen = true,
                    id = "time steps",
                    trailing = others?.let { { OnOthersButton(shown) { shownFor = if (shown) null else delta } } },
                ) { if (shown && others != null) others.apply(keys, delta) else onNudge(delta) }
                if (!shown || others == null) listOf(step)
                else listOf(
                    step,
                    MenuAction(
                        org.example.project.scheduler.domain.SearchDomain.SELECTOR_ROW_TITLE,
                        keepsOpen = true,
                        id = "time steps",
                        trailing = {
                            androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                problem?.let { SelectorWarning(it) }
                                ElementSelectorField(others.state, others.kind, keys, { keys = it }, "nudge:" + others.label + ":" + delta, Modifier.width(MENU_FIELD_WIDTH))
                            }
                        },
                    ) {},
                )
            },
        )
    }
}
