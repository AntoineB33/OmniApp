package org.example.project

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import org.example.project.ui.LocalInCallerRow

/**
 * `docs/general.md` § *caller*: a caller stands in a row. A scene drawing one field, drop-down or editor on its own puts
 * it in a row, as the app does — or every pop-up it opens is reported ([org.example.project.ui.CallerMustBeInARow]).
 */
@Composable
fun InARow(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalInCallerRow provides true, content = content)
}
