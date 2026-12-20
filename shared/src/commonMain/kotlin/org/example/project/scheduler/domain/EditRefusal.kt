package org.example.project.scheduler.domain

import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/general/window_row.md` § *user edit errors* (user 2026-12-20): *"When a user change gives an error, the direct parent
 * row P of the row A the user used to do this change goes red, shows an error message, a more detailed error message in its
 * hover bubble, and the user's change isn't really applied but still displayed like it is until A gets hidden again."*
 *
 * **What the reducer answers to an edit it refuses** — the one shape of every refusal, made by [refused] alone. The state
 * stays what it was ([refused]'s `before`): nothing of the change is written, no History Unit, nothing synced. This carries
 * what to say ([warning], [why]) and the change as it would have been ([shown]), for the row the change was made from to
 * draw: `ui/EditRefusals.kt` turns it into P's [RowProblem] and shows [shown] until A is hidden. Where no row claims it,
 * [SchedulerState.categoryRuleError] (set with it) is the app's one notice of a refused edit.
 *
 * Local-only view state, never persisted nor synced (as [SchedulerState.categoryRuleError]). Equal by identity: a refusal
 * is an event, and [shown] is a whole state no comparison should walk.
 */
class EditRefusal(
    /** What is wrong, on P: a few words. */
    val warning: String,
    /** Why, at length: P's bubble. */
    val why: String,
    /** The account as the change would have left it — what is displayed while P is red. Null: nothing to show. */
    val shown: SchedulerState?,
) {
    /** P's red row: [warning] on it, [why] and what happens meanwhile in its bubble. */
    fun rowProblem(): RowProblem =
        RowProblem(warning, why.trim().trimEnd('.').replaceFirstChar { it.lowercaseChar() }, MEANWHILE)

    override fun toString(): String = "EditRefusal($warning: $why)"

    companion object {
        /** What happens while P is red ([RowProblem.meanwhile]). */
        const val MEANWHILE: String =
            "The change is shown as made, but nothing of it is written: the account keeps what it held before, which the " +
                "app and the schedulers read. It goes once the row it was made from is hidden."

        /**
         * **The one funnel of a refused edit**: [before] as it was, carrying the refusal. [notice] is the app's notice
         * where no row claims it ([SchedulerState.categoryRuleError]); by default [why].
         */
        fun refused(before: SchedulerState, shown: SchedulerState?, warning: String, why: String, notice: String = why): SchedulerState =
            before.copy(categoryRuleError = notice, editRefusal = EditRefusal(warning, why, shown?.copy(editRefusal = null, categoryRuleError = null)))

        /** A task named in a message. */
        fun quoted(state: SchedulerState, taskId: org.example.project.scheduler.model.TaskId?): String =
            "\"" + SchedulerDomain.taskTitleLabel(taskId?.let { state.tasks[it]?.title }.orEmpty()) + "\""
    }
}
