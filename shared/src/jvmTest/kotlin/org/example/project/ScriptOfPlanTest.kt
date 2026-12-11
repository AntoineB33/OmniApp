package org.example.project

import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.ScriptOfPlan
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.ruleline.ChipIn
import org.example.project.scheduler.ruleline.ChipOn
import org.example.project.scheduler.ruleline.ChipThrough
import org.example.project.scheduler.ruleline.EditAction
import org.example.project.scheduler.ruleline.Edited
import org.example.project.scheduler.ruleline.RerunAction
import org.example.project.scheduler.ruleline.Script
import org.example.project.scheduler.ruleline.parseScript
import org.example.project.scheduler.ruleline.pushOf
import org.example.project.scheduler.state.SchedulerState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * `docs/scheduler/scheduler_requirements.md`: a rules generator *"produces a generated script"* — the script of a run
 * ([ScriptOfPlan]) is a `ruleline` [Script]: its placements, a run held at the line for a chip still at a screen, the
 * breaks held at the line (user, 2026-12-12: *"the user is still working on the screen when a 5min break is due, so the
 * script makes the 5min break at [now, now+5min]"*) and its reruns; and its text reads back into the same script.
 */
class ScriptOfPlanTest {
    private val origin = 1_765_400_000_000L
    private val now = origin + 10 * 3_600_000L
    private val min = 60_000L

    private fun run(id: String, a: Long, b: Long) = TaskPanel("auto/$id/$a", TaskId(id), "Task $id", a, b, auto = true)

    private fun breakPanel(label: String, a: Long, b: Long) =
        TaskPanel("side/0/$a", null, label, a, b, screenBreak = true, periodKind = DynamicPeriods.breakKind(label))

    private fun script(): Script {
        val state = SchedulerState.empty().copy(
            panels = listOf(
                run("a", now, now + 30 * min),
                run("b", now + 30 * min, now + 90 * min),
                TaskPanel(SchedulerDomain.LINE_BRANCH_ID_PREFIX + "a/1", TaskId("a"), "Task a", now + 120 * min, now + 180 * min, auto = true),
            ),
        )
        return ScriptOfPlan.build(
            state, now, DynamicPeriods.MODE_AT_SCREEN, now + 200 * min,
            breaks = listOf(breakPanel(DynamicPeriods.LABEL_5MIN, now + 60 * min, now + 65 * min)),
            refillDueMillis = now + 100 * min,
            originMillis = origin,
        )
    }

    @Test
    fun a_run_s_script_places_its_runs_and_breaks_holds_the_line_branch_and_the_breaks_and_asks_for_reruns() {
        val s = script()
        val events = s.events
        val places = events.filter { it.trigger is ChipIn && it.actions.single() is EditAction }
        assertEquals(listOf("task:a", "task:b", ScriptOfPlan.BREAK_5MIN), places.map { (it.actions.single() as EditAction).ops.single().kind })
        val branch = events.single { it.trigger is ChipThrough }
        assertEquals("1", (branch.trigger as ChipThrough).mode)
        assertTrue((branch.actions.single() as EditAction).fromChip)
        val held5 = events.first { (it.trigger as? ChipOn)?.kind == ScriptOfPlan.BREAK_5MIN }
        val push = assertNotNull(pushOf(held5), "the held 5min break is a push of the chip")
        assertEquals("1", push.mode)
        val held20 = events.first { (it.trigger as? ChipOn)?.kind == ScriptOfPlan.BREAK_20S }
        assertEquals("2", (held20.trigger as ChipOn).mode)
        val reruns = events.filter { e -> e.actions.any { it is RerunAction } }
        assertTrue(reruns.any { it.trigger is Edited })
        assertTrue(reruns.any { (it.trigger as? ChipIn)?.mode == "2" } && reruns.any { (it.trigger as? ChipIn)?.mode == "3" })
    }

    @Test
    fun the_script_s_text_reads_back_into_the_same_script() {
        val s = script()
        val text = s.text()
        val back = parseScript("Generated script at time 36000\nheader\n\n" + text, Script())
        assertEquals(text, back.text())
        assertEquals(s.events.map { it.toString() }, back.events.map { it.toString() })
    }
}
