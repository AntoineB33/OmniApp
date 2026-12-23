package org.example.project.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.example.project.scheduler.domain.ContextDomain

/**
 * docs/general/window_row.md (anomalies 2026-12-10, *"Everything must be in rows"*): **one row of a window** — its [id], the [name] its
 * line shows and its bar finds, and what it holds under that line ([content]: fields, buttons, a table), drawn INSIDE the
 * row, so a press anywhere on it is the row's. *"A row can vary in height, from standard row height to higher."*
 *
 * [fill]: the row takes the height the window's list shows — a part that scrolls itself (a table, a list of its own), which
 * a list of rows could otherwise only give an unbounded height. Any other row is as tall as its content, at most that.
 */
class WindowRow(
    val id: String,
    val name: String,
    val fill: Boolean = false,
    /** Null: the row is its line alone (a note, a count). */
    val content: (@Composable ColumnScope.() -> Unit)? = null,
)

/** What the bar of a window's Search window and its first row take, out of the window's height. */
private val ROWS_CHROME_HEIGHT = 96.dp

/**
 * docs/general/window_row.md: **a window is a Search window, its content rows** ([WindowRow]) — the list a drop-down shows
 * ([OptionSearchList], the one body of both), its bar, its ▾ configuration window, its scrollbar, its configuration the
 * window's context's ([contextId], [ContextDomain.frameContextId]) as the user left it. [AppWindowFrame] draws every
 * window of the app this way; nothing a window draws stands outside a row of it.
 */
@Composable
internal fun WindowRows(
    contextId: String,
    rows: List<WindowRow>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    /** The rows of a pop-up ([LocalPopupChrome]): as tall as they are, at most the height given ([popupSize]). */
    fitted: Boolean = false,
) {
    BoxWithConstraints(modifier) {
        val room = (maxHeight - ROWS_CHROME_HEIGHT).coerceAtLeast(RESULT_ROW_HEIGHT * 3)
        val byId = rows.associateBy { it.id }
        OptionSearchList(
            name = contextId.removePrefix(ContextDomain.FRAME_PREFIX),
            contextId = contextId,
            options = SearchOptions(
                options = rows.map { it.id to it.name },
                checked = null,
                onClick = {},
                under = { id ->
                    byId[id]?.let { row ->
                        row.content?.let { content ->
                            {
                                Column(
                                    if (row.fill) Modifier.fillMaxWidth().height(room) else Modifier.fillMaxWidth().heightIn(max = room),
                                ) { content(this) }
                            }
                        }
                    }
                },
            ),
            onDismiss = onDismiss,
            modifier = if (fitted) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
        )
    }
}
