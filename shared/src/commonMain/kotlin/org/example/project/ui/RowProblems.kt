package org.example.project.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.example.project.scheduler.domain.RowProblem

/*
 * The one drawing of a [RowProblem]: the row's background red ([redRow]), its warning on it ([ProblemText]), and the whole
 * row's info bubble saying why ([RowProblem.info], `InfoHint` around the row). [ItemResultRow] draws every list's row with
 * them; [ProblemRow] is the red row of a place that lists no row of its own (the calendar's head).
 */

/** The red of a row holding [problem]; nothing while there is none. */
@Composable
internal fun Modifier.redRow(problem: RowProblem?): Modifier =
    if (problem == null) this else background(MaterialTheme.colorScheme.errorContainer)

/** What is wrong, on the red row. */
@Composable
internal fun ProblemText(problem: RowProblem, modifier: Modifier = Modifier) {
    Text(
        text = problem.warning,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onErrorContainer,
        modifier = modifier,
    )
}

/** A red row that is its problem alone. */
@Composable
internal fun ProblemRow(problem: RowProblem) {
    InfoHint(text = problem.info) {
        Box(Modifier.fillMaxWidth().redRow(problem).padding(horizontal = 8.dp, vertical = 4.dp)) { ProblemText(problem) }
    }
}
