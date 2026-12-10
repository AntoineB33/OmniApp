package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.ContextPair
import org.example.project.scheduler.domain.SearchDomain.PairsOutcome
import org.example.project.scheduler.domain.WorkplaceSetup
import org.example.project.scheduler.model.AlarmEntry
import org.example.project.scheduler.model.AlertSettings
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
 * User 2026-12-09 (*"Do you guarantee that if I find another random, even more far-fetched scenario, it will be
 * successful?"* — *"go on"*): **every combination, not a sample.** For every action whose value is read off each element
 * ([SearchDomain.hasValuePairs]), every element of its kind and every other pair: the element moved into that pair (what
 * pop-up window B does) is written through the action's own intents, and read back in that pair. A combination with no
 * writes, a red outcome or the element elsewhere afterwards fails, named.
 */
class EveryCombinationTest {
    /** Two or three of every kind, their values differing, so most actions have more than one pair to move between. */
    private val account: SchedulerState = SchedulerState.empty().let { empty ->
        empty.copy(
            tasks = empty.tasks + listOf("a", "b", "c").associate { TaskId(it) to Task(TaskId(it), it.uppercase()) } +
                (TaskId("d") to Task(TaskId("d"), "D", minimumMinutes = 45, minimumFormula = "x", resilience = mapOf("noScreen" to 1.0), text = "t")),
            categories = listOf(Category(CategoryId("k1"), "K1"), Category(CategoryId("k2"), "K2")),
            alarms = listOf(
                AlarmEntry(id = "al", label = "wake", timeOfDayMinutes = 420),
                AlarmEntry(
                    id = "am", label = "lunch", timeOfDayMinutes = 750, soundSeconds = 20, alert = AlertSettings.REMINDER,
                    days = setOf(kotlinx.datetime.DayOfWeek.MONDAY), repeats = false, enabled = false,
                ),
            ),
            timers = listOf(
                TimerEntry(id = "t", label = "tea"),
                TimerEntry(
                    id = "u", label = "eggs", durationSeconds = 420, soundSeconds = 15, remainingMillis = 100_000L, goesNegative = true,
                    alert = AlertSettings.REMINDER,
                ),
            ),
            chronos = listOf(ChronoEntry(id = "ch", label = "run"), ChronoEntry(id = "ci", label = "swim", bankedMillis = 60_000L)),
            quotas = listOf(QuotaEntry(id = "q1", title = "Gym"), QuotaEntry(id = "q2", title = "Read", amount = 3.0, repeats = false, resilience = mapOf("x" to 0.5), repeatCount = 2)),
            // With ids, as decode and the reducer give every reminder ([SchedulerDomain.assignReminderIds]): one keyed by its
            // title is a shape no stored account holds.
            chores = listOf(ChoreEntry(id = "r1", title = "water", spanDays = 1.0), ChoreEntry(id = "r2", title = "bins", spanDays = 7.0, timeOfDayMinutes = 1200, constrainedToReminderId = "r1", alert = AlertSettings.RING)),
            workplaceSetups = listOf(WorkplaceSetup(id = "w1", title = "desk"), WorkplaceSetup(id = "w2", title = "lab", os = org.example.project.scheduler.domain.WorkplaceOs.entries.last(), windows = emptyList())),
        )
    }

    private fun rows(state: SchedulerState, kind: SearchDomain.Kind) =
        SearchDomain.results(state, setOf(kind), "").filter { it.kind == kind }

    private fun movedInto(pairs: List<ContextPair>, into: Int, key: String): List<ContextPair> =
        pairs.mapIndexed { i, pair ->
            val own = pair.keys ?: return@mapIndexed pair
            if (i == into) pair.copy(keys = (own + key).distinct()) else pair.copy(keys = own - key)
        }

    /**
     * The moves no write can make — the pairs turn red, said why ([SearchDomain.contextPairsOutcome]): a 5-min timer given
     * another's 5 min 20 s elapsed (one that never goes below zero cannot have run longer than its run). A run is its start
     * button's two states since 2026-12-10, running or stopped: an idle chrono given "stopped" is no longer impossible.
     */
    private val IMPOSSIBLE = setOf("TimerElapsed: tea")

    @Test
    fun every_element_moved_into_every_pair_of_every_value_holds_it() {
        val failures = mutableListOf<String>()
        var exercised = 0
        val single = mutableListOf<String>()
        for (action in AddedAction.entries) {
            val kind = action.section ?: continue
            if (SearchDomain.isSetAction(action) || action in SearchDomain.NO_VALUE_ACTIONS || action in SearchDomain.RETIRED_ACTIONS) continue
            val elements = rows(account, kind)
            if (elements.isEmpty() || !SearchDomain.hasValuePairs(account, action, elements.take(1))) continue
            val derived = SearchDomain.actionContextPairs(account, action, elements)
            if (derived.size < 2) { single += action.name; continue }
            for ((into, target) in derived.withIndex()) {
                val targetKeys = target.keys ?: continue
                for (element in elements) {
                    val key = SearchDomain.keyOf(element)
                    if (key in targetKeys) continue
                    val name = "${action.name}: ${element.name} into pair $into ($targetKeys)"
                    exercised++
                    val outcome = SearchDomain.contextPairsOutcome(
                        account, action, kind, movedInto(derived, into, key), derived, elements.associateBy(SearchDomain::keyOf), others = null,
                    ) { it }
                    val writes = (outcome as? PairsOutcome.Writes)?.writes
                    if (outcome is PairsOutcome.Problem && action.name + ": " + element.name in IMPOSSIBLE) continue
                    if (writes.isNullOrEmpty()) { failures += "$name: $outcome"; continue }
                    var next = account
                    runCatching {
                        for (w in writes) SearchDomain.addedIntents(next, w.to, w.command, 0L).forEach { next = SchedulerReducer.reduce(next, it) }
                    }.onFailure { failures += "$name: threw $it"; continue }
                    val after = SearchDomain.actionContextPairs(next, action, rows(next, kind))
                    val holder = after.firstOrNull { key in it.keys.orEmpty() }?.keys.orEmpty()
                    if (targetKeys.none { it in holder }) failures += "$name: read back in $holder"
                }
            }
        }
        println("every-combination: $exercised moves checked; one pair only here: $single")
        assertTrue(exercised > 20, "the check moved something: $exercised")
        assertEquals(emptyList(), failures, "combinations that did not hold")
    }
}
