package org.example.project

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.GeneratedScript
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.ScriptOfPlan
import org.example.project.scheduler.domain.ScriptShadow
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.ruleline.ChipIn
import org.example.project.scheduler.ruleline.ChipOn
import org.example.project.scheduler.ruleline.EditAction
import org.example.project.scheduler.ruleline.Edited
import org.example.project.scheduler.ruleline.RerunAction
import org.example.project.scheduler.ruleline.Script
import org.example.project.scheduler.ruleline.TransitionCount
import org.example.project.scheduler.ruleline.parseScript
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/scheduler_requirements.md`: the rules generator *"takes the current state of the line, the current
 * generated script and the chip's position and produces a "generated script""* — **what the script in force on the app's
 * state is** ([SchedulerState.script]): instructions of the script language, whose text reads back into itself, and
 * which, executed, put on the line what the state holds of the plan ahead of the chip.
 */
class GeneratedScriptTest {
    private val HOUR = 3_600_000L
    private val MIN = 60_000L

    /** A Tuesday at 08:00 UTC. */
    private val now = 1_765_267_200_000L
    private val tz = TimeZone.UTC

    private fun account(): SchedulerState {
        var s = SchedulerState.empty().copy(
            screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS,
            sleep = SleepSchedule(sleepDurationMinutes = 8 * 60),
        )
        for ((i, title) in listOf("Read", "Write", "Walk").withIndex()) {
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[i], title))
        }
        return s
    }

    /** A run of a generator on [account], [hours] ahead of the chip, whole. */
    private fun planned(state: SchedulerState = account(), hours: Long = 20): SchedulerState {
        val horizon = SchedulerReducer.scheduleHorizonEndMillis
        val breaks = SchedulerReducer.frozenScreenBreaks
        SchedulerReducer.scheduleHorizonEndMillis = { it + hours * HOUR }
        SchedulerReducer.frozenScreenBreaks = { anchoredRecord(now) } // the three breaks have just ended
        try {
            return SchedulerReducer.reduce(state, SchedulerIntent.RefreshSchedule(now))
        } finally {
            SchedulerReducer.scheduleHorizonEndMillis = horizon
            SchedulerReducer.frozenScreenBreaks = breaks
        }
    }

    @Test
    fun a_script_places_what_its_run_planned_and_says_when_the_generator_runs_again() {
        val s = planned()
        val script = s.script
        assertEquals(GeneratedScript.By.Big, script.by)
        assertEquals(now, script.chipMillis)
        assertEquals(now + 20 * HOUR, script.untilMillis)
        val events = ScriptOfPlan.scriptOf(s, now).events
        val edits = events.filter { it.trigger is ChipIn }.mapNotNull { it.actions.singleOrNull() as? EditAction }
        assertTrue(edits.first().ops.all { it.action == "take" }, "first what an earlier script placed there is taken back")
        val placed = edits.drop(1).map { it.ops.single() }
        assertTrue(placed.all { it.action == "put" })
        val kinds = placed.map { it.kind }.toSet()
        assertTrue(s.tasks.values.filter { it.title in setOf("Read", "Write", "Walk") }.all { ScriptOfPlan.kindOfTask(it.id.value) in kinds }, "$kinds")
        assertTrue(listOf(ScriptOfPlan.BREAK_20S, ScriptOfPlan.BREAK_5MIN, ScriptOfPlan.BREAK_15MIN, ScriptOfPlan.BEFORE_BED).all { it in kinds }, "$kinds")
        assertTrue(kinds.none { it.contains("sleep", ignoreCase = true) }, "no script places \"sleep\" (docs/scheduler/consequences.md)")
        // What it waits for.
        val reruns = events.filter { e -> e.actions.any { it is RerunAction } }.map { it.trigger }
        assertEquals(1, reruns.count { it is ChipIn })
        assertTrue(reruns.any { it is Edited })
        assertTrue(reruns.any { it is TransitionCount }, "no break falls due in mode \"rest\"")
        assertEquals(
            setOf(ScriptOfPlan.BREAK_20S, ScriptOfPlan.BREAK_5MIN, ScriptOfPlan.BREAK_15MIN),
            reruns.filterIsInstance<ChipOn>().onEach { assertEquals(ScriptOfPlan.USER_ACTION, it.kind) }.map { it.also }.toSet(),
        )
        assertEquals(now + 4 * HOUR, script.nextRunAtMillis(now), "4 h on at the default q")
    }

    @Test
    fun the_script_s_text_reads_back_into_the_same_script() {
        val s = planned()
        val text = ScriptOfPlan.textOf(s, now, tz)
        val script = ScriptOfPlan.scriptOf(s, now)
        val back = parseScript(text, Script.of())
        assertEquals(script.text(), back.text())
        assertEquals(script.events, back.events)
        val seconds = (now - s.script.originMillis) / 1000 // (position 0: the start of the machine's own day)
        assertTrue(text.startsWith("Generated script at time $seconds (2025-12-09T08:00, UTC), published at 2025-12-09T08:00 by the big scheduler\n"), text.lines().first())
        assertTrue("task:" in text && " = Read" in text, "each task's kind is named")
        // What waits is what the state keeps, and what the store writes.
        assertEquals(s.script.waiting, parseScript(Script.of(s.script.waiting).text(), Script.of()).events)
    }

    @Test
    fun the_script_executed_from_an_empty_line_puts_on_it_the_plan_the_state_holds() {
        val s = planned()
        val until = now + 12 * HOUR
        val script = parseScript(ScriptOfPlan.textOf(s, now, tz), Script.of())
        // Executed by the line engine as the chip goes; the runs it asks for on the way are answered by the same script.
        val shadow = ScriptShadow.run(s.script.originMillis, now, until, listOf(now to DynamicPeriods.MODE_AT_SCREEN)) { _, _ -> script }
        assertEquals(emptyList(), shadow.refused)
        val wanted = ScriptOfPlan.placements(s.panels, now).filter { it.startMillis < until }.groupBy({ it.kind }, { it.startMillis to minOf(it.endMillis, until) })
        assertTrue(wanted.isNotEmpty())
        assertEquals(wanted.keys, shadow.spans.keys)
        for ((kind, spans) in wanted) {
            val got = shadow.spans.getValue(kind)
            assertTrue(
                got.size == spans.size && spans.zip(got).all { (w, g) -> abs(w.first - g.first) <= 50 && abs(w.second - g.second) <= 50 },
                "$kind: the state holds ${spans.map { (it.first - now) / MIN to (it.second - now) / MIN }}, the script put ${got.map { (it.first - now) / MIN to (it.second - now) / MIN }}",
            )
        }
    }

    @Test
    fun a_block_the_user_placed_is_neither_placed_nor_taken_by_the_script() {
        val base = account()
        val read = base.tasks.values.single { it.title == "Read" }.id
        val mine = SchedulerReducer.reduce(base, SchedulerIntent.AddTaskPanel(taskId = read, title = "Read", startEpochMillis = now + 2 * HOUR, endEpochMillis = now + 3 * HOUR, pins = PanelPins(existence = true)))
        val s = planned(mine)
        val block = s.panels.single { SchedulerDomain.isUsersEdit(it) }
        assertTrue(ScriptOfPlan.placements(s.panels, now).none { it.kind == ScriptOfPlan.kindOfTask(read.value) && it.startMillis < block.endEpochMillis && block.startEpochMillis < it.endMillis }, "it is not the script's")
        val takes = ScriptOfPlan.scriptOf(s, now).events.first().actions.single() as EditAction
        val taken = takes.ops.single { it.kind == ScriptOfPlan.kindOfTask(read.value) }.region
        assertTrue(!taken.contains(s.script.positionOf(now + 2 * HOUR + 30 * MIN)), "docs/scheduler/scheduler_requirements.md: a script never removes elements added by the user")
        assertTrue(taken.contains(s.script.positionOf(now + HOUR)))
    }

    @Test
    fun the_script_loses_what_the_chip_has_gone_through() {
        val s = planned()
        val later = now + 3 * HOUR
        assertTrue(ScriptOfPlan.placements(s.panels, later).all { it.startMillis >= later }, "nothing it says changes the left of the chip")
        assertEquals(s.script.waiting, ScriptOfPlan.scriptOf(s, later).events.takeLast(s.script.waiting.size), "what it waits for stays")
    }

    /** A run of a mode that refuses the breaks puts none the chip is not in, and the end of it asks for another. */
    @Test
    fun a_script_of_a_mode_that_refuses_breaks_puts_no_break_that_has_not_begun() {
        val s = planned()
        val breaks = setOf(ScriptOfPlan.BREAK_20S, ScriptOfPlan.BREAK_5MIN, ScriptOfPlan.BREAK_15MIN)
        val first = ScriptOfPlan.placements(s.panels, now).first { it.kind == ScriptOfPlan.BREAK_5MIN }
        val inIt = first.startMillis + MIN
        val away = s.copy(script = s.script.copy(mode = org.example.project.scheduler.domain.ChipMode.EYES_NO_BREAK, chipMillis = inIt))
        assertEquals(listOf(ScriptOfPlan.BREAK_5MIN to first.endMillis), ScriptOfPlan.placed(away, inIt).filter { it.kind in breaks && it.startMillis <= inIt }.map { it.kind to it.endMillis }, "the one it is in goes on")
        assertTrue(ScriptOfPlan.placed(away, inIt).none { it.kind in breaks && it.startMillis > inIt })
        assertEquals(ScriptOfPlan.placed(s, inIt).filter { it.kind !in breaks }, ScriptOfPlan.placed(away, inIt).filter { it.kind !in breaks })
    }

    @Test
    fun a_mode_transition_asks_for_a_run_where_a_rule_reads_the_mode() {
        fun asks(s: SchedulerState) = ScriptOfPlan.standing(s).any { it.trigger is TransitionCount }
        assertTrue(asks(account()), "the breaks'")
        val off = account().copy(screenBreaks = emptyList())
        assertTrue(!asks(off))
        assertTrue(asks(off.copy(userRules = "x")), "the user's own")
    }
}
