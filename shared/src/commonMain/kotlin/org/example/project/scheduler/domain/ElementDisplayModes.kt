package org.example.project.scheduler.domain

import org.example.project.scheduler.state.SchedulerState

/** User 2026-12-16: how an element's row is drawn in every list ([ElementDisplayModes]). */
enum class DisplayMode(val label: String) {
    /** The row as every list draws it: what an element with no mode and no default of one reads. */
    Row("row"),

    /** A check box at the row's left, checked while the row is one of its window's added elements. */
    CheckBox("check box"),
}

/** User 2026-12-16: the display mode the user gave [element] (its key, [SearchDomain.keyOf]); one synced row each. */
data class ElementDisplayMode(val element: String, val mode: DisplayMode)

/**
 * User 2026-12-16 (*"Every element defines display modes in the action section, like a 'check box' mode"*): **how an
 * element's row is drawn**, set in its actions ("Display mode", [SearchDomain.AddedAction.ElementDisplayMode]) and given to
 * other elements as every value is (its "every element's value" pairs). The window's own "Check boxes"
 * ([SearchDomain.Config.checkBoxes]) draws every row of it with a box whatever its element says; an element in
 * [DisplayMode.CheckBox] has its box in every list. Authoritative and synced (user 2026-12-16: *"As much information as
 * possible is sync between devices"*): one row per element not in [DisplayMode.Row], which is never stored.
 */
object ElementDisplayModes {
    /** [element]'s mode: its own, else its kind's default's ([ElementDefaults.modeOf], user 2026-12-16), else a plain row. */
    fun modeOf(state: SchedulerState, element: String): DisplayMode = ElementDefaults.modeOf(state, element)

    /**
     * [modes] with each of [elements] given [mode] — stored even as a plain row, so an element keeps it over a default of
     * another mode; null: its row taken out, it follows its default again.
     */
    fun withMode(modes: List<ElementDisplayMode>, elements: Collection<String>, mode: DisplayMode?): List<ElementDisplayMode> {
        val keys = elements.toSet()
        val kept = modes.filter { it.element !in keys }
        return if (mode == null) kept else kept + keys.sorted().map { ElementDisplayMode(it, mode) }
    }

    /** What an older or broken payload holds, healed: a blank element, a second row of one element out. */
    fun healed(modes: List<ElementDisplayMode>): List<ElementDisplayMode> =
        modes.filter { it.element.isNotBlank() }.distinctBy { it.element }
}
