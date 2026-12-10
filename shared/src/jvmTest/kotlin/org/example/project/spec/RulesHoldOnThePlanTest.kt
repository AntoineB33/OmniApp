package org.example.project.spec

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * R43: *"The rules hold all at once: a rule reads the line that meets all of them, what the other rules place
 * included"*. The user's rules whose left side is a task the generated script lays: what the plan returns is the line
 * they read, so every rule holds on it — however the refusals of one task after the other chain into each other.
 */
class RulesHoldOnThePlanTest {
    private val day = 86_400_000L
    private val h = 3_600_000L
    private val min = 60_000L
    private val t0 = 1_900_800_000_000L / day * day
    private val now = t0 + 9 * h

    private fun planned(state: SchedulerState): SchedulerState {
        val env = SchedulerDomain.breakEnvironment(state, now, now + day, TimeZone.UTC)
        val first = SchedulerDomain.stepScreenBreaks(state.screenBreaks, null, now, env.periods, DynamicPeriods.MODE_AT_SCREEN).record
        SchedulerReducer.frozenScreenBreaks = { first }
        SchedulerReducer.scheduleHorizonEndMillis = { it + day }
        val zone = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        return try {
            SchedulerReducer.reduce(state, SchedulerIntent.RefreshSchedule(now, horizonCapMillis = now + day))
        } finally {
            SchedulerReducer.releaseEngineSeams()
            java.util.TimeZone.setDefault(zone)
        }
    }

    private fun account(): SchedulerState {
        var state = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        for (title in listOf("Work", "Read")) {
            state = SchedulerReducer.reduce(state, SchedulerIntent.SetCellTitle(state.lists[state.rootListId]!!.cellIds.last(), title))
        }
        return state
    }

    private data class Refusal(val left: String, val refused: String, val minutes: Int) {
        val text get() = "- \"$left\" → no \"$refused\" on [r, r + ${minutes}min]"
    }

    /** The spans of [title]'s runs ahead of the line, touching ones merged: the components the rules read. */
    private fun components(state: SchedulerState, title: String): List<LongRange> {
        val spans =
            state.panels
                .filter { state.tasks[it.taskId]?.title == title && !it.isRestrictivePeriod && it.endEpochMillis > now - 2 * h }
                .map { it.startEpochMillis to it.endEpochMillis }
                .sortedBy { it.first }
        val out = ArrayList<LongRange>()
        for ((a, b) in spans) {
            val last = out.lastOrNull()
            if (last != null && a <= last.last) out[out.size - 1] = last.first..maxOf(last.last, b) else out += a..b
        }
        return out
    }

    @Test
    fun refusals_chained_through_the_plan_hold_on_what_it_returns() {
        val failures = ArrayList<String>()
        var checked = 0
        for (seed in 0 until 40) {
            val rnd = kotlin.random.Random(seed)
            val refusals =
                (0 until 1 + rnd.nextInt(3)).map {
                    val left = if (rnd.nextBoolean()) "Work" else "Read"
                    val refused = if (rnd.nextInt(3) == 0) left else if (left == "Work") "Read" else "Work"
                    Refusal(left, refused, listOf(10, 20, 30, 45, 60, 90)[rnd.nextInt(6)])
                }.distinct()
            val rules = refusals.joinToString("\n") { it.text }
            val ruled = SchedulerReducer.reduce(account(), SchedulerIntent.SetUserRules(rules))
            assertNull(ruled.categoryRuleError, rules)
            val plan = planned(ruled)
            for (rule in refusals) {
                val refused = components(plan, rule.refused)
                for (c in components(plan, rule.left)) {
                    val r = c.last
                    val until = r + rule.minutes * min
                    if (r < now || until > now + day - 2 * h) continue
                    checked++
                    val inside = refused.filter { it.first < until && it.last > r }
                    if (inside.isNotEmpty()) {
                        failures +=
                            "seed $seed, ${rule.text}: ${rule.refused} at " +
                            inside.joinToString { "${(it.first - now) / min}..${(it.last - now) / min}" } +
                            " min, after ${rule.left} ending at ${(r - now) / min} min  [rules: ${rules.replace("\n", " ; ")}]"
                    }
                }
            }
        }
        println("R43 probe: $checked rule readings checked on the plans, ${failures.size} broken")
        failures.groupBy { it.substringBefore(":") + " " + it.substringAfter("[rules: ") }.forEach { (k, v) -> println("R43 broken ${v.size}x  $k") }
        assertEquals(emptyList(), failures.take(10))
    }
}
