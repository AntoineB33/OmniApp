package org.example.project.scheduler.domain

/**
 * User 2026-12-12 (*"the red warning mechanism is the same code used everywhere, simply the logic of finding out if there is
 * an error and the associated error message is specific to the context"*): **what is wrong with what a row holds** - the one
 * shape every check answers with, drawn one way (`ui/RowProblems.kt`: the row red, [warning] on it, [info] its bubble).
 * A context gives its check and these words, nothing else: a selector's elements ([SearchDomain.selectorProblem]),
 * element-value pairs ([SearchDomain.contextPairsOutcome]), the goals ([FormulaCoherence.rowProblem]).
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
) {
    /** The red row's info bubble. */
    val info: String get() = "Why: $why. $meanwhile"

    companion object {
        /** Several problems of one row as one, each thing said once; null: none. */
        fun of(problems: List<RowProblem>): RowProblem? = when (problems.size) {
            0 -> null
            1 -> problems.single()
            else -> RowProblem(
                problems.map { it.warning }.distinct().joinToString("; "),
                problems.map { it.why }.distinct().joinToString("; "),
                problems.map { it.meanwhile }.distinct().joinToString(" "),
            )
        }
    }
}
