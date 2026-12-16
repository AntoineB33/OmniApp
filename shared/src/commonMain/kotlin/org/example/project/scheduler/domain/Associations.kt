package org.example.project.scheduler.domain

import org.example.project.scheduler.state.SchedulerState

/** User 2026-12-16: two elements associated with each other, by key, [a] before [b] ([Associations]). Synced one row each. */
data class ElementAssociation(val a: String, val b: String) {
    val id: String get() = "$a|$b"
}

/**
 * User 2026-12-16 (*"The user can associate any element with any other element … in the actions of a timer, the user can
 * associate categories, tasks, windows, a category with another category, etc..."*): **which elements are associated with
 * which** — no parent and no child, both ways. The one funnel every reading and writing goes through:
 *
 * - An md element keeps the keys it is associated with in its own [MdElement.of] (user rule 2026-11-19), so a pair one side
 *   of which is an md element is stored there — "Notes" and the md element's "Associated with" read it as before.
 * - Every other pair is a row of [SchedulerState.associations] (synced, merged row by row), [ElementAssociation.a] < [b].
 *
 * Never a second store of one pair: [associate] routes it, [of] reads both.
 */
object Associations {
    private val MD_PREFIX: String = SearchDomain.Kind.Md.name + "/"

    private fun mdId(key: String): String? = key.takeIf { it.startsWith(MD_PREFIX) }?.removePrefix(MD_PREFIX)

    /** The keys of every element [key] is associated with: its rows, the md elements naming it, and an md element's own. */
    fun of(state: SchedulerState, key: String): Set<String> {
        val out = LinkedHashSet<String>()
        mdId(key)?.let { id -> state.mdElements.firstOrNull { it.id == id }?.of?.let(out::addAll) }
        for (md in state.mdElements) if (key in md.of) out += MD_PREFIX + md.id
        for (pair in state.associations) {
            if (pair.a == key) out += pair.b else if (pair.b == key) out += pair.a
        }
        out -= key
        return out
    }

    /** [state] with [key] associated with exactly [keys] (itself left out): each pair added or taken out where it is stored. */
    fun withAssociated(state: SchedulerState, key: String, keys: Collection<String>): SchedulerState {
        val wanted = keys.toSet() - key
        val current = of(state, key)
        var next = state
        for (other in wanted - current) next = associate(next, key, other, on = true)
        for (other in current - wanted) next = associate(next, key, other, on = false)
        return next
    }

    /** [state] with [x] and [y] associated ([on]) or not, in the store that pair belongs to. */
    fun associate(state: SchedulerState, x: String, y: String, on: Boolean): SchedulerState {
        if (x == y || x.isBlank() || y.isBlank()) return state
        val md = mdId(x)?.let { it to y } ?: mdId(y)?.let { it to x }
        if (md != null) {
            val (id, other) = md
            // Both ways for two md elements: taken out of both, put in the first's.
            val next = state.mdElements.map { e ->
                when {
                    e.id == id && on && other !in e.of -> e.copy(of = e.of + other)
                    !on && e.id == id && other in e.of -> e.copy(of = e.of - other)
                    !on && mdId(other) == e.id && (MD_PREFIX + id) in e.of -> e.copy(of = e.of - (MD_PREFIX + id))
                    else -> e
                }
            }
            return if (next == state.mdElements) state else state.copy(mdElements = next)
        }
        val pair = if (x < y) ElementAssociation(x, y) else ElementAssociation(y, x)
        val has = pair in state.associations
        return when {
            on && !has -> state.copy(associations = state.associations + pair)
            !on && has -> state.copy(associations = state.associations - pair)
            else -> state
        }
    }

    /** What an older or broken payload holds, healed: blank keys, an element with itself, a pair out of order or twice. */
    fun healed(pairs: List<ElementAssociation>): List<ElementAssociation> =
        pairs.filter { it.a.isNotBlank() && it.b.isNotBlank() && it.a != it.b }
            .map { if (it.a < it.b) it else ElementAssociation(it.b, it.a) }
            .distinctBy { it.id }
}
