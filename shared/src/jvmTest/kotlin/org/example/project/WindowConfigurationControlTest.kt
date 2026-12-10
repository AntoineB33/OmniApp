package org.example.project

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertTrue
import org.example.project.ui.AppWindowFrameContent
import org.example.project.ui.LocalWindowConfigurationControl
import org.example.project.ui.WindowFrameState

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class WindowConfigurationControlTest {
    @Test
    fun a_window_frame_renders_its_provided_search_configuration_control() {
        val scene = onEdt {
            ImageComposeScene(800, 600, density = Density(1f)) {
                CompositionLocalProvider(LocalWindowConfigurationControl provides { Text("▾") }) {
                    AppWindowFrameContent(
                        title = "Editor",
                        state = WindowFrameState("Editor#1", Offset.Zero, Size(500f, 400f)),
                        onClose = {},
                        sizeContext = "Editor",
                    ) {}
                }
            }
        }
        try {
            repeat(3) { onEdt { scene.render() } }
            val texts = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
                .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
                .map { it.text }
            assertTrue("▾" in texts, "the framed window omitted its search-configuration control")
        } finally {
            onEdt { scene.close() }
        }
    }
}
