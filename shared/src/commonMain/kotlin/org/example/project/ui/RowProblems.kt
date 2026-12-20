package org.example.project.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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

/** What is wrong, on the red row, then a button per fix (user 2026-12-16: *"The red row can also get buttons to solve the issue"*). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProblemText(problem: RowProblem, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(
            text = problem.warning,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
        for (fix in problem.fixes) Box(Modifier.semantics { contentDescription = "fix: " + fix.label }) { FrameButton(fix.label, onClick = fix.apply) }
    }
}

/** A red row that is its problem alone. */
@Composable
internal fun ProblemRow(problem: RowProblem) {
    InfoHint(text = problem.info) {
        Box(Modifier.fillMaxWidth().redRow(problem).padding(horizontal = 8.dp, vertical = 4.dp)) { ProblemText(problem) }
    }
}

/**
 * A row drawn by its own code, made red around it while it holds [problem]: the warning under it, its bubble saying why.
 * The tree's P of a refused change ([EditRefusals]), whose row is the tree's own `TaskRow`.
 */
@Composable
internal fun ProblemFrame(problem: RowProblem?, content: @Composable () -> Unit) {
    if (problem == null) return content()
    InfoHint(text = problem.info) {
        androidx.compose.foundation.layout.Column(Modifier.redRow(problem).semantics { contentDescription = "red row: " + problem.warning }) {
            content()
            ProblemText(problem, Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
        }
    }
}
