package org.example.project.ui

import androidx.compose.ui.semantics.SemanticsPropertyKey

/**
 * What `docs/general.md` speaks of, said in the semantics of what is drawn, so a check of a real scene (`GeneralMdCheck`)
 * reads the app's windows as the user sees them — never from what the code was handed. Rows and lists: [ListPartKey],
 * [RowDepthKey], [RowListKey].
 */
object GeneralMdMarks {
    /** A Search window (`docs/general.md` § *types of windows*: every window is one), by its title. */
    val SearchWindow = SemanticsPropertyKey<String>("GeneralMd.SearchWindow")

    /** A window of the app's frame host (a tab of the app's tray): what it holds must be a Search window. */
    val Frame = SemanticsPropertyKey<String>("GeneralMd.Frame")

    /** A scrollbar shown (§ *window attributes*: *"Every list has a vertical scrollbar when not every row can fit"*). */
    val Scrollbar = SemanticsPropertyKey<Unit>("GeneralMd.Scrollbar")

    /** A head: a window's or a section's (§ *window attributes*: *"Every window has a header top"*) — no row of its list. */
    val Head = SemanticsPropertyKey<Unit>("GeneralMd.Head")

    /** A hint bubble under the pointer (a shortcut's): no window, no pop-up of a caller. */
    val Bubble = SemanticsPropertyKey<Unit>("GeneralMd.Bubble")
}
