package org.example.project

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.PlanBlock
import org.example.project.scheduler.domain.PlanWindowGoal
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.TaskTreesAsTasks
import org.example.project.scheduler.domain.UserRules
import org.example.project.scheduler.domain.WindowGoals
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.EditExitNavigation
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.WindowGoalForm

/** User 2026-12-31 (*"Extend them"*): [WindowGoals], from the line to the calendar. `docs/user-rules.md`. */
class WindowGoalsTest {
    private val min = 60_000L
    private val hour = 60 * min

    private fun r(s: SchedulerState, i: SchedulerIntent) = SchedulerReducer.reduce(s, i)

    private fun account(): SchedulerState {
        var s = TaskTreesAsTasks.seeded(SchedulerState.empty(), "tree-2026-12-31")
        val treeCell = s.lists[s.rootListId]!!.cellIds.first { s.cells[it]?.taskId != null }
        for (title in listOf("Read", "Write", "Walk")) {
            s = r(s, SchedulerIntent.AddSubTask(treeCell))
            s = r(r(s, SchedulerIntent.UpdateEditText(title)), SchedulerIntent.ExitEdit(EditExitNavigation.Stay))
        }
        return s
    }

    @Test
    fun a_goal_reads_and_reads_back() {
        for (line in listOf("- in any 3h, 10min of \"Walk\"", "- in any 2h30min from \"Read\" or \"Write\", 2 times 5min of \"Walk\"")) {
            val g = WindowGoals.parse(line)
            assertEquals(line, WindowGoals.lineOf(g.withinMillis, g.from, g.times, g.lengthMillis, g.elements))
        }
        assertEquals(listOf("Read", "Write"), WindowGoals.parse("in any 2h from \"Read\" or \"Write\", 1 time 5min of \"Walk\" // legs").from)
    }

    @Test
    fun what_cannot_be_is_refused_with_why() {
        val s = account()
        assertNull(UserRules.check(s, "- in any 3h, 10min of \"Walk\"\n- \"Read\" → \"Write\" on [l, l + 1h]"))
        for ((line, why) in listOf(
            "- in any 3h, 10min of \"Nobody\"" to "no task nor category", "- in any 3h, 10min of \"${PeriodKinds.periodTitle(PeriodKinds.BREAK_5MIN)}\"" to "Optimization goals",
            "- in any 30min, 4 times 10min of \"Walk\"" to "no time for anything else", "- in any 3 hours, 10min of \"Walk\"" to "does not read",
        )) {
            val said = assertNotNull(UserRules.check(s, line), line)
            assertTrue(why in said, "$line: $said")
        }
    }

    @Test
    fun the_past_says_how_long_it_has_waited() {
        val walk = TaskId("w")
        val goal = PlanWindowGoal(setOf(walk), null, 10 * min, 3 * hour, 1)
        val other = TaskId("o")
        fun at(vararg past: PlanBlock, now: Long) = WindowGoals.at(goal, past.toList(), now)
        assertEquals(listOf<Long?>(50 * min), at(PlanBlock(walk, 0, 10 * min), PlanBlock(other, 10 * min, hour), now = hour).waitedMillis)
        assertEquals(listOf<Long?>(null), at(PlanBlock(other, 0, hour), PlanBlock(walk, hour, hour + 10 * min), now = hour + 10 * min).waitedMillis)
        assertEquals(4 * min, at(PlanBlock(other, 0, hour), PlanBlock(walk, hour, hour + 4 * min), now = hour + 4 * min).stretchMillis)
        // The night is no part of what it waited.
        assertEquals(listOf<Long?>(hour), at(PlanBlock(other, 0, hour), now = 9 * hour).waitedMillis)
    }

    /** What is drawn, from the account's own fills: whole, and extended piece by piece. */
    @Test
    fun the_calendar_keeps_it() {
        val now = 1_800_000_000_000L / hour * hour
        fun walks(s: SchedulerState, instant: Boolean, extended: Boolean = false): Pair<List<LongRange>, Long> {
            val laid = SchedulerDomain.fillSchedule(s, now, kotlinx.datetime.TimeZone.UTC, now + (if (extended) 5 else 20) * hour, instant = instant)
                .let { first ->
                    if (!extended) first
                    else SchedulerDomain.fillSchedule(s.copy(panels = first), now, kotlinx.datetime.TimeZone.UTC, now + 20 * hour, keepExistingUntilMillis = now + 5 * hour, instant = instant)
                }
                .filter { it.taskId != null }.map { PlanBlock(it.taskId, it.startEpochMillis, it.endEpochMillis) }.sortedBy { it.startMillis }
            val walk = s.titleToTaskIds["Walk"]!!.single()
            val out = ArrayList<LongRange>()
            for (e in laid) if (e.taskId == walk) {
                val last = out.lastOrNull()
                if (last != null && laid.none { it.taskId != walk && it.startMillis in last.last until e.startMillis } && e.startMillis - last.last <= WindowGoals.SAME_STRETCH_MILLIS) out[out.size - 1] = last.first..e.endMillis
                else out += e.startMillis..e.endMillis
            }
            return out.filter { it.last - it.first >= 10 * min } to laid.last().endMillis
        }
        fun longest(of: Pair<List<LongRange>, Long>): Long =
            (listOf(now) + of.first.map { it.last }).zip(of.first.map { it.first } + of.second).maxOf { (a, b) -> b - a }
        val base = account().copy(sleep = null)
        val ruled = r(base, SchedulerIntent.SetUserRules("- in any 1h, 10min of \"Walk\""))
        assertNull(ruled.categoryRuleError)
        for (instant in listOf(false, true)) {
            assertTrue(longest(walks(base, instant)) > 75 * min, "without it (instant $instant): ${longest(walks(base, instant)) / min} min")
            assertTrue(longest(walks(ruled, instant)) <= 61 * min, "with it (instant $instant): ${longest(walks(ruled, instant)) / min} min")
            assertTrue(longest(walks(ruled, instant, extended = true)) <= 61 * min, "extended (instant $instant): ${longest(walks(ruled, instant, extended = true)) / min} min")
        }
    }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
    @Test
    fun the_form_writes_the_line_and_takes_it_back() {
        var state by mutableStateOf(account())
        val scene = onEdt {
            ImageComposeScene(520, 420, density = Density(1f)) {
                MaterialTheme { Surface { Column { WindowGoalForm(state, listOf("Walk")) { state = r(state, (it as SearchDomain.AddedCommand.Raw).intent) } } } }
            }
        }
        var time = 0L
        fun frames(n: Int = 6) = repeat(n) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
        fun nodes(): List<SemanticsNode> = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
        fun fields() = nodes().filter { SemanticsActions.SetText in it.config }.sortedWith(compareBy({ it.boundsInRoot.top.toInt() / 20 }, { it.boundsInRoot.left }))
        fun type(field: Int, text: String) { onEdt { fields()[field].config[SemanticsActions.SetText].action!!(AnnotatedString(text)) }; frames() }
        fun click(what: String) {
            val at = nodes().first { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == what } == true }.boundsInRoot.center
            onEdt { scene.sendPointerEvent(PointerEventType.Move, at) }
            onEdt { scene.sendPointerEvent(PointerEventType.Press, at, buttons = PointerButtons(isPrimaryPressed = true)) }
            frames(1)
            onEdt { scene.sendPointerEvent(PointerEventType.Release, at, buttons = PointerButtons()) }
            frames()
        }
        try {
            frames(8)
            type(0, "3h"); type(1, "Read"); type(3, "10min")
            click("Add")
            assertEquals("- in any 3h from \"Read\", 10min of \"Walk\"", state.userRules.trim())
            File("build/window-goals.png").apply { parentFile.mkdirs() }.writeBytes(onEdt { scene.render(time * 1_000_000L) }.encodeToData()!!.bytes)
            click("✕")
            assertEquals("", state.userRules.trim())
        } finally {
            onEdt { scene.close() }
        }
    }
}
