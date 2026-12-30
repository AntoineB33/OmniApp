package org.example.project.scheduler.domain

import org.example.project.scheduler.state.SchedulerState

/**
 * [other] is in the "associations" list of [element], both by key ([Associations]), at [rank] in it: put back by a Ctrl+Z, it
 * stands where it was. Synced.
 */
data class ElementAssociation(val element: String, val other: String, val rank: Double = 0.0) {
    val id: String get() = "$element|$other"
}

/**
 * **An element's "associations" list** (`docs/general/window_row.md` § *Elements*: *"Every element has the lists "categories" and
 * "associations" that can contain any element. … a list shows which have this element in associations."*). No parent and no
 * child, and **one way**: what an element has in its list ([of]) does not have it in theirs; those that do are [having]. The one
 * funnel every reading and writing goes through:
 *
 * - An md element's list is its own [MdElement.of] (user rule 2026-11-19).
 * - Any other element's is its rows of [SchedulerState.associations].
 *
 * What goes with an element whichever of the two has the other in its list — its notes, its timers — is [either].
 */
object Associations {
    private val MD_PREFIX: String = SearchDomain.Kind.Md.name + "/"

    private fun mdId(key: String): String? = key.takeIf { it.startsWith(MD_PREFIX) }?.removePrefix(MD_PREFIX)

    /** What [key] has in its list, in the order it was put there. */
    fun of(state: SchedulerState, key: String): Set<String> {
        mdId(key)?.let { id -> return state.mdElements.firstOrNull { it.id == id }?.of.orEmpty().filterTo(LinkedHashSet()) { it != key } }
        return state.associations.filter { it.element == key }.sortedBy { it.rank }.mapTo(LinkedHashSet()) { it.other }
    }

    /** The elements that have [key] in their list ("New …" rows aside: they are none). */
    fun having(state: SchedulerState, key: String): Set<String> {
        val out = LinkedHashSet<String>()
        for (md in state.mdElements) if (key in md.of) out += MD_PREFIX + md.id
        for (row in state.associations) if (row.other == key && !ElementDefaults.isCreationKey(row.element)) out += row.element
        out -= key
        return out
    }

    /** What [key] has in its list, then what has it in theirs. */
    fun either(state: SchedulerState, key: String): Set<String> = of(state, key) + having(state, key)

    /** [state] with [other] in the list of [element] ([on]) or not. Never itself. */
    fun with(state: SchedulerState, element: String, other: String, on: Boolean): SchedulerState {
        if (element == other || element.isBlank() || other.isBlank()) return state
        mdId(element)?.let { id ->
            val md = state.mdElements.firstOrNull { it.id == id } ?: return state
            if ((other in md.of) == on) return state
            val list = if (on) md.of + other else md.of - other
            return state.copy(mdElements = state.mdElements.map { if (it.id == id) it.copy(of = list) else it })
        }
        val list = state.associations.filter { it.element == element }
        val row = list.firstOrNull { it.other == other }
        if ((row != null) == on) return state
        if (row != null) return state.copy(associations = state.associations - row)
        return state.copy(associations = state.associations + ElementAssociation(element, other, list.maxOfOrNull { it.rank + 1.0 } ?: 0.0))
    }

    /** [state] with the list of [key] made of exactly [keys]. */
    fun withList(state: SchedulerState, key: String, keys: Collection<String>): SchedulerState {
        val now = of(state, key)
        val wanted = keys.toSet()
        val less = (now - wanted).fold(state) { s, other -> with(s, key, other, on = false) }
        return (wanted - now).fold(less) { s, other -> with(s, key, other, on = true) }
    }

    /** [state] with [key] in the lists of exactly [elements] ([having]). */
    fun withHaving(state: SchedulerState, key: String, elements: Collection<String>): SchedulerState {
        val now = having(state, key)
        val wanted = elements.filterNotTo(LinkedHashSet(), ElementDefaults::isCreationKey)
        val less = (now - wanted).fold(state) { s, element -> with(s, element, key, on = false) }
        return (wanted - now).fold(less) { s, element -> with(s, element, key, on = true) }
    }

    /** [state] with neither [key] in the list of any of [others] nor one of them in its own. */
    fun apart(state: SchedulerState, key: String, others: Collection<String>): SchedulerState =
        others.fold(state) { s, other -> with(with(s, key, other, on = false), other, key, on = false) }

    /** A copy of [from] ([to]) is associated with what it is: the same list, and in the list of each note about it. */
    fun copied(state: SchedulerState, from: String, to: String): SchedulerState {
        val listed = of(state, from).fold(state) { s, other -> with(s, to, other, on = true) }
        return MdDomain.about(state, from).fold(listed) { s, md -> with(s, MD_PREFIX + md.id, to, on = true) }
    }

    /**
     * What a row written before the lists were one way (2026-12-30) said, two elements associated with each other: each in the
     * other's list. A "New …" row is in none's: it said what a new element is given.
     */
    fun eachOther(a: String, b: String): List<ElementAssociation> =
        listOf(ElementAssociation(a, b), ElementAssociation(b, a))
            .filterNot { ElementDefaults.isCreationKey(it.other) && !ElementDefaults.isCreationKey(it.element) }

    /** What an older or broken payload holds, healed: a blank key, an element in its own list, a row twice, an md element's (its list is its own). */
    fun healed(rows: List<ElementAssociation>): List<ElementAssociation> =
        rows.filter { it.element.isNotBlank() && it.other.isNotBlank() && it.element != it.other && mdId(it.element) == null }.distinctBy { it.id }
}
