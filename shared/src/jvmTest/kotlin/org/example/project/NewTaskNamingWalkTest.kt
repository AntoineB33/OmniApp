package org.example.project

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
import org.example.project.scheduler.domain.NewTaskDefaults
import org.example.project.scheduler.domain.QuotaDomain
import org.example.project.scheduler.domain.QuotaGate
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.domain.TaskNaming
import org.example.project.scheduler.domain.TokenLimits
import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.CustomMenuButtons
import org.example.project.ui.SECTIONS_ACTIONS
import org.example.project.ui.SECTIONS_RESULTS

/**
 * User 2026-12-01, walked as a new user would (`docs/new-user-walks.md` § *A new task from the left-side menu, and its
 * name*): a left-side menu button making a new task in a window of its actions alone; renaming it, giving it back its
 * default name, changing the naming system of a new task, giving that back its default, changing the default's default,
 * and so on. And the token limits: two quotas of the category "token limits" moving only on tasks that "can use token".
 */
class NewTaskNamingWalkTest {
    private val zone = TimeZone.UTC
    private val canUse = CategoryId(TokenLimits.CAN_USE_TOKEN_ID)

    private fun reduce(state: SchedulerState, vararg intents: SchedulerIntent) = intents.fold(state) { s, i -> SchedulerReducer.reduce(s, i) }

    private fun seeded(state: SchedulerState = SchedulerState.empty()) = TokenLimits.withTokenLimits(state, NOW, zone)

    /** The menu's New task: made by the naming system, given the default categories. */
    private fun newTask(state: SchedulerState): Pair<SchedulerState, TaskId> {
        val after = reduce(state, SchedulerIntent.CreatePathlessTask(TaskNaming.newTaskName(state)))
        val key = SearchDomain.newElementKeys(state, after, Kind.Task).single()
        return after to TaskId(key.removePrefix(Kind.Task.name + "/"))
    }

    private fun setNaming(state: SchedulerState, level: Int, text: String?) =
        reduce(state, SchedulerIntent.SetNewTaskDefaults(state.newTaskDefaults.copy(naming = TaskNaming.withLevel(state.newTaskDefaults.naming, level, text))))

    @Test
    fun the_menu_holds_new_task_and_token_limits_buttons_by_default_and_an_older_menu_gets_them_once() {
        val ids = CustomMenuButtons.DEFAULTS.map { it.id }
        assertTrue(CustomMenuButtons.NEW_TASK.id in ids && CustomMenuButtons.TOKEN_LIMITS_SEARCH.id in ids)
        assertEquals(Kind.Task.name, CustomMenuButtons.NEW_TASK.creates)
        assertEquals(SECTIONS_ACTIONS, CustomMenuButtons.NEW_TASK.sections)
        assertEquals(SECTIONS_RESULTS, CustomMenuButtons.TOKEN_LIMITS_SEARCH.sections)
        // Its window: tasks, nothing added until a press adds the one it makes.
        val config = assertNotNull(SearchDomain.Config.decode(CustomMenuButtons.NEW_TASK.config))
        assertTrue(config.added.isEmpty())
        // A menu stored before these buttons (every other flag set) is given them once, above the calendar's button.
        val before = CustomMenuButtons.DEFAULTS.filterNot { it.id == CustomMenuButtons.NEW_TASK.id || it.id == CustomMenuButtons.TOKEN_LIMITS_SEARCH.id }
        val stored = CustomMenuButtons.encode(before).replace("\"newTaskTokenSeeded\":true", "\"newTaskTokenSeeded\":false")
        val read = CustomMenuButtons.decode(stored).map { it.id }
        val calendar = read.indexOf("d-calendar")
        assertEquals(listOf(CustomMenuButtons.NEW_TASK.id, CustomMenuButtons.TOKEN_LIMITS_SEARCH.id), read.subList(calendar - 2, calendar))
        // ...and never again once the user took them off.
        val removed = CustomMenuButtons.encode(before)
        assertFalse(CustomMenuButtons.decode(removed).any { it.id == CustomMenuButtons.NEW_TASK.id })
    }

    @Test
    fun the_walk_rename_back_to_default_change_the_naming_system_and_its_defaults() {
        var state = seeded()
        // Click "New task" in the left-side menu: a task named by the naming system, carrying "can use token".
        val (made, id) = newTask(state)
        state = made
        assertEquals("New task", state.tasks.getValue(id).title)
        assertEquals(listOf(canUse), state.tasks.getValue(id).categoryIds)
        // Its window: its actions alone, "Name" among its own rows, the naming system in "Default configuration of a new task".
        val group = actionGroup(state, id)
        assertTrue(AddedAction.TaskName in group.actions, "Name is a row of the task itself")
        assertFalse(AddedAction.TaskNewName in group.actions, "the naming system is no row of the task")
        // Thought: "a NEW task… making one": Copy, create & delete › Default configuration of a new task.
        val defaults = group.inner.single { it.title == "Copy, create & delete" }.inner.single { it.title == "Default configuration of a new task" }
        assertTrue(AddedAction.TaskNewName in defaults.actions && AddedAction.TaskNewCategories in defaults.actions)

        // 1. Modify the name.
        state = reduce(state, SchedulerIntent.RenameTask(id, "Dentist"))
        assertEquals("Dentist", state.tasks.getValue(id).title)
        // 2. Back to the default name: what a new task would be named, the task's own title left out.
        assertEquals("New task", TaskNaming.defaultNameOf(state, id))
        state = reduce(state, SchedulerIntent.RenameTask(id, TaskNaming.defaultNameOf(state, id)))
        assertEquals("New task", state.tasks.getValue(id).title)
        // 3. Change the default naming system: "Task {n}".
        state = setNaming(state, 0, "Task {n}")
        assertEquals("Task 1", TaskNaming.defaultNameOf(state, id))
        assertEquals("Task 1", TaskNaming.newTaskName(state))
        // 4. Set back the default naming system: level 0 follows its default again.
        state = setNaming(state, 0, null)
        assertFalse(TaskNaming.isOwn(state.newTaskDefaults.naming, 0))
        assertEquals("New task", TaskNaming.system(state.newTaskDefaults.naming, 0))
        // 5. Change the default default naming system: level 0, following it, changes with it.
        state = setNaming(state, 1, "Chore")
        assertEquals("Chore", TaskNaming.system(state.newTaskDefaults.naming, 0))
        assertEquals("Chore", TaskNaming.newTaskName(state))
        // 6. Etc.: level 0 its own again, then back to its default, which is now "Chore".
        state = setNaming(state, 0, "Errand")
        assertEquals("Errand", TaskNaming.newTaskName(state))
        state = setNaming(state, 0, null)
        assertEquals("Chore", TaskNaming.newTaskName(state))
        // The default's default's default: level 2, under level 1 own — level 1 back to its default reads it.
        state = setNaming(state, 2, "Job {n}")
        assertEquals("Chore", TaskNaming.newTaskName(state))
        state = setNaming(state, 1, null)
        assertEquals("Job 1", TaskNaming.newTaskName(state))
        // Every level back: the app's.
        state = setNaming(state, 2, null)
        assertEquals(emptyList(), state.newTaskDefaults.naming)
        assertEquals("New task 2", TaskNaming.newTaskName(state))
    }

    @Test
    fun the_naming_funnel_numbers_and_chains() {
        assertEquals("New task", TaskNaming.name("New task", emptyList()))
        assertEquals("New task 3", TaskNaming.name("New task", listOf("new task", "New task 2")))
        assertEquals("Task 2", TaskNaming.name("Task {n}", listOf("Task 1")))
        assertEquals(listOf(null, "b"), TaskNaming.withLevel(emptyList(), 1, "b"))
        assertEquals(emptyList(), TaskNaming.withLevel(listOf(null, "b"), 1, " "))
        assertEquals("b", TaskNaming.system(listOf(null, "b"), 0))
        assertEquals(TaskNaming.APP_NAMING, TaskNaming.system(listOf("a"), 1))
        assertEquals("Its default", TaskNaming.levelLabel(1))
    }

    @Test
    fun a_task_made_in_a_tree_cell_carries_the_default_categories_and_none_the_account_lacks() {
        // No "can use token" in the account: a new task carries nothing (every bare test state).
        val bare = newTask(SchedulerState.empty())
        assertTrue(bare.first.tasks.getValue(bare.second).categoryIds.isEmpty())
        // Taken off the default configuration: a new task carries it no more.
        val off = reduce(seeded(), SchedulerIntent.SetNewTaskDefaults(NewTaskDefaults(categoryIds = emptyList())))
        val made = newTask(off)
        assertTrue(made.first.tasks.getValue(made.second).categoryIds.isEmpty())
    }

    @Test
    fun token_limits_are_put_in_once_with_two_quotas_and_every_task_can_use_token() {
        val (withTask, id) = newTask(SchedulerState.empty())
        val state = seeded(withTask)
        assertTrue(state.categories.any { it.id == canUse && it.title == "can use token" })
        val limits = state.categories.single { it.id.value == TokenLimits.TOKEN_LIMITS_ID }
        assertEquals("token limits", limits.title)
        assertEquals(listOf(canUse), limits.quotasProgressOn)
        assertEquals(listOf("Claude", "Gemini"), state.quotas.map { it.title })
        assertTrue(canUse in state.tasks.getValue(id).categoryIds, "a task the account held is given it")
        // Once: the same state again, and nothing put back after the user deleted a quota.
        assertTrue(TokenLimits.withTokenLimits(state, NOW, zone) === state)
        val deleted = state.copy(quotas = state.quotas.filterNot { it.title == "Gemini" })
        assertEquals(listOf("Claude"), TokenLimits.withTokenLimits(deleted, NOW, zone).quotas.map { it.title })
        // The window the menu button opens lists them, by the category, each "title: progression".
        val config = SearchDomain.tokenLimitsConfig()
        val rows = SearchDomain.results(state, config.searchedKinds, config.query, filters = config.filters, sorts = config.sorts, timeZone = zone, nowMillis = NOW)
        assertEquals(listOf("Claude", "Gemini"), rows.map { it.name })
        assertEquals(listOf(SearchDomain.RowPart.Title, SearchDomain.RowPart.Progression), config.rowLayout)
    }

    @Test
    fun a_token_quota_progresses_only_while_a_task_that_can_use_token_is_on_the_line() {
        var state = seeded()
        val (a, token) = newTask(state)
        val (b, other) = newTask(a)
        state = reduce(b, SchedulerIntent.SetTasksCategory(listOf(other), canUse, false))
        assertFalse(canUse in state.tasks.getValue(other).categoryIds)
        val claude = state.quotas.single { it.id == TokenLimits.CLAUDE_QUOTA_ID }
        val loop = QuotaDomain.loopAt(claude, NOW)
        // A day of token work on the loop's second day, a day of other work on its fourth.
        val day = 24 * 60 * 60 * 1000L
        state = state.copy(
            tasks = state.tasks +
                (token to state.tasks.getValue(token).copy(record = listOf(TaskTimeRange(loop.startMillis + day, loop.startMillis + 2 * day)))) +
                (other to state.tasks.getValue(other).copy(record = listOf(TaskTimeRange(loop.startMillis + 3 * day, loop.startMillis + 4 * day)))),
        )
        val spans = assertNotNull(QuotaGate.of(state, claude, loop.startMillis, loop.endMillis, loop.endMillis, zone))
        assertEquals(listOf(loop.startMillis + day to loop.startMillis + 2 * day), spans.spans)
        val profile = QuotaDomain.profile(claude, loop, emptyList(), spans)
        assertEquals(0.0, QuotaDomain.progress(claude, profile, loop.startMillis + day / 2).fraction, 1e-9, "no token task yet")
        assertEquals(0.5, QuotaDomain.progress(claude, profile, loop.startMillis + 3 * day / 2).fraction, 1e-9, "half the token time")
        assertEquals(1.0, QuotaDomain.progress(claude, profile, loop.startMillis + 7 * day / 2).elapsed, 1e-9, "every token hour of the loop is behind")
        // A quota carrying no gating category is not gated: it moves with time, as before.
        assertEquals(null, QuotaGate.of(state.copy(elementLinks = emptyList()), claude, loop.startMillis, loop.endMillis, loop.endMillis, zone))
    }

    @Test
    fun the_new_fields_round_trip_and_a_payload_written_before_them_decodes_to_the_app_defaults() {
        val state = setNaming(seeded(), 1, "Chore")
        val decoded = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(state)))
        assertEquals(state.newTaskDefaults, decoded.newTaskDefaults)
        assertEquals(setOf(TokenLimits.SEEDED, TokenLimits.NO_GEMINI_SEEDED), decoded.appSeeded)
        assertEquals(listOf(canUse), decoded.categories.single { it.id.value == TokenLimits.TOKEN_LIMITS_ID }.quotasProgressOn)
        // The previous shape: no newTaskDefaults, no appSeeded, categories without quotasOn.
        val json = Json { ignoreUnknownKeys = true }
        val root = json.parseToJsonElement(SchedulerStateCodec.encode(state)).jsonObject
        val categories = (root["categories"] as JsonArray).map { JsonObject(it.jsonObject - "quotasOn") }
        val old = JsonObject(root - "newTaskDefaults" - "appSeeded" + ("categories" to JsonArray(categories))).toString()
        val read = assertNotNull(SchedulerStateCodec.decode(old))
        assertEquals(NewTaskDefaults.DEFAULT, read.newTaskDefaults)
        assertTrue(read.appSeeded.isEmpty())
        assertTrue(read.categories.all { it.quotasProgressOn.isEmpty() })
    }

    private fun actionGroup(state: SchedulerState, id: TaskId): SearchDomain.ActionGroup {
        val added = SearchDomain.resolve(state, listOf(SearchDomain.taskKey(id)), { emptyMap() })
        val groups = SearchDomain.actionGroups(SearchDomain.actionsFor(SearchDomain.addedActions("", Kind.entries.toSet(), setOf(Kind.Task)), added), added)
        return groups.single { it.element }
    }

    private companion object {
        /** A Wednesday, 2026-12-02 12:00 UTC. */
        const val NOW: Long = 1_796_212_800_000L
    }
}
