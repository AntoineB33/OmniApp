package org.example.project.scheduler.domain

import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerState

/**
 * User 2026-12-16 (*"By default, a task element is associated with an md file"*; *"even the default value has a default
 * value and so on…"*): **the defaults of the values every element has** — its display mode, what it is associated with,
 * its parents and its notes ([ACTIONS]). The chain of [DefaultLevels], held by keys:
 *
 * - Level 0 is an element; level n ≥ 1 is the "New …" row `Creation/Kind[@n]` ([keyAt]), whose values are stored as any
 *   element's — by its key, in the same stores ([SchedulerState.displayModes], [SchedulerState.associations], the element
 *   links, the md elements' `of`). No second store.
 * - A level holds its own value once it has one, or once it is marked so ([SchedulerState.heldValues], for an empty one);
 *   otherwise it **follows** the next level, and past the last the app's own ([builtInNotes]).
 * - What an element reads: its display mode and its notes **follow** its kind's default until it has its own (a task's
 *   notes are an md file of its own, made the first time they are written — never one stored per task in advance); what
 *   it is associated with and its parents are relations, read from the other side too, so they are **given** to it when it
 *   is made ([settleNew]).
 */
object ElementDefaults {
    val ACTIONS: Set<AddedAction> =
        setOf(AddedAction.ElementDisplayMode, AddedAction.ElementAssociations, AddedAction.ElementParents, AddedAction.ElementMd)

    /** The kinds whose elements have a "New …" row and are elements of the account. */
    val KINDS: List<Kind> = listOf(
        Kind.Task, Kind.Category, Kind.Alarm, Kind.Timer, Kind.Chrono, Kind.Quota, Kind.Reminder, Kind.WorkplaceSetup, Kind.Md,
        Kind.Audio, Kind.Playlist,
    )

    private val CREATION: String = Kind.Creation.name + "/"

    fun isCreationKey(key: String): Boolean = key.startsWith(CREATION)

    /** The key of the "New …" row of [kind] at [level] ≥ 1. */
    fun keyAt(kind: Kind, level: Int): String = CREATION + DefaultLevels.creationId(kind, level)

    /** The kind and level [key] stands at: 0 for an element of [KINDS], n for a "New …" row; null for any other key. */
    fun levelOfKey(key: String): Pair<Kind, Int>? {
        if (isCreationKey(key)) {
            val id = key.removePrefix(CREATION)
            val kind = KINDS.firstOrNull { it.name == id.substringBefore('@') } ?: return null
            val level = if ('@' in id) id.substringAfter('@').toIntOrNull()?.takeIf { it in 2..DefaultLevels.MAX_LEVEL } ?: return null else 1
            return kind to level
        }
        val kind = KINDS.firstOrNull { it.name == key.substringBefore('/') } ?: return null
        return kind to 0
    }

    /** The key of [key]'s default: the next level's "New …" row; null past the deepest level. */
    fun defaultKeyOf(key: String): String? {
        val (kind, level) = levelOfKey(key) ?: return null
        return if (level + 1 > DefaultLevels.MAX_LEVEL) null else keyAt(kind, level + 1)
    }

    fun heldId(key: String, action: AddedAction): String = key + "|" + action.name

    /** Whether [key] holds its own value of [action] though it may be empty. */
    fun held(state: SchedulerState, key: String, action: AddedAction): Boolean =
        state.heldValues.isNotEmpty() && heldId(key, action) in state.heldValues

    /** The deepest level of [kind] anything of [ACTIONS] is stored at: past it, every level follows the app's. */
    private fun deepest(state: SchedulerState, kind: Kind): Int {
        var max = 1
        fun see(key: String) {
            if (!isCreationKey(key)) return
            val (k, level) = levelOfKey(key) ?: return
            if (k == kind && level > max) max = level
        }
        state.displayModes.forEach { see(it.element) }
        state.associations.forEach { see(it.element) }
        state.elementLinks.forEach { see(it.child) }
        state.mdElements.forEach { md -> md.of.forEach(::see) }
        state.heldValues.forEach { see(it.substringBefore('|')) }
        return max
    }

    /** The first key along [key]'s chain (itself included) that [holds], or is marked held for [action]; null: the app's. */
    private fun resolvedKey(state: SchedulerState, key: String, action: AddedAction, holds: (String) -> Boolean): String? {
        val (kind, _) = levelOfKey(key) ?: return key.takeIf(holds)
        val last = deepest(state, kind)
        var k: String? = key
        while (k != null) {
            if (holds(k) || held(state, k, action)) return k
            val next = defaultKeyOf(k) ?: return null
            if (levelOfKey(next)!!.second > last) return null
            k = next
        }
        return null
    }

    /** [key]'s display mode: its own, else its default's, else a plain row. */
    fun modeOf(state: SchedulerState, key: String): DisplayMode {
        if (state.displayModes.isEmpty()) return DisplayMode.Row
        val own = state.displayModes.firstOrNull { it.element == key }
        if (own != null) return own.mode
        if (levelOfKey(key) == null) return DisplayMode.Row
        val at = resolvedKey(state, key, AddedAction.ElementDisplayMode) { k -> state.displayModes.any { it.element == k } } ?: return DisplayMode.Row
        return state.displayModes.firstOrNull { it.element == at }?.mode ?: DisplayMode.Row
    }

    /** The "associations" list of a "New …" row [key]: its own, else its default's. An element's own ([Associations.of]). */
    fun associationsOf(state: SchedulerState, key: String): Set<String> {
        if (!isCreationKey(key)) return Associations.of(state, key)
        val at = resolvedKey(state, key, AddedAction.ElementAssociations) { Associations.of(state, it).isNotEmpty() } ?: return emptySet()
        return Associations.of(state, at)
    }

    /** A "New …" row [key]'s parents: its own, else its default's. An element's own. */
    fun parentsOf(state: SchedulerState, key: String): List<String> {
        if (!isCreationKey(key)) return ElementTree.parentsOf(state, key)
        val at = resolvedKey(state, key, AddedAction.ElementParents) { k -> state.elementLinks.any { it.child == k } } ?: return emptyList()
        return ElementTree.parentsOf(state, at)
    }

    /**
     * [key]'s notes ([MdDomain.associatedWith]), and whether they are its default's ([followed]: shown as its own, made its
     * own the first time one is written). Past every level, the app's ([builtInNotes]).
     */
    data class Notes(val mds: List<MdElement>, val followed: Boolean)

    /** The app's own notes of a new [kind]: a task, an md file of its own (user 2026-12-16), empty. Other kinds, none. */
    fun builtInNotes(kind: Kind): List<MdElement> = if (kind == Kind.Task) listOf(MdElement(id = "", text = "")) else emptyList()

    fun notesOf(state: SchedulerState, key: String): Notes {
        val own = MdDomain.associatedWith(state, key)
        if (own.isNotEmpty() || held(state, key, AddedAction.ElementMd)) return Notes(own, followed = false)
        val (kind, _) = levelOfKey(key) ?: return Notes(own, followed = false)
        val next = defaultKeyOf(key) ?: return Notes(builtInNotes(kind), followed = true)
        val at = resolvedKey(state, next, AddedAction.ElementMd) { MdDomain.associatedWith(state, it).isNotEmpty() }
            ?: return Notes(builtInNotes(kind), followed = true)
        return Notes(MdDomain.associatedWith(state, at), followed = true)
    }

    /** [keys] each given md elements of their own with [texts], their followed notes made theirs. */
    fun ownNotes(state: SchedulerState, keys: List<String>, texts: List<String>): List<MdElement> {
        var mds = state.mdElements
        for (key in keys) for (text in texts) mds = MdDomain.added(mds, MdDomain.mintId(mds.map { it.id }), listOf(key), text)
        return mds
    }

    /**
     * User 2026-12-16: **a value of [ACTIONS] moved along the chain** — [toKeys] given [fromKey]'s value (read as it
     * follows). Notes are copied (each target its own md files with their text, never one shared); the rest is set.
     */
    fun moved(state: SchedulerState, action: AddedAction, fromKey: String, toKeys: List<String>): List<SchedulerIntent> =
        when (action) {
            AddedAction.ElementDisplayMode -> listOf(SchedulerIntent.SetDisplayModes(toKeys, modeOf(state, fromKey)))
            AddedAction.ElementAssociations -> {
                val with = associationsOf(state, fromKey)
                toKeys.map { SchedulerIntent.SetAssociated(it, (with - it).toList()) }
            }
            AddedAction.ElementParents -> {
                val parents = parentsOf(state, fromKey).toSet()
                toKeys.flatMap { to ->
                    val own = ElementTree.parentsOf(state, to).toSet()
                    (parents - own).flatMap { ElementTree.parentIntents(state, listOf(to), it, on = true) } +
                        (own - parents).flatMap { ElementTree.parentIntents(state, listOf(to), it, on = false) } +
                        listOfNotNull(SchedulerIntent.SetHeld(heldId(to, action), true).takeIf { isCreationKey(to) })
                }
            }
            AddedAction.ElementMd -> {
                val texts = notesOf(state, fromKey).mds.map { it.text }
                val without = toKeys.fold(state) { s, to -> Associations.apart(s, to, noteKeys(s, to)) }
                toKeys.mapNotNull { withoutNotes(state, it) } + SchedulerIntent.SetMdElements(ownNotes(without, toKeys, texts)) +
                    toKeys.filter(::isCreationKey).map { SchedulerIntent.SetHeld(heldId(it, action), true) }
            }
            else -> emptyList()
        }

    private fun noteKeys(state: SchedulerState, key: String): List<String> = MdDomain.associatedWith(state, key).map { MdDomain.keyOf(it.id) }

    private fun withoutNotes(state: SchedulerState, key: String): SchedulerIntent? =
        noteKeys(state, key).takeIf { it.isNotEmpty() }?.let { SchedulerIntent.Dissociate(key, it) }

    /** "Back to its default value" of a "New …" row [key]: its own value of [action] taken out, so it follows again. */
    fun cleared(state: SchedulerState, action: AddedAction, key: String): List<SchedulerIntent> =
        when (action) {
            AddedAction.ElementDisplayMode -> listOf(SchedulerIntent.SetDisplayModes(listOf(key), null))
            AddedAction.ElementAssociations -> listOf(SchedulerIntent.SetAssociated(key, emptyList()))
            AddedAction.ElementParents -> ElementTree.parentsOf(state, key).flatMap { ElementTree.parentIntents(state, listOf(key), it, on = false) }
            AddedAction.ElementMd -> listOfNotNull(withoutNotes(state, key))
            else -> emptyList()
        } + SchedulerIntent.SetHeld(heldId(key, action), false)

    /** The keys of the elements [after] holds and [before] did not, of the kinds whose "New …" row gives them something. */
    private fun madeKeys(before: SchedulerState, after: SchedulerState): List<String> {
        val out = ArrayList<String>()
        if (after.tasks !== before.tasks && after.tasks.size > before.tasks.size) {
            after.tasks.keys.filterNot(before.tasks::containsKey).mapTo(out, SearchDomain::taskKey)
        }
        fun <T> list(kind: Kind, b: List<T>, a: List<T>, id: (T) -> String) {
            if (a === b || a.size <= b.size) return
            val had = b.mapTo(HashSet(), id)
            a.map(id).filterNot { it in had }.mapTo(out) { kind.name + "/" + it }
        }
        list(Kind.Category, before.categories, after.categories) { it.id.value }
        list(Kind.Alarm, before.alarms, after.alarms) { it.id }
        list(Kind.Timer, before.timers, after.timers) { it.id }
        list(Kind.Chrono, before.chronos, after.chronos) { it.id }
        list(Kind.Quota, before.quotas, after.quotas) { it.id }
        list(Kind.Reminder, before.chores, after.chores) { it.id.ifEmpty { it.title } }
        list(Kind.WorkplaceSetup, before.workplaceSetups, after.workplaceSetups) { it.id }
        list(Kind.Md, before.mdElements, after.mdElements) { it.id }
        list(Kind.Audio, before.audios, after.audios) { it.id }
        list(Kind.Playlist, before.playlists, after.playlists) { it.id }
        return out
    }

    /**
     * User 2026-12-16: **a new element given its kind's relations** — the "associations" list and the parents of its "New …"
     * row, read as that row follows (the md elements about that row are its notes, which follow: [notesOf]). Applied after
     * every reduction, free while no "New …" row holds a relation.
     */
    fun settleNew(before: SchedulerState, after: SchedulerState, apply: (SchedulerState, List<SchedulerIntent>) -> SchedulerState): SchedulerState {
        if (after === before) return after
        val any = after.associations.any { isCreationKey(it.element) } || after.elementLinks.any { isCreationKey(it.child) }
        if (!any) return after
        var next = after
        for (key in madeKeys(before, after)) {
            val (kind, _) = levelOfKey(key) ?: continue
            val row = keyAt(kind, 1)
            for (other in associationsOf(after, row)) next = Associations.with(next, key, other, on = true)
            // As any parent is given: a task's are its places in the tree and its categories ([ElementTree.parentIntents]).
            for (parent in parentsOf(after, row)) next = apply(next, ElementTree.parentIntents(next, listOf(key), parent, on = true))
        }
        return next
    }

    /** What an older or broken payload holds, healed: a blank or malformed mark, twice. */
    fun healedHeld(ids: List<String>): List<String> = ids.filter { '|' in it && it.substringBefore('|').isNotBlank() }.distinct()
}
