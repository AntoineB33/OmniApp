package org.example.project.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import org.example.project.scheduler.domain.EditRefusal
import org.example.project.scheduler.domain.RowProblem
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/general/window_row.md` § *user edit errors* (user 2026-12-20): *"When a user change gives an error, the direct parent
 * row P of the row A the user used to do this change goes red, shows an error message, a more detailed error message in its
 * hover bubble, and the user's change isn't really applied but still displayed like it is until A gets hidden again."*
 *
 * **The UI half of the one funnel.** The reducer refuses ([EditRefusal.refused]: nothing written); a row that makes a change
 * makes it through [from], naming itself (A) and the surface drawing it. A refusal coming back is claimed: P (the row A hangs
 * under where the change is displayed) is red with [EditRefusal.rowProblem] ([problemOf], drawn by `ui/RowProblems.kt`), the
 * drawing shows the change as made ([displayed]), and the app's notice is dismissed — it stands only for a refusal no row
 * claims. It all goes when A is hidden ([hidden], [surfaceGone]) or the next change is made through [from].
 *
 * Every surface a change is made on goes through it: a drawing of the tree (`TaskTreeView`), an actions section
 * (`AddedActionList`) and, through [LocalChangeFromRow], what a row of one draws with callbacks of its own (the rules'
 * field, the calendar).
 *
 * One refusal shown at a time: the next change is made on what the account holds.
 */
class EditRefusals(
    /** The live state, read right after a change is dispatched (the reducer answers synchronously). */
    private val read: () -> SchedulerState,
    /** Takes down the app's notice of a refused edit (`DismissCategoryRuleError`) once a row has claimed it. */
    private val dismissNotice: () -> Unit,
) {
    /** A claimed refusal: made from row [rowA] of [surface], P being [parentP] of [parentSurface] (the same, but where A is at the top of a drawing hanging under a row of another). */
    class Shown internal constructor(
        val rowA: String,
        val parentP: String,
        val surface: Any,
        val parentSurface: Any,
        val refusal: EditRefusal,
        internal val patch: ChangePatch?,
    )

    var shown: Shown? by mutableStateOf(null)
        private set

    /**
     * [change] made from row [rowA] of [surface]. A refusal it brings back is claimed when [parentOf] names P in the change
     * as it would have been, over what the surface draws ([drawn]; null: the account); else [holder], the row the whole
     * surface hangs under, is P; with neither, the app's notice says it. [viewToo]: [change] may be a mere gesture (a
     * selection, a row opened), which takes no refusal down.
     */
    fun from(
        rowA: String,
        surface: Any,
        parentOf: (SchedulerState) -> String?,
        drawn: (() -> SchedulerState)? = null,
        holder: RefusalHolder? = null,
        viewToo: Boolean = false,
        change: () -> Unit,
    ) {
        val before = read()
        if (!viewToo) shown = null
        change()
        val after = read()
        val refusal = after.editRefusal
        if (refusal == null || refusal === before.editRefusal) {
            if (viewToo && shown != null && !sameAccount(before, after)) shown = null
            return
        }
        shown = null
        val patch = refusal.shown?.let { ChangePatch(before, it) }
        val base = drawn?.invoke() ?: after
        val p = parentOf(patch?.over(base) ?: base)
        val claimed =
            if (p != null) Shown(rowA, p, surface, surface, refusal, patch)
            else if (holder != null) Shown(rowA, holder.rowId, surface, holder.surface, refusal, patch)
            else return
        shown = claimed
        dismissNotice()
    }

    /** P's problem, when [rowId] of [surface] is P. */
    fun problemOf(rowId: String, surface: Any): RowProblem? =
        shown?.takeIf { it.parentP == rowId && it.parentSurface === surface }?.refusal?.rowProblem()

    /**
     * What [surface] draws for [state]: the refused change as made while it stands, over [state]'s own view (its selection,
     * what is open); [state] otherwise (what it changed has changed since, or the change is another drawing's).
     */
    fun displayed(surface: Any, state: SchedulerState): SchedulerState {
        val s = shown ?: return state
        if (s.surface !== surface) return state
        return s.patch?.over(state) ?: state
    }

    /** What the calendar draws for [state]: a refused edit of it as made, its blocks alone. */
    fun displayedCalendar(state: SchedulerState): SchedulerState {
        val patch = shown?.patch?.takeIf { it.changesPanels } ?: return state
        return patch.over(state)?.let { state.copy(panels = it.panels, hiddenPanels = it.hiddenPanels) } ?: state
    }

    /** Whether the refused change [surface] shows can no longer be laid over [state]: what it changed has changed since. */
    fun stale(surface: Any, state: SchedulerState): Boolean =
        shown?.let { s -> s.surface === surface && s.patch != null && s.patch.over(state) == null } == true

    /** Row [rowA] of [surface] is hidden: the refusal made from it goes. */
    fun hidden(rowA: String, surface: Any) {
        val s = shown ?: return
        if (s.rowA == rowA && s.surface === surface) shown = null
    }

    /** [surface] is no longer drawn: every row of it is hidden. */
    fun surfaceGone(surface: Any) {
        if (shown?.surface === surface) shown = null
    }

    /** Whether nothing a user's change writes moved from [a] to [b]. */
    private fun sameAccount(a: SchedulerState, b: SchedulerState): Boolean =
        a.cells === b.cells && a.lists === b.lists && a.tasks === b.tasks && a.panels === b.panels && a.userRules == b.userRules &&
            a.categories === b.categories && a.relativePriorityPins === b.relativePriorityPins && a.priorityWeightPins === b.priorityWeightPins
}

/** The row a whole drawing hangs under (an expanded row's sub-tree): P of a change made from its first level. */
class RefusalHolder(val surface: Any, val rowId: String)

/**
 * **A refused change as what it changed**, from [before] to the account it would have left ([after]): laid over whatever a
 * surface draws by [over], so the rest of the drawing stays live — the selection, what is open, a minute recorded meanwhile.
 */
internal class ChangePatch(before: SchedulerState, after: SchedulerState) {
    private val beforeState = before
    private val afterState = after
    private val cells = diff(before.cells, after.cells)
    private val lists = diff(before.lists, after.lists)
    private val tasks = diff(before.tasks, after.tasks)
    private val panels = if (before.panels === after.panels) emptyMap() else diff(placedByHand(before), placedByHand(after))
    /** What the levels hide of them: a block that repeats is there while its first occurrence does not show whole. */
    private val hidden =
        if (before.hiddenPanels === after.hiddenPanels) emptyMap() else diff(before.hiddenPanels.associateBy { it.id }, after.hiddenPanels.associateBy { it.id })
    /** The plan lays the others again as it goes: only what the user placed is the change. */
    private fun placedByHand(s: SchedulerState) = s.panels.filter(org.example.project.scheduler.domain.SchedulerDomain::isUsersEdit).associateBy { it.id }
    val changesPanels: Boolean get() = panels.isNotEmpty() || hidden.isNotEmpty()

    // What [over] last answered: a surface asks at every composition, mostly for the same state.
    private var lastOf: SchedulerState? = null
    private var last: SchedulerState? = null

    /** [state] with the change made; null where what it changed is no longer what it was made on. */
    fun over(state: SchedulerState): SchedulerState? {
        if (lastOf === state) return last
        val made = make(state)
        lastOf = state
        last = made
        return made
    }

    private fun make(state: SchedulerState): SchedulerState? {
        if (cells.any { (id, c) -> state.cells[id] != c.first } || tasks.any { (id, t) -> state.tasks[id]?.copy(record = emptyList()) != t.first?.copy(record = emptyList()) }) return null
        // A drawing cuts its own top list from the row above it ([org.example.project.scheduler.state.projectSearchSubtree]).
        if (lists.any { (id, l) -> state.lists[id]?.copy(parentCellId = null) != l.first?.copy(parentCellId = null) }) return null
        val b = beforeState
        val a = afterState
        return state.copy(
            cells = state.cells.patched(cells) { _, new -> new },
            lists = state.lists.patched(lists) { old, new -> if (old == null) new else new.copy(parentCellId = old.parentCellId) },
            tasks = state.tasks.patched(tasks) { old, new -> if (old == null) new else new.copy(record = old.record) },
            panels = if (panels.isEmpty()) state.panels else state.panels.filterNot { it.id in panels } + panels.values.mapNotNull { it.second },
            hiddenPanels = if (hidden.isEmpty()) state.hiddenPanels else state.hiddenPanels.filterNot { it.id in hidden } + hidden.values.mapNotNull { it.second },
            userRules = if (a.userRules == b.userRules) state.userRules else a.userRules,
            categories = if (a.categories === b.categories) state.categories else a.categories,
            relativePriorityPins = if (a.relativePriorityPins === b.relativePriorityPins) state.relativePriorityPins else a.relativePriorityPins,
            priorityWeightPins = if (a.priorityWeightPins === b.priorityWeightPins) state.priorityWeightPins else a.priorityWeightPins,
        )
    }

    private fun <K, V : Any> diff(before: Map<K, V>, after: Map<K, V>): Map<K, Pair<V?, V?>> {
        if (before === after) return emptyMap()
        val out = LinkedHashMap<K, Pair<V?, V?>>()
        for ((k, v) in after) before[k].let { if (it !== v && it != v) out[k] = it to v }
        for ((k, v) in before) if (k !in after) out[k] = v to null
        return out
    }

    private fun <K, V : Any> Map<K, V>.patched(changes: Map<K, Pair<V?, V?>>, merge: (old: V?, new: V) -> V): Map<K, V> {
        if (changes.isEmpty()) return this
        val out = LinkedHashMap(this)
        for ((k, c) in changes) c.second.let { new -> if (new == null) out.remove(k) else out[k] = merge(this[k], new) }
        return out
    }
}

/** The app's [EditRefusals]; null where no app provides one (a drawing in a test): a refusal then stays the app's notice. */
val LocalEditRefusals = staticCompositionLocalOf<EditRefusals?> { null }

/** The surface the rows drawn here are of ([EditRefusals.problemOf]); null outside one. */
internal val LocalRefusalSurface = staticCompositionLocalOf<Any?> { null }

/** The row the drawing composed here hangs under, given by the list holding it ([EditRefusals.from]'s `holder`). */
internal val LocalRefusalHolder = androidx.compose.runtime.compositionLocalOf<RefusalHolder?> { null }

/**
 * **How what a row draws makes a change of its own** — given by the list drawing the row, for a control whose callback is
 * not the list's (the rules' field, the calendar): the change it is handed is made from that row ([EditRefusals.from]).
 * Outside such a row, it is simply made.
 */
internal val LocalChangeFromRow = androidx.compose.runtime.compositionLocalOf<((() -> Unit) -> Unit)?> { null }

/** The account a row's changes are worked out on, where what it draws may show a refused change as made ([EditRefusals.displayed]). */
internal val LocalHeldAccount = androidx.compose.runtime.compositionLocalOf<SchedulerState?> { null }
