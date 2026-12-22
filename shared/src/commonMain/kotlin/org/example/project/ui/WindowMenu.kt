package org.example.project.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.example.project.scheduler.domain.ContextDomain

/**
 * docs/general/window_row.md § *Right-click menus* (user 2026-12-22): *"From the right-click menu of the header of the window, the
 * user can find the options to show or hide the sections, the section headers or the window header, and a tree structure
 * to get those options for the windows of the other sections of the window."* and *"a right-click on the background gives the
 * same right click menu."* — **a window's ONE right-click menu**, its header's and its background's alike: a press on
 * either opens this. The window's Search window gives its [parts] and the tree of its sections' windows ([sections]);
 * whoever draws its header gives the header's own entries ([WindowMenuDrawn]).
 */
class WindowMenu internal constructor() {
    var open by mutableStateOf(false)

    /** The header's title is being renamed ("Rename"). */
    internal var renaming by mutableStateOf(false)

    /** The window's own parts ([partsMenuActions]), read while the menu is open. */
    internal var parts: () -> List<MenuAction> = { emptyList() }

    /** The window's sections, each a window of its own. */
    internal val sections = SectionWindows()
}

/**
 * **The windows of a window's other sections that are drawn now** — the actions, the added elements — each with its own
 * under it. One whose section is hidden or folded is not composed, so not here: *"The options for the windows that are
 * hidden are not shown."*
 */
internal class SectionWindows {
    class Section(val title: String, val entries: () -> List<MenuAction>, val sections: SectionWindows)

    /** By its place: the actions section first, as it stands above the added elements. */
    private val drawn = mutableStateMapOf<Int, Section>()

    fun put(place: Int, section: Section) {
        drawn[place] = section
    }

    /** [section] no longer drawn — unless another has taken its place. */
    fun remove(place: Int, section: Section) {
        if (drawn[place] === section) drawn.remove(place)
    }

    fun inOrder(): List<Pair<Int, Section>> = drawn.toList().sortedBy { it.first }
}

/** Where the Search window drawn here as a section says it is one: the window it is a section of; null outside one. */
internal val LocalSectionWindows = compositionLocalOf<SectionWindows?> { null }

/** The places of [SectionWindows]. */
internal const val ACTIONS_SECTION_PLACE: Int = 0
internal const val ADDED_SECTION_PLACE: Int = 1

/**
 * The tree of [sections] as entries of the menu: a row per section's window, closed at first; [opened] holds the paths of
 * those open, whose own options and sections stand under them, shifted to the right. All of one id: they stand together
 * where the menu's "Entries, in order" names them ([ContextDomain.SECTION_WINDOWS_ENTRY]).
 */
internal fun sectionTreeActions(sections: SectionWindows, opened: Set<String>, depth: Int = 0, above: String = "", onToggle: (String) -> Unit): List<MenuAction> =
    sections.inOrder().flatMap { (place, section) ->
        val path = "$above/$place"
        val isOpen = path in opened
        val head = MenuAction(section.title, id = ContextDomain.SECTION_WINDOWS_ENTRY, mark = { TreeMark(depth, if (isOpen) "▾" else "▸") }) { onToggle(path) }
        if (!isOpen) listOf(head)
        else listOf(head) +
            section.entries().map { entry ->
                MenuAction(entry.label, enabled = entry.enabled, id = ContextDomain.SECTION_WINDOWS_ENTRY, mark = { TreeMark(depth + 1, null) }, onClick = entry.onClick)
            } +
            sectionTreeActions(section.sections, opened, depth + 1, path, onToggle)
    }

/** What stands before a row of the tree: its shift, and its arrow where it opens. The row's own click opens it. */
@Composable
private fun TreeMark(depth: Int, arrow: String?) {
    Row {
        Spacer(Modifier.width(TREE_STEP * depth))
        if (arrow != null) Text(arrow, color = MaterialTheme.colorScheme.primary)
    }
}

private val TREE_STEP = 16.dp

/**
 * [menu] drawn: [head] (the header's own entries: Rename, its buttons), the window's parts, the tree of its sections'
 * windows. Which stand where is its context's "Entries, in order" ([ContextDomain.WINDOW_MENU]). The left-side menu, with
 * no header and no sections, has a menu of its own [name].
 */
@Composable
internal fun WindowMenuDrawn(menu: WindowMenu, name: String = ContextDomain.WINDOW_MENU, head: () -> List<MenuAction>) {
    var opened by remember(menu) { mutableStateOf(emptySet<String>()) }
    val actions =
        if (!menu.open) emptyList()
        else {
            val tree = sectionTreeActions(menu.sections, opened) { path -> opened = if (path in opened) opened - path else opened + path }
            // A separator per group its "Entries, in order" can have: one at an end, or beside another, is not drawn.
            head() + menu.parts() + tree + List(3) { MenuAction.separator() }
        }
    if (name == ContextDomain.LEFT_MENU) ActionMenu("LateralMenu", open = menu.open, onDismiss = { menu.open = false }, actions = actions, atPointer = true)
    else ActionMenu("HeadMenu", open = menu.open, onDismiss = { menu.open = false }, actions = actions, atPointer = true)
}

/** The header of the frame a Search window draws the rows of ([AppWindowFrame]): hidden or not, and that window's menu. */
internal class FrameHead(val removed: androidx.compose.runtime.MutableState<Boolean>, val menu: WindowMenu)
