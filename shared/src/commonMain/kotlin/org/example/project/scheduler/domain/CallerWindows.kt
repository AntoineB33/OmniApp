package org.example.project.scheduler.domain

import org.example.project.scheduler.domain.PressDomain.Press
import org.example.project.scheduler.domain.SearchDomain.Config
import org.example.project.scheduler.domain.SearchDomain.Kind

/**
 * `docs/general/window_row.md` § *Caller*: *"The caller defines the search configuration of the window it summons and other attributes. The
 * user can change it in the action section of the row that has the caller."* — **the pop-up windows an element's row opens**
 * ([of]), what the user changed of each ([apply], [with]) and which of its parts show ([PressBinding.parts]).
 *
 * Kept is what CHANGED from the configuration the caller opens with, field by field, never the whole of it: what the window asks
 * (whose children, which task) stays the caller's, and a setting the user never touched follows the app. The row's own button
 * keeps its whole configuration, as it always did ([PressDomain.popupConfigOf]).
 */
object CallerWindows {
    /** The callers of [key]'s row that open a pop-up window, in the row's order. */
    fun of(bindings: List<PressBinding>, key: String): List<Press> {
        val kind = ElementTree.kindOf(key) ?: return emptyList()
        if (!ElementTree.isElement(kind)) return emptyList()
        return listOfNotNull(
            Press.ArrowClick,
            Press.PercentClick.takeIf { kind == Kind.Task },
            Press.BlankRowClick,
            Press.ButtonClick.takeIf { PressDomain.buttonOf(bindings, key) == PressDomain.ButtonDoes.PopUp },
        )
    }

    fun bindingOf(bindings: List<PressBinding>, key: String, press: Press): PressBinding? =
        PressDomain.bindingId(key, press).let { id -> bindings.firstOrNull { it.id == id } }

    /** What the pop-up of [press] on [key]'s row opens with, the caller giving [opened]. */
    fun configOf(bindings: List<PressBinding>, key: String, press: Press, opened: Config): Config {
        if (press == Press.ButtonClick) return PressDomain.popupConfigOf(bindings, key)
        val changed = bindingOf(bindings, key, press)?.config ?: return opened
        return passing(ContextDomain.withChanged(opened, changed), opened)
    }

    /**
     * [config] with what a window holds in passing, or asks for its caller, as [from] has it: what is typed and added there, its open
     * rows, whose children it lists. Never kept with the caller.
     */
    fun passing(config: Config, from: Config): Config = config.copy(
        query = from.query, extraQueries = from.extraQueries, added = from.added, toggledActionRows = from.toggledActionRows,
        pinOpenedRows = from.pinOpenedRows, actionSearch = from.actionSearch, actionQuery = from.actionQuery, inside = from.inside,
        treeRoot = from.treeRoot, context = from.context, elementSource = from.elementSource, openedFrom = from.openedFrom,
        addedFor = from.addedFor, filters = config.filters.copy(childrenOf = from.filters.childrenOf),
    )

    /** [bindings] once the pop-up of [press] on [key]'s row, opened with [opened], is set to [next]; back as it opens, nothing is kept. */
    fun with(bindings: List<PressBinding>, key: String, press: Press, opened: Config, next: Config): List<PressBinding> {
        if (press == Press.ButtonClick) return PressDomain.withPopupConfig(bindings, key, next)
        val now = bindingOf(bindings, key, press)
        return written(bindings, key, press, ContextDomain.changeOf(opened, passing(next, opened), now?.config), now?.parts)
    }

    /** [bindings] with the parts shown of that pop-up kept as [parts] (`SearchSplits.partsText`), or as the app has them (null). */
    fun withParts(bindings: List<PressBinding>, key: String, press: Press, parts: String?): List<PressBinding> =
        written(bindings, key, press, bindingOf(bindings, key, press)?.config, parts)

    /** [bindings] with that pop-up as the app opens it. */
    fun reset(bindings: List<PressBinding>, key: String, press: Press): List<PressBinding> = written(bindings, key, press, null, null)

    private fun written(bindings: List<PressBinding>, key: String, press: Press, config: String?, parts: String?): List<PressBinding> {
        val now = bindingOf(bindings, key, press)
        val next = now?.copy(config = config, parts = parts) ?: PressBinding(PressDomain.bindingId(key, press), key, press.name, PressDomain.ButtonDoes.PopUp.name, config, parts)
        // The button's row says there is a button: it stays, whatever its window is.
        val empty = config == null && parts == null && press != Press.ButtonClick
        return when {
            empty -> if (now == null) bindings else bindings - now
            now == null -> bindings + next
            now == next -> bindings
            else -> bindings.map { if (it.id == next.id) next else it }
        }
    }
}
