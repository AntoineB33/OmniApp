package org.example.project.scheduler.domain

import org.example.project.scheduler.domain.SearchDomain.ActionGroup
import org.example.project.scheduler.domain.SearchDomain.AddedAction

/**
 * `docs/general/window_row.md` § *Elements*: *"The action section of the element can be customized directly from it"* — **the rows the user
 * hid from an element's actions, and the order they moved them into**, set in the rows' own right-click menu. Kept with the
 * account's defaults as two small rows per element ([ContextDefault], `added` the actions' names, as
 * [SearchDomain.UNLINKED_CONFIGURATIONS_ROW] is): synced, one History Unit each; an element never customized has none.
 *
 * Several elements at once: a row is hidden where every one of them hides it, and moved where they all have one same order.
 */
object ElementActionRows {
    private const val HIDDEN = "actions-hidden:"
    private const val ORDER = "actions-order:"

    /** Whether the [ContextDefault] [id] is one of these rows, no context's. */
    fun isRow(id: String): Boolean = id.startsWith(HIDDEN) || id.startsWith(ORDER)

    private fun read(defaults: List<ContextDefault>, id: String): List<String> =
        defaults.firstOrNull { it.id == id }?.let { SearchDomain.Config.decode(it.config)?.added }.orEmpty()

    private fun written(defaults: List<ContextDefault>, id: String, names: List<String>): List<ContextDefault> {
        if (names == read(defaults, id)) return defaults
        val rest = defaults.filterNot { it.id == id }
        return if (names.isEmpty()) rest else rest + ContextDefault(id, SearchDomain.Config(added = names).encode())
    }

    /** The actions hidden from every one of [keys], in the order they were hidden. */
    fun hidden(defaults: List<ContextDefault>, keys: List<String>): List<AddedAction> {
        if (keys.isEmpty() || defaults.none { it.id.startsWith(HIDDEN) }) return emptyList()
        return keys.map { read(defaults, HIDDEN + it) }.reduce { a, b -> a.filter { it in b } }
            .mapNotNull { name -> AddedAction.entries.firstOrNull { it.name == name } }
    }

    /** [defaults] with [actions] hidden from each of [keys] ([on]), or shown again. */
    fun withHidden(defaults: List<ContextDefault>, keys: List<String>, actions: Collection<AddedAction>, on: Boolean): List<ContextDefault> {
        val names = actions.map { it.name }
        return keys.fold(defaults) { acc, key ->
            val now = read(acc, HIDDEN + key)
            written(acc, HIDDEN + key, if (on) (now + names).distinct() else now - names.toSet())
        }
    }

    /** [defaults] with [action] one row up ([step] < 0) or down among [shown], the actions listed beside it. */
    fun withMoved(defaults: List<ContextDefault>, keys: List<String>, shown: List<AddedAction>, action: AddedAction, step: Int): List<ContextDefault> {
        val at = shown.indexOf(action)
        val to = at + step
        if (at < 0 || to !in shown.indices) return defaults
        val moved = shown.toMutableList().apply { add(to, removeAt(at)) }.map { it.name }
        return keys.fold(defaults) { acc, key -> written(acc, ORDER + key, read(acc, ORDER + key).filter { it !in moved } + moved) }
    }

    /** [groups] as the user laid their rows out in [defaults]; [kept], the action a window is pinned on, is never hidden. */
    fun laidOut(groups: List<ActionGroup>, defaults: List<ContextDefault>, kept: AddedAction? = null): List<ActionGroup> {
        val own = defaults.filter { isRow(it.id) }
        if (own.isEmpty()) return groups
        fun of(group: ActionGroup): ActionGroup? {
            val keys = group.members.map(SearchDomain::keyOf)
            val hidden = hidden(own, keys).toSet() - setOfNotNull(kept)
            val order = keys.map { read(own, ORDER + it) }.distinct().singleOrNull().orEmpty()
            val inner = group.inner.mapNotNull(::of)
            val actions = ordered(group.actions.filter { it !in hidden }, order)
            if (actions == group.actions && inner == group.inner) return group
            // A category every row of which is hidden is hidden with them; the element's own group never is.
            return if (actions.isEmpty() && inner.isEmpty() && group.heading != null) null else group.copy(actions = actions, inner = inner)
        }
        return groups.mapNotNull(::of)
    }

    /** [actions] in the user's [order]; one it does not name stays after the row the app puts it after. */
    private fun ordered(actions: List<AddedAction>, order: List<String>): List<AddedAction> {
        val place = order.withIndex().associate { it.value to it.index }
        val out = actions.filter { it.name in place }.sortedBy { place.getValue(it.name) }.toMutableList()
        if (out.isEmpty()) return actions
        actions.forEachIndexed { i, action ->
            if (action.name !in place) out.add(actions.getOrNull(i - 1)?.let { out.indexOf(it) + 1 } ?: 0, action)
        }
        return out
    }
}
