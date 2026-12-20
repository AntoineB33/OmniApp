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
 * One refusal shown at a time: the next change is made on what the account holds.
 */
class EditRefusals(
    /** The live state, read right after a change is dispatched (the reducer answers synchronously). */
    private val read: () -> SchedulerState,
    /** Takes down the app's notice of a refused edit (`DismissCategoryRuleError`) once a row has claimed it. */
    private val dismissNotice: () -> Unit,
) {
    /** A claimed refusal: made from row [rowA] of [surface], P being [parentP]. */
    class Shown(val rowA: String, val parentP: String, val surface: Any, val refusal: EditRefusal, internal val held: SchedulerState)

    var shown: Shown? by mutableStateOf(null)
        private set

    /**
     * [change] made from row [rowA] of [surface]. A refusal it brings back is claimed when [parentOf] names P in the change
     * as it would have been; otherwise the app's notice says it.
     */
    fun from(rowA: String, surface: Any, parentOf: (SchedulerState) -> String?, change: () -> Unit) {
        shown = null
        val before = read().editRefusal
        change()
        val refusal = read().editRefusal ?: return
        if (refusal === before) return
        val p = parentOf(refusal.shown ?: read()) ?: return
        shown = Shown(rowA, p, surface, refusal, read())
        dismissNotice()
    }

    /** P's problem, when [rowId] is P. */
    fun problemOf(rowId: String): RowProblem? = shown?.takeIf { it.parentP == rowId }?.refusal?.rowProblem()

    /**
     * What [surface] draws for [state]: the refused change as made while it stands, made over that very tree; [state]
     * otherwise (the tree has moved on since, or the change is another drawing's).
     */
    fun displayed(surface: Any, state: SchedulerState): SchedulerState {
        val s = shown ?: return state
        if (s.surface !== surface) return state
        val held = s.held
        if (state.cells !== held.cells || state.lists !== held.lists || state.tasks !== held.tasks) return state
        return s.refusal.shown ?: state
    }

    /** Row [rowA] of [surface] is hidden: the refusal made from it goes. */
    fun hidden(rowA: String, surface: Any) {
        val s = shown ?: return
        if (s.rowA == rowA && s.surface === surface) shown = null
    }

    /** [surface] is no longer drawn: every row of it is hidden. */
    fun surfaceGone(surface: Any) {
        if (shown?.surface === surface) shown = null
    }
}

/** The app's [EditRefusals]; null where no app provides one (a drawing in a test): a refusal then stays the app's notice. */
val LocalEditRefusals = staticCompositionLocalOf<EditRefusals?> { null }
