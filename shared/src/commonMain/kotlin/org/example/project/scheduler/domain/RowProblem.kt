package org.example.project.scheduler.domain

/**
 * User 2026-12-12 (*"the red warning mechanism is the same code used everywhere, simply the logic of finding out if there is
 * an error and the associated error message is specific to the context"*): **what is wrong with what a row holds** - the one
 * shape every check answers with, drawn one way (`ui/RowProblems.kt`: the row red, [warning] on it, [info] its bubble, and
 * a button per [fixes]).
 * A context gives its check and these words, nothing else: a selector's elements ([SearchDomain.selectorProblem]),
 * element-value pairs ([SearchDomain.contextPairsOutcome]), the goals ([FormulaCoherence.rowProblem]), a change the reducer
 * refused ([EditRefusal.rowProblem], on the parent row of the row it was made from).
 *
 * What is wrong with a text as it is typed in a field (a formula, a date, a name) is the field's, said under it: no row holds it yet.
 */
data class RowProblem(
    /** What is wrong, on the row. */
    val warning: String,
    /** Why it is, at length: no capital, no full stop. */
    val why: String,
    /** What happens while the row is red: the action does nothing, the goal is read as it was before... Sentences. */
    val meanwhile: String,
    /**
     * User 2026-12-16 (*"The red row can also get buttons to solve the issue"*): what solves it, each a button on the red row.
     * The check says what is wrong; the place holding what the row holds gives the fix ([withFix]), since it alone can change it.
     */
    val fixes: List<RowFix> = emptyList(),
    /** The keys of the elements the problem is about (one of another kind…): what a fix taking them out reads. */
    val keys: List<String> = emptyList(),
) {
    /** The red row's info bubble. */
    val info: String get() = "Why: $why. $meanwhile" + if (fixes.isEmpty()) "" else " Its buttons solve it: " + fixes.joinToString(", ") { "\"${it.label}\"" } + "."

    /** This problem with one more button solving it. */
    fun withFix(label: String, apply: () -> Unit): RowProblem = copy(fixes = fixes + RowFix(label, apply))

    companion object {
        /** Several problems of one row as one, each thing said once; null: none. */
        fun of(problems: List<RowProblem>): RowProblem? = when (problems.size) {
            0 -> null
            1 -> problems.single()
            else -> RowProblem(
                problems.map { it.warning }.distinct().joinToString("; "),
                problems.map { it.why }.distinct().joinToString("; "),
                problems.map { it.meanwhile }.distinct().joinToString(" "),
                problems.flatMap { it.fixes }.distinctBy { it.label },
                problems.flatMap { it.keys }.distinct(),
            )
        }

        /** The label of the fix taking out of a selector the elements it cannot act on. */
        const val TAKE_THEM_OUT: String = "Take them out"

        /** The label of the fix setting element-value pairs back to what the account holds. */
        const val BACK_TO_ACCOUNT: String = "Back to the account's values"
    }
}

/** User 2026-12-16: **a button of a red row** solving its problem ([RowProblem.fixes]). Equal by label: [apply] is the place's. */
class RowFix(val label: String, val apply: () -> Unit) {
    override fun equals(other: Any?): Boolean = other is RowFix && other.label == label
    override fun hashCode(): Int = label.hashCode()
    override fun toString(): String = "RowFix($label)"
}
