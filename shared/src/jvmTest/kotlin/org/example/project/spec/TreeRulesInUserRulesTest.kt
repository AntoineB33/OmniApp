package org.example.project.spec

import java.util.TimeZone as SystemZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.TaskTreesAsTasks
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * The rules the user writes, held with the constraints of the task trees and with the default rules, on the calendar
 * (`docs/scheduler/scheduler requirements.md`: the rules hold all at once; `docs/general/default behaviors.md`: a parent goes with one of its
 * children, siblings do not overlap). One account: Work{Read, Write} and Rest, all of them needing the eyes, a "gym" from 11:00 to 12:00, the
 * chip at 9:00. Minutes are from the chip.
 */
class TreeRulesInUserRulesTest {
    private val day = 86_400_000L
    private val hour = 3_600_000L
    private val min = 60_000L
    private val t0 = 1_900_800_000_000L / day * day
    private val now = t0 + 9 * hour
    private val zone = SystemZone.getDefault()

    @BeforeTest
    fun utc() = SystemZone.setDefault(SystemZone.getTimeZone("UTC"))

    @AfterTest
    fun back() {
        SchedulerReducer.releaseEngineSeams()
        SystemZone.setDefault(zone)
    }

    private fun SchedulerState.on(i: SchedulerIntent) = SchedulerReducer.reduce(this, i)
    private fun SchedulerState.id(title: String): TaskId = tasks.values.first { it.title == title }.id
    private fun SchedulerState.under(id: TaskId, title: String) = on(SchedulerIntent.SetCellTitle(lists[tasks[id]!!.childListId!!]!!.cellIds.last(), title))
    private fun at(minutes: Int) = now + minutes * min

    private fun account(): SchedulerState {
        var s = TaskTreesAsTasks.seeded(SchedulerState.empty(), "main").copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        val main = TaskTreesAsTasks.topTaskIds(s).single()
        s = s.under(main, "Work")
        s = s.under(s.id("Work"), "Read")
        s = s.under(s.id("Work"), "Write")
        s = s.under(main, "Rest")
        s = s.on(SchedulerIntent.AddPeriodKind("gym")).on(SchedulerIntent.AddPeriodKind("quiet"))
        return s.on(SchedulerIntent.AddRestrictivePeriod("gym", at(120), at(180)))
    }

    private fun SchedulerState.block(title: String, from: Int, to: Int) = on(SchedulerIntent.AddTaskPanel(id(title), title, at(from), at(to), PanelPins(existence = true)))
    private fun SchedulerState.period(kind: String, from: Int, to: Int) = on(SchedulerIntent.AddRestrictivePeriod(kind, at(from), at(to)))
    private fun SchedulerState.offScreen(title: String) = on(SchedulerIntent.SetTaskResilience(id(title), PeriodKinds.NO_SCREEN, 1.0))

    /** [rules] written, and accepted. */
    private fun SchedulerState.ruled(rules: String): SchedulerState = on(SchedulerIntent.SetUserRules(rules)).also { assertNull(it.categoryRuleError, rules) }

    private fun SchedulerState.planned(): SchedulerState {
        val env = SchedulerDomain.breakEnvironment(this, now, now + day, TimeZone.UTC)
        val record = SchedulerDomain.stepScreenBreaks(screenBreaks, null, now, env.periods, DynamicPeriods.MODE_AT_SCREEN).record
        SchedulerReducer.frozenScreenBreaks = { record }
        SchedulerReducer.scheduleHorizonEndMillis = { it + day }
        return on(SchedulerIntent.RefreshSchedule(now, horizonCapMillis = now + day))
    }

    private fun covered(panels: List<TaskPanel>, from: Int, to: Int): Double =
        EyesRulesOracle.merge(panels.map { EyesRulesOracle.Span(maxOf(it.startEpochMillis, at(from)), minOf(it.endEpochMillis, at(to))) }).sumOf { it.length } / min.toDouble()

    /** The minutes of [title] in `[from, to)`. */
    private fun SchedulerState.minutesOf(title: String, from: Int, to: Int) = covered(panels.filter { it.taskId != null && it.title == title && !it.isRestrictivePeriod }, from, to)
    private fun SchedulerState.minutesOfPeriod(kind: String, from: Int, to: Int) = covered(panels.filter { it.isRestrictivePeriod && it.restrictiveKind == kind }, from, to)
    private fun SchedulerState.breaksIn(from: Int, to: Int) = panels.filter { it.screenBreak && it.endEpochMillis > at(from) && it.startEpochMillis < at(to) }
    private fun SchedulerState.breakTimes(kind: String) = panels.filter { it.screenBreak && it.restrictiveKind == kind }.map { it.startEpochMillis to it.endEpochMillis }.sortedBy { it.first }

    private fun assertAllAlong(expected: Double, actual: Double, what: String) = assertEquals(expected, actual, 0.05, what)

    // --- the constraints of the tree

    @Test
    fun a_parent_refused_somewhere_takes_its_children_with_it() {
        val s = account().ruled("- \"gym\" → no \"Work\" on [l + 1h, l + 2h]").planned()
        assertAllAlong(0.0, s.minutesOf("Read", 180, 240) + s.minutesOf("Write", 180, 240), "a child of Work without it")
        assertTrue(s.minutesOf("Rest", 180, 240) > 50, "the hour is Rest's, but for the breaks")
    }

    @Test
    fun a_parent_asked_for_is_one_of_its_children() {
        val s = account().ruled("- \"gym\" → \"Work\" on [l + 1h, l + 2h]").planned()
        assertAllAlong(0.0, s.minutesOf("Rest", 180, 240), "Rest where Work is to be")
        assertAllAlong(60.0, s.minutesOf("Read", 180, 240) + s.minutesOf("Write", 180, 240), "Work, by its children")
        assertEquals(emptyList(), s.breaksIn(181, 239), "a break where a task that needs the eyes is to be")
    }

    @Test
    fun what_a_parent_brings_comes_with_each_of_its_children() {
        val quiet = account().ruled("- \"Work\" → \"quiet\"").planned()
        for (run in quiet.panels.filter { SchedulerDomain.isPlanRun(it) && it.title in setOf("Read", "Write") && it.endEpochMillis < at(600) }) {
            val length = (run.endEpochMillis - run.startEpochMillis) / min.toDouble()
            val over = quiet.panels.filter { it.isRestrictivePeriod && it.restrictiveKind == "quiet" }
            val on = EyesRulesOracle.merge(over.map { EyesRulesOracle.Span(maxOf(it.startEpochMillis, run.startEpochMillis), minOf(it.endEpochMillis, run.endEpochMillis)) }).sumOf { it.length } / min.toDouble()
            assertAllAlong(length, on, "quiet with ${run.title}")
        }
        val alone = account().ruled("- \"Work\" → no \"Rest\" on [r, r + 1h]").planned()
        val work = alone.panels.filter { it.taskId != null && it.title in setOf("Read", "Write") }.map { it.endEpochMillis }
        for (rest in alone.panels.filter { it.title == "Rest" && it.startEpochMillis < at(600) }) {
            assertTrue(work.none { it <= rest.startEpochMillis && rest.startEpochMillis < it + hour - 1000 }, "Rest within the hour after Work")
        }
    }

    @Test
    fun an_or_of_two_tasks_is_met_by_either_and_by_nobody_else() {
        for ((a, b) in listOf("Read" to "Rest", "Work" to "Rest")) {
            val s = account().ruled("- \"gym\" → \"$a\" on [l + 1h, l + 2h] or \"$b\" on [l + 1h, l + 2h]").planned()
            val left = if (a == "Work") s.minutesOf("Read", 180, 240) + s.minutesOf("Write", 180, 240) else s.minutesOf(a, 180, 240)
            assertTrue(left > 59.9 || s.minutesOf(b, 180, 240) > 59.9, "$a or $b all along")
        }
        val quiet = account().period("quiet", 180, 240).ruled("- \"quiet\" → \"Read\" or \"Rest\"").planned()
        assertAllAlong(0.0, quiet.minutesOf("Write", 180, 240), "Write where Read or Rest is to be")
        assertAllAlong(60.0, quiet.minutesOf("Read", 180, 240) + quiet.minutesOf("Rest", 180, 240), "Read or Rest")
    }

    @Test
    fun a_reserved_parent_is_only_where_a_rule_puts_it() {
        val s = account().ruled("- reserved: \"Work\"\n- \"gym\" → \"Work\" on [l + 1h, l + 2h]").planned()
        fun work(from: Int, to: Int) = s.minutesOf("Read", from, to) + s.minutesOf("Write", from, to)
        assertAllAlong(60.0, work(180, 240), "Work where its rule puts it")
        assertAllAlong(0.0, work(0, 180) + work(240, 600), "Work elsewhere")
    }

    // --- what the user placed, and the rules

    @Test
    fun a_rule_gives_way_to_the_users_block_and_holds_around_it() {
        val rule = "- \"gym\" → \"Read\" on [l + 1h, l + 2h]"
        val other = account().ruled(rule).block("Rest", 195, 225).planned()
        assertAllAlong(30.0, other.minutesOf("Rest", 195, 225), "the user's block")
        assertAllAlong(15.0, other.minutesOf("Read", 225, 240), "Read after it")
        val same = account().ruled(rule).block("Read", 195, 225).planned()
        assertAllAlong(60.0, same.minutesOf("Read", 180, 240), "Read all along")
    }

    @Test
    fun what_the_user_removed_stays_away_from_a_rule() {
        val placed = account().ruled("- \"gym\" → \"Read\" on [l + 1h, l + 2h]").block("Read", 195, 225)
        val s = placed.on(SchedulerIntent.RemoveTaskPanel(placed.panels.first { it.taskId == placed.id("Read") }.id)).planned()
        assertAllAlong(0.0, s.minutesOf("Read", 195, 225), "Read where the user removed it")
    }

    @Test
    fun a_task_follows_another() {
        val s = account().ruled("- \"Read\" → \"Write\" on [r, r + 30min]").planned()
        val reads = EyesRulesOracle.merge(s.panels.filter { it.taskId != null && it.title == "Read" && it.startEpochMillis < at(480) }.map { EyesRulesOracle.Span(it.startEpochMillis, it.endEpochMillis) })
        assertTrue(reads.isNotEmpty(), "Read is planned")
        // (a break is a pause in a run, and in what is asked after it)
        val breaks = s.panels.filter { it.screenBreak }.map { EyesRulesOracle.Span(it.startEpochMillis, it.endEpochMillis) }
        val writes = s.panels.filter { it.taskId != null && it.title == "Write" }.map { EyesRulesOracle.Span(it.startEpochMillis, it.endEpochMillis) }
        for (r in reads) {
            if (breaks.any { it.start - 1000 <= r.end && r.end <= it.end + 1000 }) continue
            val left = EyesRulesOracle.minus(listOf(EyesRulesOracle.Span(r.end, r.end + 30 * min)), writes + breaks)
            assertTrue(left.sumOf { it.length } < 1000, "Write for 30 min after Read ended ${(r.end - now) / min}: $left")
        }
    }

    @Test
    fun what_was_lived_is_read() {
        val lived = account().let { s -> s.copy(tasks = s.tasks + (s.id("Read") to s.tasks.getValue(s.id("Read")).let { t -> t.copy(record = t.record + TaskTimeRange(at(-50), at(-10))) })) }
        val s = lived.ruled("- \"Read\" → no \"Write\" on [r, r + 2h]").planned()
        assertAllAlong(0.0, s.minutesOf("Write", 0, 110), "Write in the two hours after a Read that ended 10 min ago")
    }

    @Test
    fun a_period_no_task_may_be_in() {
        val s = account().on(SchedulerIntent.SetTaskResilience(account().id("Read"), "quiet", 1.0)).period("quiet", 180, 300)
        assertAllAlong(120.0, s.planned().minutesOf("Read", 180, 300) + s.planned().breaksIn(180, 300).sumOf { (it.endEpochMillis - it.startEpochMillis) / min.toDouble() }, "without the rule, Read alone may be there")
        assertAllAlong(0.0, s.ruled("- \"Read\" → no \"quiet\"").planned().minutesOf("Read", 180, 300), "Read in the quiet its rule refuses")
    }

    @Test
    fun one_rule_that_is_met_leaves_the_others_on() {
        val s = account().ruled("- \"gym\" → \"Read\" on [l + 1h, l + 2h]\n- \"Rest\" → \"Write\"").planned()
        assertAllAlong(60.0, s.minutesOf("Read", 180, 240), "Read")
        assertAllAlong(0.0, s.minutesOf("Rest", 0, 600), "Rest, which asks for a sibling's child it cannot be with")
    }

    // --- the breaks and the hour before bed

    @Test
    fun a_rule_keeps_the_breaks_out_as_a_block_placed_by_hand_does() {
        for ((from, to) in listOf(180 to 240, 180 to 200, 240 to 300)) {
            val byRule = account().ruled("- \"gym\" → \"Read\" on [l + ${from - 120}min, l + ${to - 120}min]").planned()
            val byHand = account().block("Read", from, to).planned()
            for (kind in PeriodKinds.BREAK_KINDS) {
                fun ahead(s: SchedulerState) = s.breakTimes(kind).filter { it.first < at(to) }
                assertEquals(ahead(byHand), ahead(byRule), "$kind up to the end of $from..$to")
            }
            assertEquals(emptyList(), byRule.breaksIn(from, to).filter { minOf(it.endEpochMillis, at(to)) - maxOf(it.startEpochMillis, at(from)) > 1000 }.map { it.title })
        }
    }

    @Test
    fun a_rule_refuses_the_breaks() {
        val s = account().ruled("- \"gym\" → no \"20s break\"\n- \"gym\" → no \"5min break\"\n- \"gym\" → no \"15min break\"").planned()
        assertEquals(emptyList(), s.breaksIn(121, 179).map { it.title })
        assertTrue(account().planned().breaksIn(121, 179).isNotEmpty(), "without the rule there are some")
    }

    @Test
    fun the_hour_before_bed_gives_way_to_a_rule() {
        val late = account().period("gym", 13 * 60 + 5, 13 * 60 + 35) // 22:05 – 22:35, the night at 22:50
        fun bed(s: SchedulerState) = SchedulerDomain.beforeBedPanels(s, now, now + day, TimeZone.UTC).filter { it.startEpochMillis < now + 15 * hour }.map { (it.startEpochMillis - now) / min to (it.endEpochMillis - now) / min }
        assertEquals(listOf(770L to 830L), bed(late))
        assertEquals(listOf(770L to 785L, 815L to 830L), bed(late.ruled("- \"gym\" → \"Read\"")))
        assertEquals(listOf(770L to 785L, 815L to 830L), bed(late.ruled("- \"gym\" → no \"relaxing without screen\"")))
        assertEquals(emptyList(), bed(late.ruled("- \"sleep\" → no \"1h before bed\" on [l - 1h, l]")))
    }

    @Test
    fun a_rule_places_a_period_as_the_user_would() {
        val byRule = account().ruled("- \"gym\" → \"no screen\" on [l + 1h, l + 2h]").planned()
        assertAllAlong(60.0, covered(byRule.panels.filter { it.isRestrictivePeriod && (it.restrictiveKind == PeriodKinds.NO_SCREEN || it.screenBreak) }, 180, 240), "no screen, or a break in it")
        for (title in listOf("Read", "Write", "Rest")) assertAllAlong(0.0, byRule.minutesOf(title, 180, 240), "$title off the screen")
    }

    @Test
    fun a_task_that_is_off_the_screen_by_a_rule_is_planned_and_rests_the_eyes() {
        val s = account().ruled("- \"Read\" → \"no screen\"").planned()
        assertTrue(s.minutesOf("Read", 0, 600) > 60, "Read is still planned")
        assertAllAlong(s.minutesOf("Read", 0, 600), covered(s.panels.filter { it.taskId != null && it.title == "Read" }, 0, 600), "Read")
        val runs = s.panels.filter { it.taskId != null && it.title == "Read" && it.startEpochMillis < at(600) }
        for (r in runs) {
            val from = ((r.startEpochMillis - now) / min).toInt() + 1
            val to = ((r.endEpochMillis - now) / min).toInt() - 1
            if (to > from) assertTrue(covered(s.panels.filter { it.isRestrictivePeriod && (it.restrictiveKind == PeriodKinds.NO_SCREEN || it.screenBreak) }, from, to) > to - from - 0.1, "no screen with Read at $from..$to")
        }
    }

    // --- what cannot be is refused, with the reason (`scheduler requirements.md`: a set of rules that is impossible to satisfy is refused)

    @Test
    fun a_rule_that_could_never_hold_is_refused_with_its_reason() {
        val s = account()
        for (rule in listOf(
            "- \"5min break\" → \"Read\"", "- \"15min break\" → \"Read\"", "- \"20s break\" → \"Read\"", "- \"no screen\" → \"Read\"", "- \"5min break\" → \"Read\" on [l, r]",
            "- \"5min break\" → no \"5min break\"", "- \"5min break\" → no \"no screen\"", "- \"sleep\" → \"Read\"",
        )) {
            val refused = s.on(SchedulerIntent.SetUserRules(rule))
            val told = assertNotNull(refused.categoryRuleError, "$rule is accepted")
            assertTrue("could be nowhere" in told, told)
            assertEquals("", refused.userRules, "a refused rule is not kept")
        }
        // (*"task T → no "relaxing without screen""* is a default of the task, which a rule of the user's wins over)
        assertEquals(null, s.on(SchedulerIntent.SetUserRules("- \"1h before bed\" → \"Read\"")).categoryRuleError)
        assertTrue("needs the eyes" in s.on(SchedulerIntent.SetUserRules("- \"5min break\" → \"Read\"")).categoryRuleError!!)
    }

    @Test
    fun a_task_that_needs_no_screen_may_be_asked_for_in_a_break_or_before_bed_and_none_in_a_night() {
        val s = account().offScreen("Rest")
        for (rule in listOf("- \"5min break\" → \"Rest\"", "- \"15min break\" → \"Rest\"", "- \"1h before bed\" → \"Rest\"", "- \"5min break\" → \"Read\" on [r, r + 30min]", "- \"5min break\" → \"Read\" on [l - 10min, l]")) s.ruled(rule)
        assertNotNull(s.on(SchedulerIntent.SetUserRules("- \"sleep\" → \"Rest\"")).categoryRuleError, "\"sleep\" → no task")
        val p = s.ruled("- \"5min break\" → \"Rest\"").planned()
        val breaks = p.panels.filter { it.screenBreak && it.endEpochMillis < at(600) }
        assertTrue(breaks.isNotEmpty())
        for (b in breaks) ((b.startEpochMillis - now) / min).toInt().let { m -> assertTrue(p.minutesOf("Rest", m, m + 5) > 4.0, "Rest in the break at $m") }
    }

    @Test
    fun quotes_and_words_are_read_as_the_user_writes_them() {
        val curly = account().ruled("- “gym” → no “Work” on [l + 1h, l + 2h]").planned()
        assertAllAlong(0.0, curly.minutesOf("Read", 180, 240) + curly.minutesOf("Write", 180, 240), "Work, refused in curly quotes")
        account().ruled("- \"gym\" → (\"Read\" or \"Rest\") on [l + 1h, l + 2h]")
        account().ruled("- \"gym\" → \"exhausting the eyes\" on [l + 1h, l + 2h]")
        account().ruled("- \"sleep\" → no \"1h before bed\" [-1h, 0] at l")
    }
}
