package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.CalendarElements
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.time.AppClock
import org.example.project.ui.PlacedRecord

/**
 * `docs/scheduler/calendar_requirements.md`: *"When a user edits an interval of an element, it becomes outlined in
 * blue."* — whichever way it is edited, from whoever's block: the generated script's, or one the user had unpinned
 * (*"If the user unpins a block outlined in blue, it is not outlined in blue anymore"*: unpinning is the one edit that
 * leaves it so). Each edit the calendar and its Search window offer, on both.
 */
class EditMakesBlueTest {
    private val MIN = 60_000L
    private val HOUR = 60 * MIN
    private val DAY = 24 * HOUR
    private val t0 = (1_800_000_000_000L / DAY) * DAY
    private val now = t0 + 8 * HOUR
    private val tz = TimeZone.UTC

    private fun h(hour: Double) = t0 + (hour * HOUR).toLong()

    private fun <T> withClock(body: () -> T): T {
        val previous = SchedulerReducer.clock
        SchedulerReducer.clock = object : AppClock {
            override fun nowMillis(): Long = now
        }
        try {
            return body()
        } finally {
            SchedulerReducer.clock = previous
        }
    }

    private data class Account(val state: SchedulerState, val a: org.example.project.scheduler.model.TaskId, val b: org.example.project.scheduler.model.TaskId)

    /** A task block at 10–11 of [whose]: the script's ("auto"), or the user's unpinned ("unpinned"); a period too. */
    private fun account(whose: String): Account {
        var s = SchedulerState.empty()
        listOf("A", "B").forEachIndexed { i, title ->
            val row = s.lists[s.rootListId]!!.cellIds.let { it.getOrNull(i) ?: it.last() }
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(row, title))
        }
        val a = s.tasks.values.first { it.title == "A" }.id
        val b = s.tasks.values.first { it.title == "B" }.id
        val task =
            if (whose == "auto") TaskPanel("auto/0", a, "A", h(10.0), h(11.0), auto = true)
            else TaskPanel("panel/7", a, "A", h(10.0), h(11.0), pins = PanelPins(existence = false), pinned = false)
        val period =
            TaskPanel("panel/8", null, PeriodKinds.periodTitle(PeriodKinds.NO_SCREEN), h(14.0), h(15.0), periodKind = PeriodKinds.NO_SCREEN, noScreen = true, periodUnpinned = true)
        s = s.copy(
            panels = listOf(task, period),
            sleep = SleepSchedule(sleepDurationMinutes = 0), automaticSchedule = false, focusedWindow = HistoryWindow.Calendar,
        )
        return Account(s, a, b)
    }

    private fun record(p: TaskPanel) =
        PlacedRecord(
            title = p.title, startHour = 0f, endHour = 0f, scheduled = false, manual = true, entryId = p.id, entryIds = listOf(p.id),
            taskId = p.taskId, pinned = p.pinned, pins = SchedulerDomain.pinsOf(p), outline = SchedulerDomain.panelOutline(p),
            restrictiveKind = p.restrictiveKind, fullStartMillis = p.startEpochMillis, fullEndMillis = p.endEpochMillis,
        )

    private fun block(s: SchedulerState, p: TaskPanel) =
        SearchDomain.CalendarBlock(p.id, p.taskId?.let(SearchDomain::taskKey) ?: (SearchDomain.Kind.RestrictivePeriod.name + "/" + p.restrictiveKind), p.title, p.startEpochMillis, p.endEpochMillis)

    /** Every edit, by name: what it makes of the account's block [of] ("task" or "period"). */
    private fun edits(acc: Account): List<Triple<String, String, SchedulerIntent?>> {
        val s = acc.state
        val task = s.panels.first { it.taskId != null }
        val period = s.panels.first { it.isRestrictivePeriod }
        val drag = { p: TaskPanel, dh: Long -> (calendarMoveOf(s, record(p), p.startEpochMillis + dh, p.endEpochMillis + dh, false, now, tz) as? CalendarMove.Dispatch)?.intent }
        val resize = { p: TaskPanel -> (calendarMoveOf(s, record(p), p.startEpochMillis, p.endEpochMillis + HOUR, false, now, tz) as? CalendarMove.Dispatch)?.intent }
        return listOf(
            Triple("task", "drag", drag(task, HOUR)),
            Triple("task", "resize", resize(task)),
            Triple("task", "Blocks on the calendar: start", SearchDomain.blockEditIntent(s, block(s, task), h(12.0), h(13.0), now, tz)),
            Triple("task", "Checked blocks: task", SearchDomain.blockPanelIntent(s, block(s, task), taskId = acc.b, title = "B")),
            Triple("task", "Checked blocks: repeat", SearchDomain.blockPanelIntent(s, block(s, task), repeatEveryDays = 2)),
            Triple("task", "Checked blocks: a pin other than existence", SearchDomain.blockPanelIntent(s, block(s, task), pins = SchedulerDomain.pinsOf(task).copy(position = true))),
            Triple(
                "task", "element window Save",
                SchedulerIntent.AddCalendarElements(
                    listOf(CalendarElements.Draft(CalendarElements.Kind.TaskPanel, task.id, "A", h(10.0), h(11.5), taskId = acc.a, pins = SchedulerDomain.pinsOf(task))),
                ),
            ),
            Triple("task", "overlap width", SchedulerIntent.SetPanelWeights(mapOf(task.id to 0.5))),
            Triple("period", "drag", drag(period, HOUR)),
            Triple("period", "resize", resize(period)),
            Triple("period", "Blocks on the calendar: start", SearchDomain.blockEditIntent(s, block(s, period), h(16.0), h(17.0), now, tz)),
            Triple("period", "Checked blocks: open end", SearchDomain.blockPanelIntent(s, block(s, period), endMillis = SchedulerDomain.OPEN_FUTURE_MILLIS)),
            Triple(
                "period", "element window Save",
                SchedulerIntent.AddCalendarElements(
                    listOf(CalendarElements.Draft(CalendarElements.Kind.RestrictivePeriod, period.id, "", h(14.0), h(15.5), periodKind = PeriodKinds.NO_SCREEN)),
                ),
            ),
        )
    }

    /** The edited block after [after]: the one of its kind not where the other blocks are (a re-id'd one included). */
    private fun edited(before: SchedulerState, after: SchedulerState, of: String): TaskPanel? {
        val others = before.panels.filter { if (of == "task") it.isRestrictivePeriod else it.taskId != null }.map { it.id }.toSet()
        return after.panels.filter { it.id !in others && !it.id.startsWith("auto/") && (if (of == "task") it.taskId != null else it.isRestrictivePeriod) }
            .maxByOrNull { it.endEpochMillis } ?: after.panels.firstOrNull { it.id !in others && (if (of == "task") it.taskId != null else it.isRestrictivePeriod) }
    }

    @Test
    fun every_edit_of_a_block_outlines_it_in_blue() = withClock {
        val wrong = ArrayList<String>()
        for (whose in listOf("auto", "unpinned")) {
            val acc = account(whose)
            for ((of, name, intent) in edits(acc)) {
                if (whose == "auto" && of == "period") continue
                if (intent == null) {
                    wrong += "$whose $of — $name: no edit at all"
                    continue
                }
                val after = SchedulerReducer.reduce(acc.state, intent)
                val panel = edited(acc.state, after, of)
                val outline = panel?.let(SchedulerDomain::panelOutline)
                if (outline != SchedulerDomain.PanelOutline.User) wrong += "$whose $of — $name: $outline (${panel?.id}, auto=${panel?.auto}, pins=${panel?.pins})"
            }
        }
        assertEquals(emptyList(), wrong, wrong.joinToString("\n"))
    }

    @Test
    fun unpinning_is_the_edit_that_leaves_it_not_blue() = withClock {
        val acc = account("unpinned")
        val s = acc.state.copy(panels = acc.state.panels.map { if (it.taskId != null) it.copy(pins = PanelPins(existence = true), pinned = true) else it })
        val task = s.panels.first { it.taskId != null }
        val after = SchedulerReducer.reduce(s, SearchDomain.blockPanelIntent(s, block(s, task), pins = PanelPins(existence = false))!!)
        assertEquals(SchedulerDomain.PanelOutline.None, SchedulerDomain.panelOutline(after.panels.first { it.taskId != null }))
    }
}
