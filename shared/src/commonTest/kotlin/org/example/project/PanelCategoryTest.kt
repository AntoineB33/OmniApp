package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.ElementTree
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.model.CategoryKind
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.state.categoriesGiven

/**
 * `docs/scheduler/calendar_requirements.md`: *"Any interval of element can be associated with a category."* and *"When a
 * user edits an interval of an element, it becomes outlined in blue."* A label (user 2026-12-06): the interval carries it
 * ([TaskPanel.categoryIds]), as a child of the category ([ElementTree]); giving it is an edit, so the interval is the
 * user's and pinned from then on.
 */
class PanelCategoryTest {
    private val MIN = 60_000L
    private val HOUR = 60 * MIN
    private val T0 = 1_800_000_000_000L

    private fun account(): Pair<SchedulerState, CategoryId> {
        var s = SchedulerState.empty()
        val row = s.lists[s.rootListId]!!.cellIds.last()
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(row, "A"))
        s = SchedulerReducer.reduce(s, SchedulerIntent.CreateCategory("client X"))
        val category = s.categories.single { it.title == "client X" }
        assertEquals(CategoryKind.TaskId, category.kind)
        val a = s.tasks.values.first { it.title == "A" }.id
        // A block the generated script placed: not the user's, not blue.
        val auto = TaskPanel("auto/0", a, "A", T0, T0 + HOUR, auto = true)
        s = s.copy(panels = s.panels + auto, sleep = SleepSchedule(sleepDurationMinutes = 0), automaticSchedule = false, focusedWindow = HistoryWindow.Calendar)
        assertEquals(SchedulerDomain.PanelOutline.None, SchedulerDomain.panelOutline(auto))
        return s to category.id
    }

    @Test
    fun a_category_given_to_a_block_of_the_script_makes_it_the_users_and_blue() {
        val (s, category) = account()
        val given = SchedulerReducer.reduce(s, SchedulerIntent.SetPanelsCategory(listOf("auto/0"), category, on = true))
        val panel = given.panels.single { it.taskId != null && it.startEpochMillis == T0 }
        assertEquals(listOf(category), panel.categoryIds)
        assertFalse(panel.auto, "out of the script's hands")
        assertFalse(panel.id.startsWith("auto/"), "re-id'd out of the script's namespace")
        assertEquals(SchedulerDomain.PanelOutline.User, SchedulerDomain.panelOutline(panel), "outlined in blue")
        // One edit, one Ctrl+Z.
        val undone = SchedulerReducer.reduce(given, SchedulerIntent.Undo)
        assertEquals(s.panels, undone.panels)
    }

    @Test
    fun the_block_is_a_child_of_its_category_and_add_a_category_routes_to_it() {
        val (s, category) = account()
        val key = ElementTree.blockKey("auto/0")
        val intents = ElementTree.parentIntents(s, listOf(key), ElementTree.categoryKey(category), on = true)
        assertEquals(listOf<SchedulerIntent>(SchedulerIntent.SetPanelsCategory(listOf("auto/0"), category, true)), intents)
        val given = intents.fold(s, SchedulerReducer::reduce)
        val panel = given.panels.single { it.categoryIds.isNotEmpty() }
        val block = ElementTree.blockKey(panel.id)
        assertEquals(listOf(ElementTree.categoryKey(category)), ElementTree.parentsOf(given, block))
        assertTrue(block in ElementTree.childrenOf(given, ElementTree.categoryKey(category)))
        assertEquals(setOf(ElementTree.categoryKey(category)), ElementTree.parentIndex(given)[block])
        assertEquals(listOf("client X"), ElementTree.categoryTitles(given)[block])
        // Given twice, nothing more; taken off, the block is still the user's.
        assertTrue(ElementTree.parentIntents(given, listOf(block), ElementTree.categoryKey(category), on = true).isEmpty())
        val taken = ElementTree.parentIntents(given, listOf(block), ElementTree.categoryKey(category), on = false).fold(given, SchedulerReducer::reduce)
        assertEquals(emptyList(), taken.panels.single { it.id == panel.id }.categoryIds)
        assertEquals(SchedulerDomain.PanelOutline.User, SchedulerDomain.panelOutline(taken.panels.single { it.id == panel.id }))
    }

    @Test
    fun the_unit_says_when_the_category_was_given() {
        val (s, category) = account()
        val given = SchedulerReducer.reduce(s, SchedulerIntent.SetPanelsCategory(listOf("auto/0"), category, on = true))
        val panel = given.panels.single { it.categoryIds.isNotEmpty() }
        val unit = assertNotNull(given.histories.forCategory(org.example.project.scheduler.state.HistoryCategory.Calendar).units.lastOrNull())
        assertEquals(listOf(ElementTree.blockKey(panel.id) to ElementTree.categoryKey(category)), unit.delta.categoriesGiven)
    }

    @Test
    fun a_moved_block_keeps_its_category() {
        val (s, category) = account()
        val given = SchedulerReducer.reduce(s, SchedulerIntent.SetPanelsCategory(listOf("auto/0"), category, on = true))
        val panel = given.panels.single { it.categoryIds.isNotEmpty() }
        val moved = SchedulerReducer.reduce(
            given,
            SchedulerIntent.UpdateTaskPanel(panel.id, panel.taskId, panel.title, T0 + 2 * HOUR, T0 + 3 * HOUR, PanelPins(existence = true)),
        )
        assertEquals(listOf(category), moved.panels.single { it.startEpochMillis == T0 + 2 * HOUR }.categoryIds)
    }

    @Test
    fun a_task_cell_category_labels_no_interval() {
        var (s, _) = account()
        s = SchedulerReducer.reduce(s, SchedulerIntent.CreateCategory("one occurrence"))
        val cell = s.categories.single { it.title == "one occurrence" }.let { it.copy(kind = CategoryKind.TaskCell) }
        s = s.copy(categories = s.categories.map { if (it.id == cell.id) cell else it })
        assertFalse(ElementTree.canLink(s, ElementTree.categoryKey(cell.id), ElementTree.blockKey("auto/0")))
    }

    @Test
    fun the_category_is_stored_and_synced_with_the_block_and_an_older_row_has_none() {
        val (s, category) = account()
        val given = SchedulerReducer.reduce(s, SchedulerIntent.SetPanelsCategory(listOf("auto/0"), category, on = true))
        val decoded = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(given)))
        assertEquals(listOf(category), decoded.panels.single { it.categoryIds.isNotEmpty() }.categoryIds)
        val pulled = assertNotNull(SchedulerStateCodec.decodeSnapshot(SchedulerStateCodec.syncFingerprint(given)))
        assertEquals(listOf(category), pulled.panels.single { it.categoryIds.isNotEmpty() }.categoryIds)
        // A row an older build wrote: no field at all.
        val old = SchedulerStateCodec.encode(given).replace(Regex(""",?"panelCategoryIds":\[[^\]]*\]"""), "")
        assertFalse("panelCategoryIds" in old)
        val healed = assertNotNull(SchedulerStateCodec.decode(old))
        assertTrue(healed.panels.all { it.categoryIds.isEmpty() })
    }

    /**
     * *"Any interval of element"*: a night the Sleep schedule lays is an interval of "sleep" the state holds no panel
     * of. Given a category, it is taken out of the schedule where it stands (as a drag of it does) and the user's
     * period there carries the category, blue; the other nights stay the schedule's.
     */
    @Test
    fun a_night_of_the_sleep_schedule_can_be_given_a_category() {
        val (base, category) = account()
        val tz = kotlinx.datetime.TimeZone.currentSystemDefault()
        val s = base.copy(sleep = SleepSchedule(anchorEpochDay = T0 / (24 * HOUR)))
        val nights = SchedulerDomain.sleepPanels(s.sleep, T0, T0 + 3 * 24 * HOUR, tz)
        val night = nights[1]
        // As the Search window finds it: a checked night of the "sleep" element added to it, a day ahead.
        val search = org.example.project.scheduler.domain.SearchDomain
        val added = search.resolve(s, listOf("RestrictivePeriod/" + org.example.project.scheduler.domain.PeriodKinds.SLEEP))
        val block = search.pickedBlocks(s, added, setOf(night.id), T0, tz).single()
        assertEquals(night.startEpochMillis to night.endEpochMillis, block.startMillis to block.endMillis)
        val adopt = assertNotNull(org.example.project.scheduler.domain.SearchDomain.blockAdoptIntent(s, block))
        val given = SchedulerReducer.reduce(s, SchedulerIntent.SetPanelsCategory(emptyList(), category, on = true, adopt = listOf(adopt)))
        val period = given.panels.single { it.isRestrictivePeriod && it.startEpochMillis == night.startEpochMillis && it.endEpochMillis == night.endEpochMillis }
        assertEquals(listOf(category), period.categoryIds)
        assertEquals(SchedulerDomain.PanelOutline.User, SchedulerDomain.panelOutline(period))
        val after = SchedulerDomain.sleepPanels(given.sleep, T0, T0 + 3 * 24 * HOUR, tz)
        assertTrue(after.none { it.startEpochMillis == night.startEpochMillis }, "the schedule lays that night no more")
        assertEquals(nights.size - 1, after.size, "the other nights stay the schedule's")
    }

    /** A later occurrence of a block the user set repeating: it leaves the pattern where it stands, with the category. */
    @Test
    fun an_occurrence_of_a_repeating_block_can_be_given_a_category() {
        val (base, category) = account()
        val tz = kotlinx.datetime.TimeZone.currentSystemDefault()
        val a = base.tasks.values.first { it.title == "A" }.id
        val repeating = TaskPanel("mine", a, "A", T0 + 2 * HOUR, T0 + 3 * HOUR, auto = false, pinned = true)
            .copy(repeat = org.example.project.scheduler.model.PanelRepeat(everyDays = 1))
        val s = base.copy(panels = base.panels + repeating)
        val occurrence = org.example.project.scheduler.domain.PanelRepeats.occurrences(repeating, T0 + 20 * HOUR, T0 + 30 * HOUR, tz).single()
        val block = org.example.project.scheduler.domain.SearchDomain.CalendarBlock(occurrence.id, "", "A", occurrence.startEpochMillis, occurrence.endEpochMillis)
        assertEquals(null, org.example.project.scheduler.domain.SearchDomain.blockAdoptIntent(s, block), "named by its own id")
        val given = SchedulerReducer.reduce(s, SchedulerIntent.SetPanelsCategory(listOf(block.id), category, on = true))
        val labelled = given.panels.single { it.taskId == a && it.startEpochMillis == occurrence.startEpochMillis && it.repeat == null }
        assertEquals(listOf(category), labelled.categoryIds)
        assertEquals(SchedulerDomain.PanelOutline.User, SchedulerDomain.panelOutline(labelled))
        assertTrue(given.panels.single { it.id == "mine" }.categoryIds.isEmpty(), "the pattern itself carries no category")
        assertEquals(s.panels, SchedulerReducer.reduce(given, SchedulerIntent.Undo).panels, "one edit, one Ctrl+Z: back in its pattern")
    }

    /** A past run of a task (its record): it becomes the user's block over the same span, carrying the category. */
    @Test
    fun a_past_run_can_be_given_a_category() {
        val (base, category) = account()
        val a = base.tasks.values.first { it.title == "A" }.id
        val run = org.example.project.scheduler.model.TaskTimeRange(T0 - 3 * HOUR, T0 - 2 * HOUR)
        val s = base.copy(tasks = base.tasks + (a to base.tasks[a]!!.copy(record = listOf(run))))
        val search = org.example.project.scheduler.domain.SearchDomain
        val added = search.resolve(s, listOf("Task/" + a.value))
        val block = search.recordBlocks(s, search.blockOwners(added).toSet(), T0 - day(), T0).single()
        assertEquals(block, search.pickedBlocks(s, added, setOf(block.id), T0, kotlinx.datetime.TimeZone.UTC).single())
        val adopt = assertNotNull(search.blockAdoptIntent(s, block))
        val given = SchedulerReducer.reduce(s, SchedulerIntent.SetPanelsCategory(emptyList(), category, on = true, adopt = listOf(adopt)))
        val panel = given.panels.single { it.taskId == a && it.startEpochMillis == run.startEpochMillis && it.endEpochMillis == run.endEpochMillis }
        assertEquals(listOf(category), panel.categoryIds)
        assertEquals(SchedulerDomain.PanelOutline.User, SchedulerDomain.panelOutline(panel))
        assertTrue(given.tasks[a]!!.record.isEmpty(), "the run is the block now, not counted twice")
    }


    /** A screen break the calendar draws ahead: it becomes a break the user placed there, carrying the category. */
    @Test
    fun a_screen_break_ahead_can_be_given_a_category() {
        val (base, category) = account()
        val s = base.copy(screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        val tz = kotlinx.datetime.TimeZone.UTC
        val env = SchedulerDomain.breakEnvironment(s, T0, T0 + day(), tz)
        val frozen = SchedulerDomain.stepScreenBreaks(s.screenBreaks, null, T0, env.periods, org.example.project.scheduler.domain.DynamicPeriods.MODE_AT_SCREEN).record
        val search = org.example.project.scheduler.domain.SearchDomain
        val five = org.example.project.scheduler.domain.PeriodKinds.BREAK_5MIN
        val added = search.resolve(s, listOf("RestrictivePeriod/$five"))
        val blocks = search.breakBlocks(s, search.blockOwners(added).toSet(), T0, T0 + 4 * HOUR, T0, tz, frozen)
        val block = blocks.first()
        assertEquals(five, search.breakOf(block)!!.first)
        assertEquals(block, search.pickedBlocks(s, added, setOf(block.id), T0, tz, T0, frozen).single())
        val adopt = assertNotNull(search.blockAdoptIntent(s, block))
        val given = SchedulerReducer.reduce(s, SchedulerIntent.SetPanelsCategory(emptyList(), category, on = true, adopt = listOf(adopt)))
        val period = given.panels.single { it.isRestrictivePeriod && it.restrictiveKind == five && it.startEpochMillis == block.startMillis }
        assertEquals(block.endMillis, period.endEpochMillis)
        assertEquals(listOf(category), period.categoryIds)
        assertEquals(SchedulerDomain.PanelOutline.User, SchedulerDomain.panelOutline(period))
        // The machine enters the user's break there: the line drawn is the same, that break now the user's panel.
        fun walk(state: SchedulerState): List<Pair<String, Long>> {
            val e = SchedulerDomain.breakEnvironment(state, T0, T0 + 4 * HOUR, tz, frozen = frozen)
            return SchedulerDomain.screenBreakPanels(state.screenBreaks, T0, T0 + 4 * HOUR, e.periods, org.example.project.scheduler.domain.DynamicPeriods.MODE_AT_SCREEN, e.frozen)
                .map { it.periodKind to it.startEpochMillis }
        }
        assertEquals(walk(s) - (five to block.startMillis), walk(given))
    }

    private fun day() = 24 * HOUR

    /** An Inactivity band the calendar draws behind the line: it becomes the user's Inactivity period there, labelled. */
    @Test
    fun an_inactivity_band_can_be_given_a_category() {
        val (s, category) = account()
        val band = org.example.project.scheduler.model.TaskTimeRange(T0 - 5 * HOUR, T0 - 4 * HOUR)
        val search = org.example.project.scheduler.domain.SearchDomain
        val inactivity = org.example.project.scheduler.domain.PeriodKinds.INACTIVITY
        val added = search.resolve(s, listOf("RestrictivePeriod/$inactivity"))
        val block = search.inactivityBlocks(search.blockOwners(added).toSet(), listOf(band)).single()
        assertEquals(block, search.pickedBlocks(s, added, setOf(block.id), T0, kotlinx.datetime.TimeZone.UTC, inactivityBands = listOf(band)).single())
        val adopt = assertNotNull(search.blockAdoptIntent(s, block))
        val given = SchedulerReducer.reduce(s, SchedulerIntent.SetPanelsCategory(emptyList(), category, on = true, adopt = listOf(adopt)))
        val period = given.panels.single { it.isRestrictivePeriod && it.restrictiveKind == inactivity && it.startEpochMillis == band.startEpochMillis }
        assertEquals(band.endEpochMillis, period.endEpochMillis)
        assertEquals(listOf(category), period.categoryIds)
        assertEquals(SchedulerDomain.PanelOutline.User, SchedulerDomain.panelOutline(period))
    }

    /** The bands the Search window reads off what the calendar draws: a derived band whole, never a panel or "∞". */
    @Test
    fun the_inactivity_bands_read_are_the_derived_ones_drawn() {
        fun rec(start: Long, end: Long, entryId: String? = null, openStart: Boolean = false, sleep: Boolean = false) =
            org.example.project.ui.PlacedRecord(
                "Inactivity", 0f, 1f, scheduled = false, entryId = entryId, inactivity = true, sleep = sleep,
                fullStartMillis = start, fullEndMillis = end, openStart = openStart,
            )
        val drawn = listOf(
            rec(T0, T0 + HOUR), rec(T0, T0 + HOUR), // one band crossing midnight, drawn in two columns
            rec(T0 + 2 * HOUR, T0 + 3 * HOUR, entryId = "mine"), // the user's period: listed as theirs
            rec(T0 - 9 * HOUR, T0 - 8 * HOUR, openStart = true), // "∞": no instant to start at
            rec(T0 + 4 * HOUR, T0 + 5 * HOUR, sleep = true),
        )
        assertEquals(
            listOf(org.example.project.scheduler.model.TaskTimeRange(T0, T0 + HOUR)),
            org.example.project.ui.drawnInactivityBands(drawn),
        )
    }
}
