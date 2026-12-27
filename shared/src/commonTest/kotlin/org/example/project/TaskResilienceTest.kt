package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `side-dev/README.md` § *Restrictive Period*: **"each task has a resilience value for each kind of
 * restrictive period from 0 to 1"** — the model that replaced the pair of screen switches.
 *
 * Covers the undoable [SchedulerIntent.SetTaskResilience] mutation, defining and removing kinds, and — per
 * docs/invariants/persistence.md's persisted-DB compatibility rule — that a payload written by the *previous* shape (the
 * `onScreen` / `doableDuringBreak` booleans) still loads and is migrated to the resilience it means.
 */
class TaskResilienceTest {

    /** A single task "Solo". */
    private fun stateWithOneTask(): Pair<SchedulerState, TaskId> {
        var s = SchedulerState.empty()
        val c0 = s.lists[s.rootListId]!!.cellIds[0]
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(c0, "Solo"))
        val solo = s.tasks.keys.first { s.tasks[it]!!.title == "Solo" }
        return s to solo
    }

    @Test
    fun a_new_task_is_on_screen_which_is_a_zero_against_no_on_screen_task() {
        val (s, solo) = stateWithOneTask()
        assertEquals(0.0, s.tasks[solo]!!.resilienceFor(PeriodKinds.NO_SCREEN))
        assertTrue(s.tasks[solo]!!.onScreen)
    }

    @Test
    fun a_kind_a_task_was_never_told_about_defaults_to_zero() {
        // A restrictive period restricts: an unmentioned kind turns the task away, which is what "adding a
        // period adds it to every task with the default value 0" means.
        val (s, solo) = stateWithOneTask()
        assertEquals(0.0, s.tasks[solo]!!.resilienceFor("deep focus"))
        assertEquals(0.0, s.tasks[solo]!!.resilienceFor(PeriodKinds.INACTIVITY))
        // …except PeriodKinds.NO_SCREEN, whose default has to be the other answer: an ON-screen task is
        // exactly a 0 against it, so it is the off-screen one that carries an override.
        assertEquals(1.0, PeriodKinds.defaultResilience(PeriodKinds.NO_SCREEN))
    }

    @Test
    fun setting_a_resilience_stores_it_on_the_task() {
        val (s0, solo) = stateWithOneTask()
        val s = SchedulerReducer.reduce(s0, SchedulerIntent.SetTaskResilience(solo, PeriodKinds.NO_SCREEN, 1.0))
        assertFalse(s.tasks[solo]!!.onScreen)
        assertEquals(1.0, s.tasks[solo]!!.resilienceFor(PeriodKinds.NO_SCREEN))
    }

    @Test
    fun a_value_between_the_two_ends_is_stored_as_itself() {
        // The whole point of a multiplier: a task half-resilient to a kind keeps half its percentage there.
        val (s0, solo) = stateWithOneTask()
        val s = SchedulerReducer.reduce(s0, SchedulerIntent.SetTaskResilience(solo, "noisy", 0.5))
        assertEquals(0.5, s.tasks[solo]!!.resilienceFor("noisy"))
    }

    @Test
    fun a_value_equal_to_the_kinds_default_is_stored_as_no_override_at_all() {
        // Overrides only — so a changed default reaches every task that never moved it, exactly as the
        // shortcut bindings work.
        val (s0, solo) = stateWithOneTask()
        val s1 = SchedulerReducer.reduce(s0, SchedulerIntent.SetTaskResilience(solo, "noisy", 0.5))
        assertTrue("noisy" in s1.tasks[solo]!!.resilience)
        val s2 = SchedulerReducer.reduce(s1, SchedulerIntent.SetTaskResilience(solo, "noisy", 0.0))
        assertFalse("noisy" in s2.tasks[solo]!!.resilience)
        assertEquals(0.0, s2.tasks[solo]!!.resilienceFor("noisy"))
    }

    @Test
    fun a_value_outside_zero_to_one_is_healed_to_the_nearest_bound() {
        val (s0, solo) = stateWithOneTask()
        val s = SchedulerReducer.reduce(s0, SchedulerIntent.SetTaskResilience(solo, "noisy", 4.0))
        assertEquals(1.0, s.tasks[solo]!!.resilienceFor("noisy"))
    }

    @Test
    fun undo_restores_the_previous_resilience() {
        val (s0, solo) = stateWithOneTask()
        val s1 = SchedulerReducer.reduce(s0, SchedulerIntent.SetTaskResilience(solo, PeriodKinds.NO_SCREEN, 1.0))
        val undone = SchedulerReducer.reduce(s1, SchedulerIntent.Undo)
        assertTrue(undone.tasks[solo]!!.onScreen)
        val redone = SchedulerReducer.reduce(undone, SchedulerIntent.Redo)
        assertFalse(redone.tasks[solo]!!.onScreen)
    }

    @Test
    fun setting_an_unchanged_resilience_adds_no_history_unit() {
        val (s0, solo) = stateWithOneTask()
        val s = SchedulerReducer.reduce(s0, SchedulerIntent.SetTaskResilience(solo, PeriodKinds.NO_SCREEN, 0.0))
        assertEquals(s0.histories, s.histories)
    }

    @Test
    fun codec_round_trip_preserves_the_whole_map() {
        val (s0, solo) = stateWithOneTask()
        var s = SchedulerReducer.reduce(s0, SchedulerIntent.SetTaskResilience(solo, PeriodKinds.NO_SCREEN, 1.0))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddPeriodKind("noisy"))
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskResilience(solo, "noisy", 0.25))
        val decoded = SchedulerStateCodec.decode(SchedulerStateCodec.encode(s))
        assertNotNull(decoded)
        assertEquals(1.0, decoded.tasks[solo]!!.resilienceFor(PeriodKinds.NO_SCREEN))
        assertEquals(0.25, decoded.tasks[solo]!!.resilienceFor("noisy"))
        assertEquals(listOf("noisy"), decoded.periodKinds)
    }

    // ----- defining kinds -----------------------------------------------------------------------

    @Test
    fun a_new_kind_is_added_to_every_task_at_the_default_value_zero() {
        // The task edit window's `+`. Nothing is written to a single task: an absent override IS the
        // default, which is what makes defining a kind free however many tasks the account holds — and what
        // makes a task created LATER carry the same answer as the ones that were already there.
        val (s0, solo) = stateWithOneTask()
        val s = SchedulerReducer.reduce(s0, SchedulerIntent.AddPeriodKind("deep focus"))
        assertEquals(listOf("deep focus"), s.periodKinds)
        assertEquals(0.0, s.tasks[solo]!!.resilienceFor("deep focus"))
        assertTrue(s.tasks[solo]!!.resilience.none { it.key == "deep focus" })
    }

    @Test
    fun the_built_in_kinds_are_always_offered_and_are_never_in_the_accounts_list() {
        val (s0, _) = stateWithOneTask()
        val s = SchedulerReducer.reduce(s0, SchedulerIntent.AddPeriodKind("deep focus"))
        assertEquals(
            listOf(
                PeriodKinds.INACTIVITY,
                // The other half of the README's one grey kind, split out on 2026-09-12.
                PeriodKinds.SLEEP,
                PeriodKinds.NO_SCREEN,
                PeriodKinds.BEFORE_BED,
                // PRD §8's two layers, as kinds the user can DRAW rather than only read off a lock history.
                PeriodKinds.NO_COMPUTER_UNLOCKED,
                PeriodKinds.NO_PHONE_UNLOCKED,
                // …and their FAKE halves (the "I'm away" button, 2026-09-30).
                PeriodKinds.NOT_ON_A_COMPUTER,
                PeriodKinds.NOT_ON_A_PHONE,
                // The two elements of the default rules of 2026-12-25.
                PeriodKinds.LOOKING_AWAY,
                PeriodKinds.NO_BREAK,
                PeriodKinds.SCREEN_ON,
                // The three screen breaks' kinds (the 20 s one since 2026-10-03).
                PeriodKinds.BREAK_20S,
                PeriodKinds.BREAK_5MIN,
                PeriodKinds.BREAK_15MIN,
                "deep focus",
            ),
            s.allPeriodKinds,
        )
    }

    /**
     * docs/invariants/scheduler.md / the edit window: **"no task allowed" is the one kind a task cannot be given a resilience
     * to** — it accepts nobody by its own name, so its multiplier is always `0` and there is nothing to
     * choose. Every other kind is a constraint the user may put on a task (`default constraints and optimization goals.md`, "Constraints of a
     * task tree"), the 20s break included since 2026-12-25. The window filters its rows with this predicate, so the rule is
     * asserted where it lives rather than in Compose.
     */
    @Test
    fun no_task_allowed_is_the_one_kind_with_no_resilience_to_edit() {
        val (s0, _) = stateWithOneTask()
        val s = SchedulerReducer.reduce(s0, SchedulerIntent.AddPeriodKind("deep focus"))
        assertFalse(PeriodKinds.isResilienceEditable(PeriodKinds.INACTIVITY))
        assertTrue(PeriodKinds.isResilienceEditable(PeriodKinds.NO_SCREEN))
        assertTrue(PeriodKinds.isResilienceEditable("deep focus"))
        // PRD §17's wind-down is an ordinary kind in this respect: "I may still do this in the hour before
        // bed" is a resilience above 0, so the window offers a row for it.
        assertTrue(PeriodKinds.isResilienceEditable(PeriodKinds.BEFORE_BED))
        // What the edit window puts a row against: every kind the account knows, minus that one.
        assertEquals(
            listOf(
                PeriodKinds.SLEEP,
                PeriodKinds.NO_SCREEN,
                PeriodKinds.BEFORE_BED,
                PeriodKinds.NO_COMPUTER_UNLOCKED,
                PeriodKinds.NO_PHONE_UNLOCKED,
                PeriodKinds.NOT_ON_A_COMPUTER,
                PeriodKinds.NOT_ON_A_PHONE,
                PeriodKinds.LOOKING_AWAY,
                PeriodKinds.NO_BREAK,
                PeriodKinds.SCREEN_ON,
                PeriodKinds.BREAK_20S,
                PeriodKinds.BREAK_5MIN,
                PeriodKinds.BREAK_15MIN,
                "deep focus",
            ),
            s.allPeriodKinds.filter(PeriodKinds::isResilienceEditable),
        )
    }

    /**
     * `docs/scheduler/default constraints and optimization goals.md`: *""Inactivity" is where there is no task"* — an override a payload holds
     * for [PeriodKinds.INACTIVITY] is not honoured. Sleep, whose `0` is only a default, is editable like any kind.
     */
    @Test
    fun no_override_opens_what_allows_no_task() {
        val (s0, solo) = stateWithOneTask()
        val s = SchedulerReducer.reduce(s0, SchedulerIntent.SetTaskResilience(solo, PeriodKinds.INACTIVITY, 0.5))
        assertEquals(0.0, s.tasks[solo]!!.resilienceFor(PeriodKinds.INACTIVITY))
        assertTrue(PeriodKinds.isResilienceEditable(PeriodKinds.SLEEP), "a sleep period's 0 is a default")
    }

    @Test
    fun a_built_in_or_blank_kind_cannot_be_defined() {
        val (s0, _) = stateWithOneTask()
        assertEquals(s0.periodKinds, SchedulerReducer.reduce(s0, SchedulerIntent.AddPeriodKind("   ")).periodKinds)
        assertEquals(
            s0.periodKinds,
            SchedulerReducer.reduce(s0, SchedulerIntent.AddPeriodKind(PeriodKinds.NO_SCREEN)).periodKinds,
        )
    }

    @Test
    fun a_kind_is_normalized_so_one_name_is_one_kind() {
        val (s0, _) = stateWithOneTask()
        var s = SchedulerReducer.reduce(s0, SchedulerIntent.AddPeriodKind("  deep   focus "))
        assertEquals(listOf("deep focus"), s.periodKinds)
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddPeriodKind("Deep Focus"))
        assertEquals(listOf("deep focus"), s.periodKinds)
    }

    @Test
    fun removing_a_kind_takes_every_tasks_value_for_it_with_it() {
        // A resilience to a kind that no longer exists is unreachable state, and would silently come back
        // if the kind were re-added under the same name.
        val (s0, solo) = stateWithOneTask()
        var s = SchedulerReducer.reduce(s0, SchedulerIntent.AddPeriodKind("noisy"))
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskResilience(solo, "noisy", 0.25))
        s = SchedulerReducer.reduce(s, SchedulerIntent.RemovePeriodKind("noisy"))
        assertEquals(emptyList(), s.periodKinds)
        assertFalse("noisy" in s.tasks[solo]!!.resilience)
        assertEquals(0.0, s.tasks[solo]!!.resilienceFor("noisy"))
    }

    @Test
    fun a_built_in_kind_cannot_be_removed() {
        val (s0, solo) = stateWithOneTask()
        val s = SchedulerReducer.reduce(s0, SchedulerIntent.RemovePeriodKind(PeriodKinds.NO_SCREEN))
        assertEquals(0.0, s.tasks[solo]!!.resilienceFor(PeriodKinds.NO_SCREEN))
    }

    // ----- the previous persisted shape ---------------------------------------------------------

    @Test
    fun codec_migrates_the_pre_resilience_on_screen_flag() {
        // docs/invariants/persistence.md persisted-DB rule: a payload written by the previous shape must still load. An
        // on-screen task is exactly a 0 against PeriodKinds.NO_SCREEN.
        val json =
            """
            {"rootListId":"L","lists":[{"id":"L","parentCellId":null,"cellIds":["c0"]}],
             "cells":[{"id":"c0","parentListId":"L","taskId":"t0"}],
             "tasks":[{"id":"t0","title":"X","occurrences":["c0"],"onScreen":true,"doableDuringBreak":true}]}
            """.trimIndent()
        val decoded = SchedulerStateCodec.decode(json)
        assertNotNull(decoded)
        val task = decoded.tasks[TaskId("t0")]!!
        assertEquals(0.0, task.resilienceFor(PeriodKinds.NO_SCREEN))
        assertTrue(task.onScreen)
    }

    @Test
    fun codec_migrates_the_pre_resilience_off_screen_flag_to_no_override() {
        val json =
            """
            {"rootListId":"L","lists":[{"id":"L","parentCellId":null,"cellIds":["c0"]}],
             "cells":[{"id":"c0","parentListId":"L","taskId":"t0"}],
             "tasks":[{"id":"t0","title":"X","occurrences":["c0"],"onScreen":false}]}
            """.trimIndent()
        val decoded = SchedulerStateCodec.decode(json)
        assertNotNull(decoded)
        val task = decoded.tasks[TaskId("t0")]!!
        assertEquals(emptyMap(), task.resilience)
        assertFalse(task.onScreen)
    }

    @Test
    fun codec_decodes_a_payload_with_neither_field_to_the_pre_switch_default() {
        val json =
            """
            {"rootListId":"L","lists":[{"id":"L","parentCellId":null,"cellIds":["c0"]}],
             "cells":[{"id":"c0","parentListId":"L","taskId":null}],
             "tasks":[{"id":"t0","title":"X"}]}
            """.trimIndent()
        val decoded = SchedulerStateCodec.decode(json)
        assertNotNull(decoded)
        assertTrue(decoded.tasks[TaskId("t0")]!!.onScreen)
    }

    @Test
    fun codec_heals_a_resilience_outside_zero_to_one_and_drops_a_redundant_override() {
        // A hand-edited or older payload cannot leave a task carrying a value the rules refuse today.
        val json =
            """
            {"rootListId":"L","lists":[{"id":"L","parentCellId":null,"cellIds":["c0"]}],
             "cells":[{"id":"c0","parentListId":"L","taskId":"t0"}],
             "tasks":[{"id":"t0","title":"X","occurrences":["c0"],
                       "resilience":{"noisy":7.5,"quiet":0.0,"no on-screen task":0.0}}]}
            """.trimIndent()
        val decoded = SchedulerStateCodec.decode(json)
        assertNotNull(decoded)
        val task = decoded.tasks[TaskId("t0")]!!
        assertEquals(1.0, task.resilienceFor("noisy"))
        // `quiet: 0` IS the default for a user-defined kind, so it is redundant and is dropped…
        assertFalse("quiet" in task.resilience)
        // …while `no on-screen task: 0` is an override, that kind's default being 1 — and it is kept under
        // the kind's NAME rather than the spelling the payload used, which is the migration a task's
        // on-screen answer hangs on ([PeriodKinds.migrateStoredKind]).
        assertEquals(0.0, task.resilienceFor(PeriodKinds.NO_SCREEN))
        assertTrue(PeriodKinds.NO_SCREEN in task.resilience)
        assertTrue("no on-screen task" !in task.resilience)
        assertTrue(task.onScreen)
    }
}
