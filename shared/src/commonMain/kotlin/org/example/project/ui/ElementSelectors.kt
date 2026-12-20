package org.example.project.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerState

/*
 * User rule 2026-12-10: *"If the user wants to do an action for several elements at once, but it is not a value, a button B
 * will show a single element selector as a child of the action row. … If a row has several B buttons, for example the
 * countdown row of a timer which can have a resume and a reset button, the rows don't appear as children of the row, but in
 * a pop-up window."* Then: *"If it opens the element selector row below, the value changer applies to all the rows selected
 * (put in the added elements list section of the pop-up window that opens when clicking on the element selector). If instead
 * it opens a pop-up window, the value changer row appears also in the pop-up window."*
 *
 * The pieces every B is drawn with: the selector field ([ElementSelectorField]), B's own right-click row ([onOthersRow], [RightClickRows]), the
 * pop-up of a row with several Bs ([BPopup]), and what a menu entry's B needs ([NudgeOthers], [LocalSelectorContext]).
 */

/**
 * **B's element selector**: the field opening pop-up window B — the elements its action takes in its results ([kind], null:
 * any; [SearchDomain.elementSelectorConfig]), the [keys] chosen in its added elements list; what B adds or removes is given
 * to [onKeys]. The same field a pair's "context" row is ([ContextPairContext]).
 */
@Composable
internal fun ElementSelectorField(
    state: SchedulerState,
    kind: SearchDomain.Kind?,
    keys: List<String>,
    onKeys: (List<String>) -> Unit,
    fieldId: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
) {
    val opened = remember(kind) { SearchDomain.elementSelectorConfig(kind) }
    var keptConfig by rememberInsideConfig(embeddedSearchId("field:$fieldId"), opened)
    val fieldConfig = SearchDomain.elementSelectorKept(keptConfig, opened)
    val chosen = remember(keys, state) { SearchDomain.resolve(state, keys, { emptyMap() }) }
    PopupSearchField(
        placeholder = selectorSaid(chosen),
        state = state,
        config = fieldConfig.copy(added = keys),
        onConfigChange = { next ->
            keptConfig = next.copy(added = emptyList())
            if (next.added != keys) onKeys(next.added)
        },
        openedConfig = opened.copy(added = keys),
        fieldId = fieldId,
        modifier = modifier,
        openedParts = EMBEDDED_SEARCH_SPLITS.copy(addedRemoved = false),
        caller = "",
    )
}

/** What a selector field says of its [chosen] elements: their names while few, else how many of each kind. */
internal fun selectorSaid(chosen: List<SearchDomain.Result>): String =
    when {
        chosen.isEmpty() -> "choose its elements"
        chosen.size <= 5 -> chosen.joinToString(", ") { it.name }
        else -> chosen.groupingBy { it.kind }.eachCount().entries.joinToString(", ") { (k, n) -> "$n " + if (n == 1) k.label else k.plural }
    }

/**
 * User 2026-12-16 (*"Replace the point buttons by a right-click option (a row in the right-click menu)"*): **what a control
 * offers for other elements is a row of its right-click menu**, never a point beside it. A right-click on [content] (taken
 * before the control's own answer, [secondaryPressFirst]) opens the menu [name] of [rows].
 */
@Composable
internal fun RightClickRows(name: String, rows: List<MenuAction>, content: @Composable () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.secondaryPressFirst(Unit) { open = true }) {
        content()
        ActionMenu(name, open = open, onDismiss = { open = false }, actions = rows)
    }
}

/**
 * User 2026-12-16 (*"Every input component allowing the user to directly change the value of a variable … has a right-click
 * option to allow the user to change it for other elements"*; the same of one triggering an action): **the right-click rows
 * of every input component standing here**, by the value it changes (an [SearchDomain.AddedAction] — a countdown's minutes —
 * or null: the action whose controls it is among). Given by the actions section around a row's controls: "every element's
 * value" for a value, "on other elements" for an action ([everyValueRow], [onOthersRow]); read by every input with a menu of
 * its own — the steps' ([NudgeMenu]), a text field's (`OwnWindowContextMenuRepresentation`) — the row's own menu holding
 * them for the rest. Empty outside an actions section.
 */
internal val LocalOthersRows = androidx.compose.runtime.compositionLocalOf<(SearchDomain.AddedAction?) -> List<MenuAction>> { { emptyList() } }

/** The right-click row showing or hiding a row's "elements" selector ([SearchDomain.hasElementSelector]): B's words. */
internal fun onOthersRow(shown: Boolean, keepsOpen: Boolean = false, problem: org.example.project.scheduler.domain.RowProblem? = null, onPress: () -> Unit): MenuAction =
    MenuAction(if (shown) SearchDomain.ON_OTHERS_HIDE_LABEL else SearchDomain.ON_OTHERS_LABEL, keepsOpen = keepsOpen, problem = problem, id = SearchDomain.ON_OTHERS_LABEL, onClick = onPress)

/** A row of a B's pop-up ([BPopup]): its [label], what it holds at its end ([trailing]), what is wrong with it ([problem]: red). */
internal class BRow(val id: String, val label: String, val problem: org.example.project.scheduler.domain.RowProblem? = null, val trailing: (@Composable () -> Unit)? = null)

/**
 * User 2026-12-10: **B of a control on a row holding several**: its rows in a pop-up window, a Search window of them
 * ([OptionSearchMenu]) hanging from the control. User 2026-12-16: B is the row [label] of the [control]'s right-click menu
 * ([RightClickRows]), no point beside it; that row opens the pop-up. [rows] are composed while it is open alone.
 */
@Composable
internal fun BPopup(label: String, name: String, width: Dp = B_POPUP_WIDTH, rows: @Composable () -> List<BRow>, control: @Composable () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        RightClickRows(name, listOf(MenuAction(label, id = label) { open = true }), control)
        if (open) {
            val list = rows()
            OptionSearchMenu(
                name,
                open = true,
                onDismiss = { open = false },
                width = width,
                // docs/general/window_row.md (*"A row can vary in height"*): a row holding a field or a pair is taller than a menu entry.
                extraHeight = B_ROW_EXTRA_HEIGHT * list.count { it.trailing != null || it.problem != null },
                options = SearchOptions(
                    options = list.map { it.id to it.label },
                    checked = null,
                    onClick = {},
                    trailing = { id -> list.firstOrNull { it.id == id }?.trailing },
                    problem = { id -> list.firstOrNull { it.id == id }?.problem },
                ),
            )
        }
    }
}

/** How wide a B's pop-up is: its rows hold a selector field and a control. */
internal val B_POPUP_WIDTH: Dp = 560.dp

/** What a B pop-up's row holding a control adds to a menu entry's height. */
internal val B_ROW_EXTRA_HEIGHT: Dp = 40.dp

/** How wide a B pop-up's selector field is: the row's title keeps its room beside it. */
internal val B_FIELD_WIDTH: Dp = 300.dp

/** How wide a menu step's selector field is, in a menu of a drop-down's width. */
internal val MENU_FIELD_WIDTH: Dp = 170.dp

/** The buttons of a run that carry a B on a row holding both ([LocalRunButtonB]). */
enum class RunButton { Start, Reset }

/**
 * User 2026-12-10 (*"the countdown row of a timer which can have a resume and a reset button"*): **what gives each button of
 * a run its B**: the run's editor draws its start and its reset through it ([RunButtonWithB]), which puts B in the button's
 * right-click menu (user 2026-12-16); null (the Alarms window): the button alone.
 */
internal val LocalRunButtonB = androidx.compose.runtime.compositionLocalOf<(@Composable (RunButton, @Composable () -> Unit) -> Unit)?> { null }

/** The run's [button] [which], with its B where the run's editor stands in an actions section ([LocalRunButtonB]). */
@Composable
internal fun RunButtonWithB(which: RunButton, button: @Composable () -> Unit) {
    val b = LocalRunButtonB.current
    if (b == null) button() else b(which, button)
}

/** What a B in a menu acts with ([NudgeOthers]): the account, where intents go, the clock — given by the actions section. */
internal class SelectorContext(val state: SchedulerState, val onIntent: (SchedulerIntent) -> Unit, val nowMillis: () -> Long)

/** The actions section the composition stands in, as a B in one of its menus needs it; null outside one: no B there. */
internal val LocalSelectorContext = androidx.compose.runtime.compositionLocalOf<SelectorContext?> { null }

/**
 * User 2026-12-10 (*"the user right-clicks on the minute field of the countdown, finds the row to add 1 minute, clicks on B
 * on this row, which displays an element selector row below"*): **what B of a menu's step needs** — the kind it acts on
 * ([kind], for the red row), the step's name, the elements of the field it stands on ([ownKeys], the selector's first), the
 * account, and what gives a step to a set of elements ([apply]).
 */
internal class NudgeOthers(
    val kind: SearchDomain.Kind?,
    val label: String,
    val ownKeys: List<String>,
    val state: SchedulerState,
    val apply: (keys: List<String>, deltaMillis: Long) -> Unit,
)

/** The timer [timerId]'s countdown step given to every timer of a selector, [sign] -1 for its Elapsed (more elapsed, less left). */
internal fun timerNudgeOthers(context: SelectorContext?, timerId: String?, label: String, sign: Long = 1L): NudgeOthers? {
    if (context == null || timerId == null) return null
    return NudgeOthers(SearchDomain.Kind.Timer, label, listOf(SearchDomain.Kind.Timer.name + "/" + timerId), context.state) { keys, delta ->
        val now = context.nowMillis()
        keys.filter { it.startsWith(SearchDomain.Kind.Timer.name + "/") }.forEach { key ->
            context.onIntent(SchedulerIntent.NudgeTimerRemaining(key.substringAfter('/'), sign * delta, now))
        }
    }
}

/** A run's two values as chips, the one [running] says marked; a click gives the other to the pair ([onPick]). */
@Composable
internal fun RunValueChips(running: Boolean?, onPick: (Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(true to SearchDomain.RUN_RUNNING, false to SearchDomain.RUN_STOPPED).forEach { (value, said) ->
            val on = running == value
            Text(
                said,
                style = MaterialTheme.typography.bodySmall,
                color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .widthIn(min = 56.dp)
                    .then(if (on) Modifier.background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)) else Modifier)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .clickable { if (!on) onPick(value) },
            )
        }
    }
}

/** The alarm [alarmId]'s time step given to every alarm of a selector (its time of day moved round the clock). */
internal fun alarmNudgeOthers(context: SelectorContext?, alarmId: String?): NudgeOthers? {
    if (context == null || alarmId == null) return null
    return NudgeOthers(SearchDomain.Kind.Alarm, "Date and time", listOf(SearchDomain.Kind.Alarm.name + "/" + alarmId), context.state) { keys, delta ->
        val minutes = (delta / 60_000L).toInt()
        val targets = SearchDomain.resolve(context.state, keys, { emptyMap() }).filter { it.kind == SearchDomain.Kind.Alarm }
        SearchDomain.addedIntents(
            context.state, targets,
            SearchDomain.AddedCommand.AlarmsEdit(change = { a -> a.copy(timeOfDayMinutes = nudgedTimeOfDay(a.timeOfDayMinutes, minutes)) }),
            context.nowMillis(),
        ).forEach(context.onIntent)
    }
}
