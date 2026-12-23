package org.example.project

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.project.ui.SECTION_SEPARATOR_THICKNESS
import org.example.project.ui.SectionPlace
import org.example.project.ui.SectionShown
import org.example.project.ui.SectionsLayout
import org.example.project.ui.SectionsPlaced

/**
 * The three sections of a window ([SectionsLayout]). docs/general/window_row.md § Pop-up windows: *"The pop-up window must never be bigger
 * than its list"* — a pop-up is as tall as the taller of its two sides; a window of the app keeps the height it has,
 * whatever its lists hold (user 2026-11-27: *"showing/hiding a section should not change the size of the window"*).
 */
@OptIn(androidx.compose.ui.InternalComposeUiApi::class)
class SectionsLayoutTest {
    /** What was laid out in 804 x 600 with lists of these heights: the whole, the two right sections, the places. */
    private class Laid(val whole: IntSize, val left: IntSize, val top: IntSize, val bottom: IntSize, val placed: SectionsPlaced)

    private fun laid(fitted: Boolean, left: Int, top: Int, bottom: Int, topShare: Float = 0.5f): Laid {
        val sizes = HashMap<String, IntSize>()
        var placed: SectionsPlaced? = null
        val scene = onEdt {
            ImageComposeScene(804, 600, density = Density(1f)) {
                fun list(name: String, place: SectionPlace, height: Int): Modifier = Modifier.layoutId(place).onSizeChanged { sizes[name] = it }.fillMaxWidth().heightIn(max = height.dp).height(height.dp)
                Box(Modifier.onSizeChanged { sizes["whole"] = it }) {
                    SectionsLayout(
                        fitted = fitted, left = SectionShown.Open, topRight = SectionShown.Open, bottomRight = SectionShown.Open,
                        leftShare = { 0.5f }, topRightShare = { topShare }, onPlaced = { placed = it },
                    ) {
                        Box(list("left", SectionPlace.Left, left))
                        Box(Modifier.layoutId(SectionPlace.VerticalLine).width(4.dp).fillMaxHeight())
                        Box(list("top", SectionPlace.TopRight, top))
                        Box(Modifier.layoutId(SectionPlace.HorizontalLine).fillMaxWidth().height(4.dp))
                        Box(list("bottom", SectionPlace.BottomRight, bottom))
                    }
                }
            }
        }
        try {
            // Twice: what the bottom right list measures is known to the next pass.
            onEdt { for (i in 1..4) scene.render(i * 16_000_000L) }
            return Laid(sizes.getValue("whole"), sizes.getValue("left"), sizes.getValue("top"), sizes.getValue("bottom"), assertNotNull(placed))
        } finally {
            onEdt { scene.close() }
        }
    }

    @Test
    fun a_pop_up_is_as_tall_as_the_taller_of_its_two_sides() {
        assertEquals(300, laid(fitted = true, left = 300, top = 100, bottom = 50).whole.height, "its left list, the taller")
        val right = laid(fitted = true, left = 60, top = 100, bottom = 50)
        assertEquals(100 + (right.whole.height - 150) + 50, right.whole.height)
        assertTrue(right.whole.height in 150..160, "its two right lists and the line between them: ${right.whole}")
        assertEquals(100 to 50, right.top.height to right.bottom.height, "both whole")
    }

    @Test
    fun two_right_lists_too_tall_together_share_the_pop_ups_height() {
        val both = laid(fitted = true, left = 60, top = 500, bottom = 500)
        assertEquals(600, both.whole.height, "never taller than what it is given")
        assertTrue(both.top.height in 290..300 && both.bottom.height in 290..310, "each its share: ${both.top}, ${both.bottom}")
        // One of them short: whole, the other taking what it leaves.
        val short = laid(fitted = true, left = 60, top = 500, bottom = 80)
        assertEquals(80, short.bottom.height, "the short one whole")
        assertTrue(short.top.height > 500 - 1 || short.top.height >= 600 - 80 - 10, "the long one all the rest: ${short.top}")
    }

    @Test
    fun a_window_of_the_app_keeps_its_height_whatever_its_lists_hold() {
        for ((left, top, bottom) in listOf(Triple(60, 40, 40), Triple(900, 900, 900), Triple(60, 900, 40))) {
            val window = laid(fitted = false, left = left, top = top, bottom = bottom, topShare = 0.25f)
            assertEquals(600, window.whole.height, "lists of $left, $top, $bottom")
            val line = SECTION_SEPARATOR_THICKNESS.value.toInt()
            assertEquals(((804 - line) * 0.5f).roundToInt(), window.placed.leftWidth, "its left section at its share")
            assertEquals(((600 - line) * 0.25f).roundToInt(), window.placed.topRightHeight, "its horizontal line at its share, whatever the lists hold")
        }
    }
}
