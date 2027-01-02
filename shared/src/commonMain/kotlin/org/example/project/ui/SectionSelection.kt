package org.example.project.ui

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput

/**
 * docs/general/window_row.md § *Row selection* (user 2026-12-23): *"A row stops being selected if the user: clicks on the same section
 * but not in a row, \[or\] left-clicks on another row in the same section."* **The rows selected in ONE section of a window** —
 * its search results, its actions or its added elements — and the two clicks that end it ([sectionArea]). Nothing else
 * does: not a click in another section or another window, not a pop-up opening, not a right-click on another row.
 *
 * What a section has selected is rows of its list ([row], [rows]), rows under its open elements ([children]), or cells of a
 * tree drawn in it (`SchedulerState.searchSelections`, by [key]): one of the three at a time.
 *
 * Held by the window it is a section of — the two on its right side with it ([actions], [added]) — so a section hidden and
 * shown again is as it was left; a frame's own by [SectionSelections], through a change of page.
 */
class SectionSelection internal constructor(
    /** Its name in the state: its window's own, then "/actions" or "/added". */
    val key: String,
    /** The section this one's window stands in: the search results of the window it is on the right side of, or the one a row of which draws it. */
    private val enclosing: SectionSelection? = null,
) {
    /** The row of the list the keys move from, by its result key: a frame's is the state's (`windowSelections`). */
    internal var row: String? by mutableStateOf(null)

    /** The rows selected with Ctrl+click and Shift+click (user rule 2026-10-01); null: [row] alone. */
    internal var rows: Set<String>? by mutableStateOf(null)

    /** The rows of the list are not selected (any more). */
    internal var ended: Boolean by mutableStateOf(false)

    /** Whether [row] is one the user selected, by a click or the keys, not the one a list starts at. */
    internal var byUser: Boolean by mutableStateOf(false)

    /** Where a Shift+click's range starts ([ClickSelection]). */
    internal var anchor: String? by mutableStateOf(null)

    /** The row the section selected itself, last: the selected row coming back as that one is no history move. */
    internal var own: String? by mutableStateOf(null)

    /** What the list was last asked (its types, its text, its filters, its order): drawn again on the same, it is as it was left. */
    internal var question: List<Any?>? = null

    /** The rows selected under the section's open elements. */
    internal val children: ElementChildSelection = ElementChildSelection()

    /** The two sections on the right side of the window whose search results these are, each a Search window of its own. */
    val actions: SectionSelection get() = actionsHeld ?: SectionSelection("$key/actions", this).also { actionsHeld = it }
    val added: SectionSelection get() = addedHeld ?: SectionSelection("$key/added", this).also { addedHeld = it }
    private var actionsHeld: SectionSelection? = null
    private var addedHeld: SectionSelection? = null

    /** The list the section shows, and its scroll from the rest of the section ([scrollsFromAround]); null while it shows none. */
    internal var list: ScrollableState? = null
    internal val listAround: ScrollFromAround = ScrollFromAround { list }

    /** No cell of a tree drawn in the section is selected any more, in the state: given by the window that draws it. */
    internal var endCells: () -> Unit = {}

    /** No row of the list, nor under its open elements, is selected any more. */
    internal fun endRows() {
        ended = true
        rows = null
        children.clear()
    }

    /** Nothing of the section is selected any more. */
    internal fun end() {
        endRows()
        endCells()
    }

    /** Its window is gone: the state keeps nothing of it, nor of the sections on its right side. */
    internal fun forget() {
        endCells()
        actionsHeld?.forget()
        addedHeld?.forget()
    }

    // --- The click under way ---------------------------------------------------------------------------------------

    /** Where in the section the press landed, said by what it went through, the innermost last. */
    internal sealed interface Pressed {
        /** In the section but in no row. */
        data object Blank : Pressed

        /** In another section, or on the line between two. */
        data object Elsewhere : Pressed

        /** In a row; [selected] as it was at the press; [alone] leaves it the only selected one. */
        class Row(val selected: Boolean, val alone: (() -> Unit)?) : Pressed
    }

    internal var pressed: Pressed = Pressed.Elsewhere

    /** The press or its release selected what it landed on: there is nothing left to end. */
    internal var took: Boolean = false

    /** How many presses the section has seen: a click whose end is read later (a double-click's wait) knows whether another came since. */
    internal var presses: Int = 0
        private set

    internal fun pressStarts() {
        presses++
        var above = enclosing
        while (above != null) {
            above.pressed = Pressed.Elsewhere
            above = above.enclosing
        }
        pressed = Pressed.Blank
        took = false
    }
}

/**
 * The selections of the framed windows' sections, by window id: a window left with its page, its content undrawn until the
 * user comes back, has not been clicked in. Forgotten as it is closed ([keepOnly]).
 */
internal class SectionSelections {
    private val held = HashMap<String, SectionSelection>()

    fun of(windowId: String, key: String): SectionSelection =
        held[windowId]?.takeIf { it.key == key } ?: SectionSelection(key).also { held[windowId] = it }

    fun keepOnly(open: Set<String>) {
        for (gone in held.keys.filter { it !in open }) held.remove(gone)?.forget()
    }
}

/** `App`'s [SectionSelections]; null where nothing provides it (a test): each window holds its own while drawn. */
internal val LocalSectionSelections = staticCompositionLocalOf<SectionSelections?> { null }

/** The section what is composed here stands in; null outside a Search window. */
internal val LocalSectionSelection = staticCompositionLocalOf<SectionSelection?> { null }

/** Whether [this], sent by a tree, selects the cell under a press: the click is that cell's, nothing is left to end ([SectionSelection.took]). */
internal fun org.example.project.scheduler.state.SchedulerIntent.selectsPressedCell(): Boolean =
    this is org.example.project.scheduler.state.SchedulerIntent.ClickCell || this is org.example.project.scheduler.state.SchedulerIntent.DragSelectCells

/** What the trees drawn here say whose cells are selected by ([SectionSelection.key]). */
@Composable
internal fun selectionSectionKey(): String = LocalSectionSelection.current?.key ?: subtreeWindowKey()

/**
 * **The whole area of [section]**, its head and margins included: what ends its selection, both words of the user's rule
 * ([SectionSelection]). A click is read once done, whoever consumed it: a press that moved is a drag (a scroll bar's, the
 * list's, a line's), one with Ctrl or Shift adds to a selection, a finger held opens a menu — none of them is that click.
 */
internal fun Modifier.sectionArea(section: SectionSelection): Modifier = pointerInput(section) {
    awaitPointerEventScope {
        while (true) {
            val press = awaitPointerEvent(PointerEventPass.Initial)
            if (press.type != PointerEventType.Press) continue
            section.pressStarts()
            // The same press once everything inside has seen it: where it landed is said.
            awaitPointerEvent(PointerEventPass.Final)
            val where = section.pressed
            if (press.buttons.isSecondaryPressed) {
                if (where === SectionSelection.Pressed.Blank) section.end()
                continue
            }
            val down = press.changes.first()
            val touch = down.byFinger
            if (!touch && !press.buttons.isPrimaryPressed) continue
            val adds = press.keyboardModifiers.let { it.isCtrlPressed || it.isMetaPressed || it.isShiftPressed }
            var moved = false
            var held = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Final)
                val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.first()
                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                if (event.changes.none { it.pressed }) {
                    held = touch && change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis
                    break
                }
            }
            if (moved || adds) continue
            when (where) {
                SectionSelection.Pressed.Blank -> section.end()
                SectionSelection.Pressed.Elsewhere -> Unit
                is SectionSelection.Pressed.Row -> if (!section.took && !held) {
                    // The rows selected beside the one clicked are other rows than it.
                    if (where.selected) where.alone?.invoke() else section.end()
                }
            }
        }
    }
}

/** A row of the section it stands in ([LocalSectionSelection]): a click here is in a row, [selected] or not ([sectionArea]). */
internal fun Modifier.rowOfSection(selected: Boolean = false, alone: (() -> Unit)? = null): Modifier = composed {
    val section = LocalSectionSelection.current
    val isSelected by rememberUpdatedState(selected)
    val leftAlone by rememberUpdatedState(alone)
    if (section == null) Modifier
    else remember(section) {
        Modifier.pointerInput(section) {
            awaitPointerEventScope {
                while (true) {
                    if (awaitPointerEvent(PointerEventPass.Initial).type != PointerEventType.Press) continue
                    section.pressed = SectionSelection.Pressed.Row(isSelected, leftAlone)
                }
            }
        }
    }
}

/** A line between two sections, in neither ([sectionArea] of [section], the one drawn under it). */
internal fun Modifier.betweenSections(section: SectionSelection): Modifier = pointerInput(section) {
    awaitPointerEventScope {
        while (true) {
            if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) section.pressed = SectionSelection.Pressed.Elsewhere
        }
    }
}
