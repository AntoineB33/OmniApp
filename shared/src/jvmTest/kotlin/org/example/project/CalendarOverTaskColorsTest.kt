package org.example.project

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.example.project.scheduler.domain.AccountActions
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.TaskColorCurve
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.ui.CalendarDisplayMode
import org.example.project.ui.CalendarElementGrid
import org.example.project.ui.CalendarElementView
import org.example.project.ui.CalendarNotificationsView
import org.example.project.ui.CalendarRecord
import org.example.project.ui.LocalAccountActions
import org.example.project.ui.LocalCalendarNotifications
import org.example.project.ui.ShownActions
import org.jetbrains.skia.Bitmap

/**
 * `docs/scheduler/calendar_requirements.md` § *Colors*: *"Everything that must appear over a background that has the color of a
 * task must get the color that is the best possible color to be readable over this background."* A day drawn headlessly, one block
 * in the colour of its task all the way through what is seen of it, and over it, one after the other, what the column draws there:
 * the now line, a period and its name, a break and its name, the user's actions. What each adds inside the block is black or
 * white, whichever stands out most on that colour (or a blend of the two, at an edge) — and it is there.
 */
class CalendarOverTaskColorsTest {
    private val tz = TimeZone.currentSystemDefault()
    private val day = LocalDate(2026, 10, 14)
    private fun at(hour: Int, minute: Int, second: Int = 0) =
        LocalDateTime(day.year, day.month, day.day, hour, minute, second).toInstant(tz).toEpochMilliseconds()

    private val width = 1800
    private val height = 1000

    private fun drawn(
        color: Color, over: List<CalendarRecord> = emptyList(), now: Long = at(17, 50), actions: List<Long> = emptyList(),
        until: Long = at(20, 0), shown: Pair<Long, Long> = at(16, 0) to at(18, 0),
    ): Bitmap {
        val block = CalendarRecord(
            title = "Work", range = TaskTimeRange(at(12, 0), until), scheduled = true, manual = true,
            entryId = "panel-1", entryIds = listOf("panel-1"), taskId = TaskId("task-1"),
        )
        val acted = ShownActions(AccountActions().also { it.add(actions) }, null, emptyList())
        val scene =
            ImageComposeScene(width = width, height = height, density = Density(2f)) {
                CompositionLocalProvider(
                    LocalAccountActions provides acted,
                    LocalCalendarNotifications provides CalendarNotificationsView(emptyList(), emptySet(), {}, emptyMap(), { it.title }, showsActions = true),
                ) {
                    val view = remember { CalendarElementView(day).also { it.gridHeightDp = height / 2f - 8f } }
                    CalendarElementGrid(
                        view = view, selectedDate = day, today = day, nowMillis = now, nowExactMillis = { now }, records = listOf(block) + over,
                        pieces = null, realMillisFor = { it }, taskColors = mapOf(TaskId("task-1") to color), taskSheetColors = emptyMap(), calculating = false,
                        onFocus = {}, onAddAt = {}, onCommitBounds = { _, _, _, _ -> }, onEditChoice = {}, onEditElementsAt = { _, _ -> },
                        onGoToTaskTree = { _, _ -> }, onToggleReminder = {}, onAdjustWeights = {}, overlapArmed = false, onToggleOverlap = {},
                        displayMode = CalendarDisplayMode.Week, lockTaskMillis = null, lockOnTask = false, onLockOnTaskChange = {}, lockOnTaskNonce = 0,
                        openingSpan = shown, onVisibleDaysChanged = { _, _ -> }, onNowLineResolutionChanged = {},
                    )
                }
            }
        try {
            var time = 0L
            var image = scene.render(time)
            repeat(6) { time += 50_000_000L; image = scene.render(time) }
            return Bitmap.makeFromImage(image)
        } finally {
            scene.close()
        }
    }

    private fun Int.channels() = intArrayOf((this shr 16) and 0xFF, (this shr 8) and 0xFF, this and 0xFF)

    /** Whether [pixel] is [color], [ink] or a blend of the two. */
    private fun between(pixel: Int, color: Int, ink: Int): Boolean {
        val p = pixel.channels()
        val c = color.channels()
        val i = ink.channels()
        val far = (0..2).maxBy { abs(i[it] - c[it]) }
        val share = (p[far] - c[far]).toDouble() / (i[far] - c[far])
        return share in -0.06..1.06 && (0..2).all { abs(c[it] + share * (i[it] - c[it]) - p[it]) <= 14 }
    }

    /** The inside of the block, in pixels, x and y: where it is drawn in a colour nothing else of the calendar has. */
    private val inside by lazy {
        val bitmap = drawn(Color.Magenta)
        var x0 = width; var x1 = 0; var y0 = height; var y1 = 0
        for (y in 0 until height) for (x in 0 until width) {
            if (bitmap.getColor(x, y) and 0xFFFFFF == 0xFF00FF) {
                x0 = minOf(x0, x); x1 = maxOf(x1, x); y0 = minOf(y0, y); y1 = maxOf(y1, y)
            }
        }
        (x0..x1) to (y0 + 4..y1 - 4)
    }

    /** What [over] adds inside the block: how many pixels, and those that are neither its colour nor its ink. */
    private fun added(base: Bitmap, over: Bitmap, color: Int, ink: Int): Pair<Int, List<String>> {
        val (xs, ys) = inside
        var added = 0
        val wrong = ArrayList<String>()
        for (y in ys) for (x in xs) {
            val now = over.getColor(x, y)
            if (now == base.getColor(x, y)) continue
            added++
            if (!between(now, color, ink)) wrong += "($x, $y) ${(now and 0xFFFFFF).toString(16)}"
        }
        return added to wrong
    }

    /** The lines of the calendar itself. */
    private val grid = 0xDADCE0

    // (a light one, a dark one, the red of the now line, the grey of the periods' names)
    private val colors = listOf(Color.Magenta, Color(0xFF10206B), Color(0xFFD93025), Color(0xFF5F6368), Color(0xFFFFE082))

    private fun period(title: String, kind: String, from: Long, until: Long) =
        CalendarRecord(title = title, range = TaskTimeRange(from, until), noScreen = true, restrictiveKind = kind, entryId = "period-1", entryIds = listOf("period-1"))

    @Test
    fun what_is_drawn_over_a_block_is_in_the_most_readable_colour() = onEdt<Unit> {
        for (color in colors) {
            val rgb = color.toArgb() and 0xFFFFFF
            val ink = TaskColorCurve.bestForeground(rgb)
            val base = drawn(color)
            val breakOver = CalendarRecord(
                title = "5min break", range = TaskTimeRange(at(17, 20), at(17, 32)), screenBreak = true, breakKind = PeriodKinds.BREAK_5MIN,
                outline = SchedulerDomain.PanelOutline.Dynamic, entryId = "side/1", entryIds = listOf("side/1"),
            )
            val things = mapOf(
                "the now line" to (drawn(color, now = at(17, 10, 6)) to 100),
                "a period and its name" to (drawn(color, over = listOf(period("No screen", PeriodKinds.NO_SCREEN, at(16, 20), at(16, 50)))) to 60),
                "a break and its name" to (drawn(color, over = listOf(breakOver)) to 60),
                "the user's actions" to (drawn(color, actions = (0 until 600L).map { at(17, 35) / 1000 + it }) to 60),
            )
            for ((what, drawing) in things) {
                val (pixels, wrong) = added(base, drawing.first, rgb, ink)
                val name = "$what on #${rgb.toString(16)}"
                assertTrue(pixels >= drawing.second, "$name: $pixels pixels")
                assertTrue(wrong.isEmpty(), "$name: ${wrong.size} of $pixels pixels are neither its colour nor its ink: ${wrong.take(8)}")
            }
        }
    }

    /** The line between two days is drawn over a block that goes through midnight, and is over it like the rest. */
    @Test
    fun the_line_between_two_days_is_in_the_ink_of_the_block_it_crosses() = onEdt<Unit> {
        for (color in colors) {
            val rgb = color.toArgb() and 0xFFFFFF
            val ink = TaskColorCurve.bestForeground(rgb)
            val drawing = drawn(color, now = at(23, 10), until = at(20, 0) + 8 * 3_600_000L, shown = at(23, 0) to at(23, 0) + 2 * 3_600_000L)
            // (right of the title and of the day's name, which has a background of its own)
            val (xs, ys) = inside.let { (x, y) -> (x.first + x.last) / 2 + 20..x.last - 4 to y }
            val midnight = (ys.first + ys.last) / 2
            // (where the two pieces of the block meet, a pixel may be shared with the line of the grid between them)
            val wrong = ys.flatMap { y -> xs.map { it to y } }.filterNot { (x, y) ->
                between(drawing.getColor(x, y), rgb, ink) || abs(y - midnight) <= 1 && between(drawing.getColor(x, y), grid, ink)
            }
            val name = "#${rgb.toString(16)}"
            assertTrue(wrong.isEmpty(), "$name: ${wrong.size} pixels are neither its colour nor its ink: ${wrong.take(6)}")
            assertTrue((midnight - 12..midnight + 12).any { y -> xs.all { drawing.getColor(it, y) and 0xFFFFFF == ink and 0xFFFFFF } }, "$name: the line between the days is drawn")
        }
    }
}
