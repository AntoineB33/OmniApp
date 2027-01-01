package org.example.project

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.example.project.scheduler.domain.QuotaDomain
import org.example.project.scheduler.domain.QuotaGate
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.domain.TokenLimits
import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.model.QuotaLookTime
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.QuotaPercentText

/**
 * User 2027-01-01, a new user's walk (`docs/new-user-walks.md` § *A day without Gemini*): *"A new user wants to add a large
 * element on a day where the user can't use Gemini. By default, all tasks allow the user to use Gemini. The Gemini quota
 * element that counts the current ideal state of the quota must be adjusted automatically. The user can see the ideal quota
 * in 5h as well."*
 */
class NoGeminiDayWalkTest {
    private val zone = TimeZone.UTC
    private val noGemini = CategoryId(TokenLimits.NO_GEMINI_ID)
    private val canUse = CategoryId(TokenLimits.CAN_USE_TOKEN_ID)

    private fun reduce(state: SchedulerState, vararg intents: SchedulerIntent) = intents.fold(state) { s, i -> SchedulerReducer.reduce(s, i) }

    /** An account whose one task, which can use tokens, was done from the week's Monday to now: 60 h. */
    private fun account(): Pair<SchedulerState, TaskId> {
        val made = reduce(SchedulerState.empty(), SchedulerIntent.CreateTask("Work"))
        val work = made.tasks.values.single { it.title == "Work" }.id
        val state = TokenLimits.withTokenLimits(made, NOW, zone)
        return state.copy(tasks = state.tasks + (work to state.tasks.getValue(work).copy(record = listOf(TaskTimeRange(MONDAY, NOW))))) to work
    }

    /** Right-click the day › add… › New task › Add to the calendar: [fromHour] to [toHour], counted from the week's Monday. */
    private fun lay(state: SchedulerState, fromHour: Int, toHour: Int): Pair<SchedulerState, TaskId> {
        val at = MONDAY + fromHour * HOUR
        val config = SearchDomain.calendarAddConfig(at)
        val rows = SearchDomain.results(state, config.kinds, "", filters = config.filters, sorts = config.sorts, nowMillis = NOW)
        val row = rows.first { it.kind == Kind.Creation && (it as SearchDomain.ItemResult).id == Kind.Task.name }
        val after = reduce(state, SchedulerIntent.AddCalendarElements(SearchDomain.calendarDrafts(state, listOf(row), at, zone, endMillis = MONDAY + toHour * HOUR)))
        return after to (after.tasks.keys - state.tasks.keys).single()
    }

    private fun ideal(state: SchedulerState, quotaId: String, at: Long): Double {
        val quota = state.quotas.single { it.id == quotaId }
        val loop = QuotaDomain.loopAt(quota, at)
        val gate = QuotaGate.of(state, quota, loop.startMillis, loop.endMillis, NOW, zone)
        val periods = SchedulerDomain.quotaPeriods(state, loop.startMillis, loop.endMillis, zone)
        return QuotaDomain.progress(quota, QuotaDomain.profile(quota, loop, periods, gate), at).fraction
    }

    private fun gemini(state: SchedulerState, at: Long = NOW) = ideal(state, TokenLimits.GEMINI_QUOTA_ID, at)
    private fun claude(state: SchedulerState, at: Long = NOW) = ideal(state, TokenLimits.CLAUDE_QUOTA_ID, at)

    @Test
    fun a_large_block_on_a_later_day_without_gemini_moves_geminis_ideal_and_not_claudes() {
        val (start, _) = account()
        assertEquals(60.0 / 168, gemini(start), 1e-9, "the whole week can be used")
        // Saturday 08:00–20:00, past any plan. A new task allows Gemini: nothing moves.
        val (laid, hike) = lay(start, 5 * 24 + 8, 5 * 24 + 20)
        assertFalse(noGemini in laid.tasks.getValue(hike).categoryIds)
        assertTrue(canUse in laid.tasks.getValue(hike).categoryIds)
        assertEquals(gemini(start), gemini(laid), 1e-9)
        // Its actions › Categories › Add a category › can't use Gemini.
        val without = reduce(laid, SchedulerIntent.SetTasksCategory(listOf(hike), noGemini, true))
        assertEquals(60.0 / 156, gemini(without), 1e-9, "twelve hours less to spread it over: more is due by now")
        assertEquals(claude(start), claude(without), 1e-9, "Claude is not concerned")
        // It stands still while the block lasts, and is whole at the end of the week.
        assertEquals(gemini(without, MONDAY + 128 * HOUR), gemini(without, MONDAY + 140 * HOUR), 1e-9)
        assertEquals(128.0 / 156, gemini(without, MONDAY + 134 * HOUR), 1e-9)
        // Undone: back where it was.
        val undone = reduce(laid, SchedulerIntent.SetTasksCategory(listOf(hike), noGemini, true), SchedulerIntent.SetTasksCategory(listOf(hike), noGemini, false))
        assertEquals(gemini(start), gemini(undone), 1e-9)
    }

    @Test
    fun a_block_that_can_use_no_token_counts_on_a_day_past_the_plan_too() {
        val (start, _) = account()
        val (laid, hike) = lay(start, 128, 140)
        val without = reduce(laid, SchedulerIntent.SetTasksCategory(listOf(hike), canUse, false))
        assertEquals(60.0 / 156, gemini(without), 1e-9)
        assertEquals(60.0 / 156, claude(without), 1e-9)
    }

    @Test
    fun gemini_stands_still_whatever_else_is_on_the_line_beside_the_block() {
        val (start, work) = account()
        val (laid, hike) = lay(start, 128, 140)
        val without = reduce(laid, SchedulerIntent.SetTasksCategory(listOf(hike), noGemini, true))
        // "Work" on the line at the same hours, as tasks of no common sub-list may be.
        val block = without.panels.single { it.taskId == hike }
        val beside = without.copy(panels = without.panels + block.copy(id = "beside", taskId = work))
        assertEquals(60.0 / 156, gemini(beside), 1e-9)
        assertEquals(60.0 / 168, claude(beside), 1e-9)
    }

    /** The percentage is the week's, not the plan's reach: one day planned or none, the same. */
    @Test
    fun how_far_the_plan_reaches_does_not_move_the_percentage() {
        val (start, work) = account()
        val (laid, _) = lay(start, 128, 140)
        val run = laid.panels.single { !it.auto && it.taskId != null }
            .copy(id = "auto/0", taskId = work, auto = true, pinned = false, startEpochMillis = NOW, endEpochMillis = NOW + 24 * HOUR)
        assertTrue(SchedulerDomain.isPlanRun(run))
        val planned = start.copy(panels = listOf(run))
        assertEquals(claude(start), claude(planned), 1e-9)
        // Inside the plan, a stretch it gives no such task stays one where the quota stands still.
        val idle = start.copy(panels = listOf(run.copy(startEpochMillis = NOW + 12 * HOUR)))
        assertEquals(60.0 / 156, claude(idle), 1e-9)
    }

    /** *"As long as it can be done both ways it is correct"*: a category every task has, which the quota looks for and the block lacks. */
    @Test
    fun the_other_way_round_the_quota_looks_for_a_category_the_block_does_not_have() {
        val (start, work) = account()
        val made = reduce(start, SchedulerIntent.AddTaskCategory(work, "can use Gemini"))
        val can = made.categories.single { it.title == "can use Gemini" }.id
        val search = SearchDomain.Config(filters = SearchDomain.Filters(taskCategory = can))
        val (laid, hike) = lay(moves(made, search), 128, 140)
        assertFalse(can in laid.tasks.getValue(hike).categoryIds)
        assertEquals(60.0 / 156, gemini(laid), 1e-9)
        assertEquals(60.0 / 168, claude(laid), 1e-9)
        assertEquals(60.0 / 168, gemini(reduce(laid, SchedulerIntent.SetTasksCategory(listOf(hike), can, true))), 1e-9)
    }

    /** *"quota elements that looks for other things than having specific categories"*: a name, a period, a block. */
    @Test
    fun a_quota_looks_for_whatever_a_search_finds() {
        val (start, work) = account()
        val (laid, hike) = lay(start, 128, 140)
        // Everything but what is called "hike": the block stops it, by its name.
        val named = reduce(laid, SchedulerIntent.RenameTask(hike, "Long hike"))
        assertEquals(60.0 / 156, gemini(still(named, SearchDomain.Config(query = "hike"))), 1e-9)
        // Only the block: twelve hours of the week, none behind. What the plan will hold is not it.
        val only = moves(named, SearchDomain.Config(query = "hike"))
        assertEquals(0.0, gemini(only), 1e-9)
        assertEquals(0.5, gemini(only, MONDAY + 134 * HOUR), 1e-9)
        // A period of the user's, every hour of it, though a task's resilience to it is none.
        val sleep = org.example.project.scheduler.domain.PeriodKinds.SLEEP
        val night = reduce(start.copy(elementLinks = emptyList()), SchedulerIntent.AddRestrictivePeriod(sleep, MONDAY + 48 * HOUR, MONDAY + 72 * HOUR))
        val asleep = moves(night, SearchDomain.Config(kinds = setOf(Kind.RestrictivePeriod), query = sleep))
        assertEquals(0.5, gemini(asleep), 1e-9)
        assertEquals(1.0, gemini(asleep, MONDAY + 72 * HOUR), 1e-9)
        // One block of the calendar, by its id.
        val block = SearchDomain.calendarBlocks(laid, zone).first { it.startMillis == MONDAY + 128 * HOUR }
        assertTrue(block.id in assertNotNull(QuotaGate.lookedFor(laid, SearchDomain.Config(kinds = setOf(Kind.CalendarBlock)).encode(), NOW, zone)).blocks)
        // What never lies on the calendar is found by nothing: it stands still.
        assertEquals(0.0, gemini(moves(start, SearchDomain.Config(kinds = setOf(Kind.Category)))), 1e-9)
        assertTrue(work in start.tasks)
    }

    /** Past the plan, a quota that looks for some of the tasks moves at the share the plan gives them, not at full pace. */
    @Test
    fun past_the_plan_it_moves_at_the_share_the_plan_gives_to_what_it_looks_for() {
        val (start, work) = account()
        val (withOther, other) = lay(start, 128, 140)
        val run = withOther.panels.single { !it.auto && it.taskId != null }.copy(auto = true, pinned = false)
        val planned = withOther.copy(
            panels = listOf(
                run.copy(id = "auto/0", taskId = work, startEpochMillis = NOW, endEpochMillis = NOW + 6 * HOUR),
                run.copy(id = "auto/1", taskId = other, startEpochMillis = NOW + 6 * HOUR, endEpochMillis = NOW + 24 * HOUR),
            ),
        )
        // 60 h behind, 6 h planned, and a quarter of the 84 h after the plan: 21 h.
        assertEquals(60.0 / 87, gemini(moves(planned, SearchDomain.Config(query = "Work"))), 1e-9)
        assertEquals(60.0 / 87, gemini(still(planned, SearchDomain.Config(query = planned.tasks.getValue(other).title))), 1e-9)
    }

    private fun moves(state: SchedulerState, config: SearchDomain.Config) = withGemini(state) { it.copy(movesOn = config.encode()) }

    private fun still(state: SchedulerState, config: SearchDomain.Config) = withGemini(state) { it.copy(standsStillOn = config.encode()) }

    private fun withGemini(state: SchedulerState, change: (org.example.project.scheduler.model.QuotaEntry) -> org.example.project.scheduler.model.QuotaEntry) =
        reduce(state, SchedulerIntent.SetQuotas(state.quotas.map { if (it.id == TokenLimits.GEMINI_QUOTA_ID) change(it) else it }))

    @Test
    fun what_a_quota_looks_for_is_chosen_from_its_actions_stored_and_read_back() {
        val (start, _) = account()
        for (action in listOf(AddedAction.QuotaMovesOn, AddedAction.QuotaStillOn)) {
            assertTrue(action in SearchDomain.addedActions("", setOf(Kind.Quota)).single { it.first == Kind.Quota }.second)
            assertNotNull(SearchDomain.actionSearchRank(action, "looks for"))
        }
        val search = SearchDomain.Config(query = "hike")
        val state = still(moves(start, search), search)
        for (read in listOf(SchedulerStateCodec.decode(SchedulerStateCodec.encode(state)), SchedulerStateCodec.decodeSnapshot(SchedulerStateCodec.encodeSnapshot(state)))) {
            assertEquals(state.quotas, assertNotNull(read).quotas)
        }
        assertFalse("movesOn" in SchedulerStateCodec.encode(start), "a quota that looks for nothing writes nothing new")
        // Its editor, drawn: nothing chosen, then the search and what it finds.
        val gemini = { s: SchedulerState -> s.quotas.filter { it.title == "Gemini" } }
        assertTrue(draw { org.example.project.ui.QuotaLooksForEditor(start, gemini(start), false, {}, { NOW }) }.any { "whatever is on the calendar" in it })
        val work = moves(start, SearchDomain.Config(query = "Work"))
        val texts = draw { org.example.project.ui.QuotaLooksForEditor(work, gemini(work), false, {}, { NOW }) }
        assertTrue(texts.any { it == "It finds 1: Work" }, "$texts")
    }

    @Test
    fun the_category_is_put_in_once_carried_by_no_task_and_an_account_of_before_is_given_it() {
        val (state, work) = account()
        val category = state.categories.single { it.id == noGemini }
        assertEquals("can't use Gemini", category.title)
        assertEquals(listOf(TokenLimits.GEMINI_QUOTA_ID), category.stopsQuotas)
        assertTrue(state.tasks.values.none { noGemini in it.categoryIds })
        assertEquals(listOf(QuotaLookTime(minutesFromNow = 300)), state.quotas.single { it.title == "Gemini" }.lookTimes)
        // An account that had the token limits: its tasks are not touched, its own look times stay.
        val own = QuotaLookTime(daysFromToday = 1)
        val before = state.copy(
            appSeeded = setOf(TokenLimits.SEEDED),
            categories = state.categories - category,
            quotas = state.quotas.map { it.copy(lookTimes = if (it.title == "Gemini") listOf(own) else emptyList()) },
        )
        val given = TokenLimits.withTokenLimits(before, NOW, zone)
        assertEquals(before.tasks, given.tasks)
        assertTrue(category in given.categories)
        assertEquals(listOf(QuotaLookTime(minutesFromNow = 300), own), given.quotas.single { it.title == "Gemini" }.lookTimes)
        // Deleted, it is not put back; no Gemini quota, no category for it.
        assertTrue(TokenLimits.withTokenLimits(given.copy(categories = given.categories - category), NOW, zone).categories.none { it.id == noGemini })
        val bare = TokenLimits.withTokenLimits(before.copy(quotas = before.quotas.filterNot { it.title == "Gemini" }), NOW, zone)
        assertTrue(bare.categories.none { it.id == noGemini })
        assertTrue(work in given.tasks)
    }

    @Test
    fun the_ideal_in_five_hours_is_read_on_the_row() {
        val (start, _) = account()
        val (laid, hike) = lay(start, 62, 65)
        // Three of the next five hours are without Gemini: 60 of 165 h now, 62 of 165 h in 5 h.
        val state = reduce(laid, SchedulerIntent.SetTasksCategory(listOf(hike), noGemini, true))
        assertEquals(NOW + 5 * HOUR, QuotaDomain.lookInstant(QuotaLookTime(minutesFromNow = 300), NOW, zone))
        assertEquals("in 5h", QuotaDomain.lookDayText(QuotaLookTime(minutesFromNow = 300)))
        assertEquals(62.0 / 165, gemini(state, NOW + 5 * HOUR), 1e-9)
        val quota = state.quotas.single { it.title == "Gemini" }
        val texts = draw { QuotaPercentText(state, quota, { NOW }, TextStyle.Default) }
        assertTrue(texts.single().matches(Regex("""[\d.]+ % · in 5h: [\d.]+ %""")), "$texts")
        val claude = state.quotas.single { it.title == "Claude" }
        assertTrue(draw { QuotaPercentText(state, claude, { NOW }, TextStyle.Default) }.single().matches(Regex("""[\d.]+ %""")))
    }

    @Test
    fun the_quotas_a_category_stops_are_set_from_its_actions_in_one_unit() {
        val (state, _) = account()
        assertTrue(AddedAction.CategoryStopsQuotas in SearchDomain.addedActions("", setOf(Kind.Category)).single { it.first == Kind.Category }.second)
        for ((kind, action) in listOf(Kind.Task to AddedAction.TaskAddCategory, Kind.Category to AddedAction.CategoryStopsQuotas, Kind.Quota to AddedAction.QuotaLookTimes)) {
            val typed = if (kind == Kind.Quota) "5h" else "gemini"
            assertNotNull(SearchDomain.actionSearchRank(action, typed), "\"$typed\" finds $action")
        }
        val set = reduce(state, SchedulerIntent.SetCategoryStopsQuotas(listOf(canUse), listOf(TokenLimits.CLAUDE_QUOTA_ID, "no such quota")))
        assertEquals(listOf(TokenLimits.CLAUDE_QUOTA_ID), set.categories.single { it.id == canUse }.stopsQuotas)
        assertEquals(emptyList(), reduce(set, SchedulerIntent.Undo).categories.single { it.id == canUse }.stopsQuotas)
    }

    @Test
    fun the_new_fields_round_trip_and_a_payload_written_before_them_decodes() {
        val (state, _) = account()
        for (read in listOf(SchedulerStateCodec.decode(SchedulerStateCodec.encode(state)), SchedulerStateCodec.decodeSnapshot(SchedulerStateCodec.encodeSnapshot(state)))) {
            assertEquals(state.categories, assertNotNull(read).categories)
            assertEquals(state.quotas, read.quotas)
        }
        val root = Json.parseToJsonElement(SchedulerStateCodec.encode(state)).jsonObject
        fun without(list: String, field: String) = JsonArray((root[list] as JsonArray).map { JsonObject(it.jsonObject - field) })
        val old = JsonObject(root + ("categories" to without("categories", "stopsQuotas")) + ("quotas" to without("quotas", "lookTimes"))).toString()
        val read = assertNotNull(SchedulerStateCodec.decode(old))
        assertTrue(read.categories.all { it.stopsQuotas.isEmpty() } && read.quotas.all { it.lookTimes.isEmpty() })
        // Out of reach: no such time.
        val bad = state.quotas.first().copy(lookTimes = listOf(QuotaLookTime(minutesFromNow = 0), QuotaLookTime(minutesFromNow = Int.MAX_VALUE)))
        assertEquals(listOf(QuotaLookTime(), QuotaLookTime()), QuotaDomain.healed(bad).lookTimes)
    }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
    private fun draw(content: @androidx.compose.runtime.Composable () -> Unit): List<String> {
        val scene = onEdt { ImageComposeScene(600, 300) { content() } }
        try {
            onEdt { repeat(3) { scene.render(it * 16_000_000L) } }
            return onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
                .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        } finally {
            onEdt { scene.close() }
        }
    }

    private companion object {
        const val HOUR = 3_600_000L

        /** Wednesday 2026-12-02 12:00 UTC, and the Monday of its week. */
        const val NOW: Long = 1_796_212_800_000L
        const val MONDAY: Long = NOW - 60 * HOUR
    }
}
