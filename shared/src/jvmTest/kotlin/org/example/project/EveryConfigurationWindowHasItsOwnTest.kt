package org.example.project

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.AddedActionHandlers
import org.example.project.ui.SearchRowOpeners
import org.example.project.ui.SearchTreeList
import org.example.project.ui.SearchWindow

/**
 * `docs/general/window_row.md`: *"Every window is associated to another search window called its search configuration window."* A
 * ▾ window is a window too, at whatever depth: its bar has the ▾ that opens ITS search configuration window. Until
 * 2026-12-07 the ▾ stopped at the third level.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class EveryConfigurationWindowHasItsOwnTest {
    private val openers = SearchRowOpeners(onOpenTaskEdit = {}, onOpenCategory = {}, onOpenPeriodKind = {}, onEditAlarmOrTimer = {}, onEditReminder = {})
    private val handlers =
        AddedActionHandlers(
            onStartNow = {}, onEdit = {}, onGoToTaskTree = {}, onDeepCopyCell = {}, onOpenResilienceSearch = {},
            onOpenKindSearch = {}, timerRun = { _, _ -> }, reminderEditor = {}, onCreate = {},
            onDuplicate = { _, _ -> emptyList() }, onPlaceOnCalendar = {},
        )

    private fun arrowsShown(depth: Int): Int {
        val menus = org.example.project.ui.TransientMenuHost()
        val scene = onEdt {
            ImageComposeScene(900, 700, density = Density(1f)) {
                CompositionLocalProvider(org.example.project.ui.LocalTransientMenuHost provides menus) {
                    Box(Modifier.fillMaxSize()) {
                        SearchWindow(
                            state = SchedulerState.empty(), openers = openers, onStartTaskNow = {}, onGoToTaskTree = { _, _ -> },
                            onDeepCopyCell = {}, actionHandlers = handlers, onIntent = {}, onDismiss = {},
                            config = SearchDomain.CONFIGURATION_SEARCH, onConfigChange = {},
                            treeList = SearchTreeList(depth) {}, embedded = true, initialSize = Size(900f, 700f),
                        )
                    }
                }
            }
        }
        return try {
            repeat(3) { onEdt { scene.render() } }
            onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
                .count { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "▾" } }
        } finally {
            onEdt { scene.close() }
        }
    }

    @Test
    fun a_configuration_window_at_any_depth_has_its_own_configuration_button() {
        // The first level's ▾ window shows its bar's ▾ (and whatever else draws one); every deeper one shows as many.
        val first = arrowsShown(1)
        assertTrue(first >= 1, "the first ▾ window has no ▾")
        for (depth in listOf(3, 4, 7)) {
            assertEquals(first, arrowsShown(depth), "the ▾ window at depth $depth has no ▾ of its own")
        }
    }
}
