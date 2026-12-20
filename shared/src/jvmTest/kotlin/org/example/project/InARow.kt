package org.example.project

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import org.example.project.ui.LocalInCallerRow

/**
 * `docs/general/window_row.md` § *caller*: a caller stands in a row. A scene drawing one field, drop-down or editor on its own puts
 * it in a row, as the app does — or every pop-up it opens is reported ([org.example.project.ui.CallerMustBeInARow]).
 */
@Composable
fun InARow(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalInCallerRow provides true, content = content)
}

/**
 * `docs/general/window_row.md` § *UI components*: a row stands in a list of rows. A scene drawing rows on their own puts them in a
 * list, as the app does — or each is reported ([org.example.project.ui.callerRow]: "a row drawn in no list of rows").
 */
@Composable
fun InAList(content: @Composable () -> Unit) {
    val list = org.example.project.ui.rememberCallerList()
    org.example.project.ui.ProvideCallerList(list, content)
}
