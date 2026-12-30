package org.example.project.scheduler.domain

import org.example.project.scheduler.state.SchedulerState

/** A list of elements the user made on [element] and titled ([ElementLists]): [members] by key, in their order. Synced, one row each. */
data class ElementList(val id: String, val element: String, val title: String = "", val members: List<String> = emptyList())

/**
 * `docs/general/window_row.md` § *Elements*: *"any element can get … any lists of elements with any title"* — **the lists of
 * elements an element has beside its categories and its associations**, as many as the user makes, each named and filled from its
 * own action section. What they mean is the user's: nothing in the app reads them. The one place they are read and written; a
 * key naming what the account no longer holds is ignored, never removed (the rule of [ElementLink]).
 */
object ElementLists {
    /** The lists of [element], in the order they were made: put back by a Ctrl+Z, one stands where it was. */
    fun of(state: SchedulerState, element: String): List<ElementList> =
        state.elementLists.filter { it.element == element }.sortedBy { it.id.substringAfterLast('|').substringBefore('-').toLongOrNull(36) ?: Long.MAX_VALUE }

    /** The id of a list of [element] made now ([stamp], the instant): two devices that make one each make two. */
    fun idOf(element: String, stamp: Long, used: Collection<String> = emptyList()): String {
        val id = element + "|" + stamp.toString(36)
        return if (id !in used) id else generateSequence(2) { it + 1 }.map { "$id-$it" }.first { it !in used }
    }

    /** Copies of [lists] for [element]: each its own list there, whoever made the first. */
    fun copiedTo(lists: List<ElementList>, element: String): List<ElementList> =
        lists.map { it.copy(id = element + "|" + it.id.substringAfterLast('|'), element = element) }.distinctBy { it.id }

    /** [state] with the lists of [element] being exactly [lists]. */
    fun with(state: SchedulerState, element: String, lists: List<ElementList>): SchedulerState {
        if (element.isBlank() || ElementDefaults.isCreationKey(element)) return state
        val wanted = healed(lists.map { it.copy(element = element) }).associateByTo(LinkedHashMap()) { it.id }
        val next = state.elementLists.mapNotNull { row -> if (row.element == element) wanted.remove(row.id) else row } + wanted.values
        return if (next == state.elementLists) state else state.copy(elementLists = next)
    }

    /** What an older or broken payload holds, healed: a blank key, a list twice, a member twice. */
    fun healed(rows: List<ElementList>): List<ElementList> =
        rows.filter { it.id.isNotBlank() && it.element.isNotBlank() }
            .map { row -> row.copy(members = row.members.filter(String::isNotBlank).distinct()) }.distinctBy { it.id }
}
