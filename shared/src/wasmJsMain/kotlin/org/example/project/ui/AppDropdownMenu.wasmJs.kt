package org.example.project.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.window.PopupProperties

/** The browser: a menu drawn in the window ([InWindowMenu]), placed by docs/general/window_row.md § caller — there is no other application's window for it to be under. */
@Composable
actual fun AppDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    offset: DpOffset,
    properties: PopupProperties,
    atPointer: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) { if (expanded) InWindowMenu(onDismissRequest, modifier, offset, properties, content = content) }
