package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.MdDomain
import org.example.project.scheduler.domain.MdElement
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.ContextPair
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.domain.SearchDomain.PairsOutcome
import org.example.project.scheduler.domain.WorkplaceSetup
import org.example.project.scheduler.model.AlarmEntry
import org.example.project.scheduler.model.Category
import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.model.ChoreEntry
import org.example.project.scheduler.model.ChronoEntry
import org.example.project.scheduler.model.QuotaEntry
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TimerEntry
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * User rule 2026-12-09 (*"must be done for everything the user should be able to change, except maybe some exceptions"*;
 * *"When finished, the user can change the title of several 'quota' elements this way for instance"*): every value an
 * element holds that its row changes has the "every element's value" button, and moving elements into a pair gives them
 * that pair's value — written through the action's own intents ([SearchDomain.contextPairsOutcome]).
 */
class EveryValueWritesTest {
    private val account: SchedulerState = SchedulerState.empty().let { empty ->
        empty.copy(
            tasks = empty.tasks + listOf("a", "b", "c").associate { TaskId(it) to Task(TaskId(it), it.uppercase()) },
            categories = listOf(Category(CategoryId("k1"), "K1"), Category(CategoryId("k2"), "K2")),
            alarms = listOf(AlarmEntry(id = "al", label = "wake", timeOfDayMinutes = 420)),
            timers = listOf(TimerEntry(id = "t", label = "tea")),
            chronos = listOf(ChronoEntry(id = "ch", label = "run")),
            quotas = listOf(QuotaEntry(id = "q1", title = "Gym"), QuotaEntry(id = "q2", title = "Read"), QuotaEntry(id = "q3", title = "Swim")),
            chores = listOf(ChoreEntry(title = "water", spanDays = 1.0)),
            workplaceSetups = listOf(WorkplaceSetup(id = "w1", title = "desk"), WorkplaceSetup(id = "w2", title = "lab")),
            mdElements = listOf(MdElement(id = "m1", text = "note", of = listOf("Task/a"))),
            audios = listOf(
                org.example.project.scheduler.domain.AudioElement(id = "au1", title = "rain", url = "https://youtu.be/video000001", startMillis = 5_000L, endMillis = 65_000L),
                org.example.project.scheduler.domain.AudioElement(id = "au2", title = "sea"),
            ),
            playlists = listOf(
                org.example.project.scheduler.domain.PlaylistElement(id = "pl1", title = "night", audioIds = listOf("au1"), random = false, onlyWithEarbuds = false),
                org.example.project.scheduler.domain.PlaylistElement(id = "pl2", title = "day"),
            ),
        )
    }

    private fun rows(state: SchedulerState, kind: Kind) = SearchDomain.results(state, setOf(kind), "").filter { it.kind == kind }

    private fun everyRow(state: SchedulerState) = SearchDomain.results(state, SearchDomain.CONTEXT_KINDS, "").filter { it.kind in SearchDomain.CONTEXT_KINDS }

    /** [keys] moved into the pair holding [into]; every other pair loses them — what pop-up window B does. */
    private fun movedInto(pairs: List<ContextPair>, into: String, keys: List<String>): List<ContextPair> =
        pairs.map { pair ->
            val own = pair.keys ?: return@map pair
            if (into in own) pair.copy(keys = (own + keys).distinct()) else pair.copy(keys = own - keys.toSet())
        }

    /** The writes of [pairs] for [action] over [elements], applied to [state]. */
    private fun applied(state: SchedulerState, action: AddedAction, kind: Kind?, elements: List<SearchDomain.Result>, pairs: (List<ContextPair>) -> List<ContextPair>): SchedulerState {
        val derived = SearchDomain.actionContextPairs(state, action, elements)
        val outcome = SearchDomain.contextPairsOutcome(state, action, kind, pairs(derived), derived, elements.associateBy(SearchDomain::keyOf), others = null) { it }
        val writes = (outcome as? PairsOutcome.Writes)?.writes ?: error("no writes: $outcome")
        assertTrue(writes.isNotEmpty(), "something to write")
        var next = state
        for (w in writes) SearchDomain.addedIntents(next, w.to, w.command, 0L).forEach { next = SchedulerReducer.reduce(next, it) }
        return next
    }

    /** User 2027-01-01: each value of an audio and of a playlist given to another one. */
    @Test
    fun an_audio_and_a_playlist_are_given_another_s_values() {
        fun given(action: AddedAction, kind: Kind, from: String, to: String): SchedulerState {
            val held = rows(account, kind)
            val key = { id: String -> SearchDomain.keyOf(held.single { (it as SearchDomain.ItemResult).id == id }) }
            return applied(account, action, kind, held) { movedInto(it, key(from), listOf(key(to))) }
        }
        fun audio(action: AddedAction) = given(action, Kind.Audio, "au1", "au2").audios.single { it.id == "au2" }
        fun playlist(action: AddedAction) = given(action, Kind.Playlist, "pl1", "pl2").playlists.single { it.id == "pl2" }
        assertEquals("https://youtu.be/video000001", audio(AddedAction.AudioSource).url)
        assertEquals(5_000L to 65_000L, audio(AddedAction.AudioCut).let { it.startMillis to it.endMillis })
        assertEquals("rain", audio(AddedAction.AudioTitle).title)
        assertEquals(listOf("au1", "au2"), given(AddedAction.AudioPlaylists, Kind.Audio, "au1", "au2").playlists.single { it.id == "pl1" }.audioIds)
        assertEquals(listOf("au1"), playlist(AddedAction.PlaylistAudios).audioIds)
        assertEquals(false, playlist(AddedAction.PlaylistRandom).random)
        assertEquals(false, playlist(AddedAction.PlaylistEarbuds).onlyWithEarbuds)
    }

    /**
     * User 2026-12-09: "Ends", a row of a timer's "Run" — two running timers, one ending later: moved into the other's
     * pair, it is given that end, still running.
     */
    @Test
    fun a_timer_is_given_another_s_end() {
        val now = org.example.project.time.SystemAppClock.nowMillis()
        val running = account.copy(
            timers = listOf(
                TimerEntry(id = "t", label = "tea", endsAtMillis = now + 600_000L),
                TimerEntry(id = "u", label = "eggs", endsAtMillis = now + 900_000L),
            ),
        )
        val timers = rows(running, Kind.Timer)
        assertTrue(SearchDomain.hasValuePairs(running, AddedAction.TimerEnds, timers.take(1)))
        val next = applied(running, AddedAction.TimerEnds, Kind.Timer, timers) { movedInto(it, "Timer/t", listOf("Timer/u")) }
        val ends = next.timers.associate { it.id to it.endsAtMillis!! / 1000L }
        assertEquals(ends.getValue("t"), ends.getValue("u"), "u ends when t does: $ends")
    }

    @Test
    fun several_quotas_are_given_one_title() {
        val quotas = rows(account, Kind.Quota)
        assertTrue(SearchDomain.hasValuePairs(account, AddedAction.QuotaTitle, quotas.take(1)))
        val next = applied(account, AddedAction.QuotaTitle, Kind.Quota, quotas) { movedInto(it, "Quota/q2", listOf("Quota/q1", "Quota/q3")) }
        assertEquals(listOf("Read", "Read", "Read"), next.quotas.map { it.title })
    }

    @Test
    fun several_tasks_are_given_one_name() {
        val tasks = rows(account, Kind.Task)
        val a = SearchDomain.taskKey(TaskId("a"))
        val c = SearchDomain.taskKey(TaskId("c"))
        val next = applied(account, AddedAction.TaskName, Kind.Task, tasks) { movedInto(it, a, listOf(c)) }
        assertEquals("A", next.tasks.getValue(TaskId("c")).title)
    }

    @Test
    fun several_workplace_setups_are_given_one_title() {
        val setups = rows(account, Kind.WorkplaceSetup)
        val next = applied(account, AddedAction.WorkplaceTitle, Kind.WorkplaceSetup, setups) { movedInto(it, "WorkplaceSetup/w1", listOf("WorkplaceSetup/w2")) }
        assertEquals(listOf("desk", "desk"), next.workplaceSetups.map { it.title })
    }

    @Test
    fun notes_of_any_element_are_given_to_others() {
        val all = everyRow(account)
        val a = SearchDomain.taskKey(TaskId("a"))
        assertTrue(SearchDomain.hasValuePairs(account, AddedAction.ElementMd, all.filter { SearchDomain.keyOf(it) == a }))
        val pairs = SearchDomain.actionContextPairs(account, AddedAction.ElementMd, all, first = setOf(a))
        assertEquals(listOf(a), pairs.first().keys, "the asked element's pair first, no \"no state\" pair")
        assertTrue(pairs.none { it.keys == null })
        val next = applied(account, AddedAction.ElementMd, null, all) { movedInto(it, a, listOf("Quota/q1")) }
        assertEquals(setOf(a, "Quota/q1"), next.mdElements.single().of.toSet())
        assertEquals(setOf("m1"), MdDomain.associatedWith(next, "Quota/q1").map { it.id }.toSet())
    }

    /**
     * The guard: every action of a kind holds a value its row gives through the pairs — or is named, with why, in
     * [SearchDomain.NO_VALUE_ACTIONS]. A new action is in neither until it is read ([SearchDomain.actionStateOf]).
     */
    @Test
    fun every_action_of_a_kind_has_the_button_or_is_named_an_exception() {
        val missing = SearchDomain.AddedAction.entries.filter { action ->
            val kind = action.section ?: return@filter false
            if (SearchDomain.isSetAction(action) || action in SearchDomain.NO_VALUE_ACTIONS || action in SearchDomain.RETIRED_ACTIONS) return@filter false
            // (the guided blinks are the eye breaks' own, and no other period's)
            val sample = rows(account, kind).filter { action != AddedAction.PeriodGuidesBlinks || SearchDomain.isEyeBreak(it) }.take(1)
            sample.isEmpty() || !SearchDomain.hasValuePairs(account, action, sample)
        }
        assertEquals(emptyList(), missing, "actions with neither the button nor a reason")
    }
}
