package org.example.project.spec

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.LineMode
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.UserRules
import org.example.project.scheduler.domain.UserGoals as G
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * The user gives rules in the formal syntax (`docs/scheduler/scheduler requirements.md` R25–R49; user 2026-12-07:
 * *"Any rule in syntax"*), and the plan obeys them (`UserRules`). C32: they run on the formal engine, the default rules
 * on the hand-written one.
 */
class UserRulesTest {
    private val day = 86_400_000L
    private val h = 3_600_000L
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

    /** One task, "Work", and a kind of period of the user's, "gym", drawn on [now + 2 h, now + 3 h]. */
    private fun account(): SchedulerState {
        var state = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        state = SchedulerReducer.reduce(state, SchedulerIntent.SetCellTitle(state.lists[state.rootListId]!!.cellIds[0], "Work"))
        state = SchedulerReducer.reduce(state, SchedulerIntent.AddPeriodKind("gym"))
        return SchedulerReducer.reduce(state, SchedulerIntent.AddRestrictivePeriod("gym", now + 2 * h, now + 3 * h))
    }

    private fun workIn(state: SchedulerState, from: Long, until: Long) =
        state.panels.filter { p -> state.tasks[p.taskId]?.title == "Work" && p.endEpochMillis > from && p.startEpochMillis < until }

    @Test
    fun a_rule_placing_a_period_plans_as_that_period_drawn() {
        val rules = "- \"gym\" → \"no screen\" on [l + 1h, l + 2h]"
        val state = SchedulerReducer.reduce(account(), SchedulerIntent.SetUserRules(rules))
        assertNull(state.categoryRuleError)
        assertEquals(rules + "\n", state.userRules)
        // What the rule requires: "no screen" the hour after the gym.
        val out = UserRules.outputs(state, listOf(UserRules.Item("gym", now + 2 * h, now + 3 * h, true)), now, now + day, DynamicPeriods.MODE_AT_SCREEN)
        assertEquals(
            listOf(Triple(org.example.project.scheduler.domain.PeriodKinds.NO_SCREEN, now + 3 * h, now + 4 * h)),
            out.periods.map { Triple(it.kind, it.startMillis, it.endMillis) },
        )
        // The plan reads it as the same period drawn there (a line at a screen gives "no screen" ahead of it up as it
        // gives up a drawn one: `SchedulerDomain.retractedAtLineSpans`).
        val drawn =
            SchedulerReducer.reduce(
                account(),
                SchedulerIntent.AddRestrictivePeriod(org.example.project.scheduler.domain.PeriodKinds.NO_SCREEN, now + 3 * h, now + 4 * h),
            )
        fun work(s: SchedulerState) = workIn(s, now, now + day).map { it.startEpochMillis to it.endEpochMillis }
        assertEquals(work(planned(drawn)), work(planned(state)))
    }

    /**
     * R44: *"'reserved: E' means the generated script places E only where the right side of a rule requires it"*. A task
     * of the user's reserved to the one rule that places it: the plan lays it there and nowhere else.
     */
    @Test
    fun a_reserved_task_is_placed_only_where_a_rule_requires_it() {
        val state = SchedulerReducer.reduce(account(), SchedulerIntent.SetUserRules("- reserved: \"Work\"\n- \"gym\" → \"Work\" on [l + 1h, l + 2h]"))
        assertNull(state.categoryRuleError)
        val with = planned(state)
        val outside = workIn(with, now, now + day).filter { it.startEpochMillis < now + 3 * h || it.endEpochMillis > now + 4 * h }
        assertEquals(emptyList(), outside.map { "${(it.startEpochMillis - now) / 60_000}..${(it.endEpochMillis - now) / 60_000} min" })
        assertTrue(workIn(with, now + 3 * h, now + 4 * h).isNotEmpty(), "the rule's Work is placed")
    }

    /** R44's second half: *"a requirement that comes back to that E itself through the rules is not a reason"*. */
    @Test
    fun a_reserved_task_is_no_reason_for_itself() {
        val state = SchedulerReducer.reduce(account(), SchedulerIntent.SetUserRules("- reserved: \"Work\"\n- \"Work\" → \"Work\" on [r, r + 1h]"))
        assertNull(state.categoryRuleError)
        assertEquals(emptyList(), workIn(planned(state), now, now + day).map { "${(it.startEpochMillis - now) / 60_000} min" })
    }

    @Test
    fun a_rule_refusing_a_task_keeps_that_task_out() {
        val state = SchedulerReducer.reduce(account(), SchedulerIntent.SetUserRules("- \"gym\" → no \"Work\" on [l + 1h, l + 2h]"))
        assertNull(state.categoryRuleError)
        val with = planned(state)
        assertEquals(emptyList(), workIn(with, now + 3 * h + 1, now + 4 * h - 1).map { "${it.startEpochMillis - now}..${it.endEpochMillis - now}" })
    }

    @Test
    fun a_set_the_app_cannot_take_is_refused_with_a_notice_and_the_rules_stay() {
        val base = SchedulerReducer.reduce(account(), SchedulerIntent.SetUserRules("- \"gym\" → no \"Work\""))
        for (bad in listOf(
            "- \"gym\" → → \"Work\"", // does not parse
            "- \"gym\" → \"Swimming\"", // names an element the app cannot place
            "- \"Work\" → \"gym\" 20%", // a period at a percentage the app's line cannot hold
            "- \"X\" → no \"gym\"\n- no \"X\" → no \"gym\"\n- no \"gym\" → \"Work\"\n- no \"gym\" → no \"Work\"", // R71: no line satisfies it
        )) {
            val after = SchedulerReducer.reduce(base, SchedulerIntent.SetUserRules(bad))
            assertNotNull(after.categoryRuleError, "not refused: $bad")
            assertEquals(base.userRules, after.userRules, "a refused set was stored: $bad")
            // docs/general/window_row.md § user edit errors: through the one funnel, the set shown as typed.
            assertEquals(bad.trim() + "\n", after.editRefusal?.shown?.userRules, "the refusal does not show the set: $bad")
        }
    }

    @Test
    fun a_rule_placing_a_task_at_a_percentage_lays_a_block_of_it_at_that_percentage() {
        val state = SchedulerReducer.reduce(account(), SchedulerIntent.SetUserRules("- \"gym\" → \"Work\" 20%"))
        assertNull(state.categoryRuleError)
        val laid = workIn(planned(state), now + 2 * h, now + 3 * h)
        assertEquals(listOf(Triple(now + 2 * h, now + 3 * h, 0.2)), laid.map { Triple(it.startEpochMillis, it.endEpochMillis, it.presence) })
    }

    /** A mode of the user's docs is named in a rule as they name it: "rest". */
    @Test
    fun a_mode_rule_names_the_mode_rest() {
        val rules = "- mode \"rest\" → \"gym\""
        val state = SchedulerReducer.reduce(account(), SchedulerIntent.SetUserRules(rules))
        assertNull(state.categoryRuleError)
        fun placed(mode: Int) = UserRules.outputs(state, emptyList(), now, now + day, mode).periods.map { Triple(it.kind, it.startMillis, it.endMillis) }
        // Wherever the chip comes as long as the mode lasts.
        assertEquals(listOf(Triple("gym", now, now + day)), placed(DynamicPeriods.MODE_AWAY))
        assertEquals(emptyList(), placed(DynamicPeriods.MODE_AT_SCREEN))
        assertEquals(emptyList(), placed(DynamicPeriods.MODE_ON_BREAK))
        for (other in listOf("\"asleep\"", "3")) {
            val why = UserRules.check(state, "- mode $other → \"gym\"")
            assertTrue(why != null && other.trim('"') in why && "\"rest\"" in why && LineMode.entries.all { "\"${it.title}\"" in why }, "$why")
        }
        // The rules that name no mode hold with it: the hour after the gym begins is counted from where the mode did.
        val both = SchedulerReducer.reduce(state, SchedulerIntent.SetUserRules("$rules\n- \"gym\" → \"no screen\" on [l, l + 1h]\n- mode 1 and \"gym\" → no \"Work\""))
        assertNull(both.categoryRuleError)
        fun screens(mode: Int, line: List<UserRules.Item>) =
            UserRules.outputs(both, line, now, now + day, mode).periods.filter { it.kind == org.example.project.scheduler.domain.PeriodKinds.NO_SCREEN }.map { it.startMillis to it.endMillis }
        assertEquals(listOf(now to now + h), screens(DynamicPeriods.MODE_AWAY, emptyList()))
        assertEquals(listOf(now to now + h / 2), screens(DynamicPeriods.MODE_AWAY, listOf(UserRules.Item("gym", now - h / 2, now, false))))
        // A set no line satisfies in one of its modes is refused, with that mode.
        val why = UserRules.check(state, "- mode \"rest\" → \"gym\"\n- \"gym\" → no \"gym\" on [l + 1h, l + 2h]")
        assertTrue(why != null && "in mode \"rest\"" in why, "$why")
    }

    /** `default constraints and optimization goals.md`'s modes, which the user switches: each is named in a rule as the document names it. */
    @Test
    fun a_mode_rule_names_the_modes_the_user_switches() {
        fun on(state: SchedulerState, mode: LineMode, on: Boolean, at: Long): SchedulerState {
            val before = SchedulerReducer.clock
            SchedulerReducer.clock = object : org.example.project.time.AppClock {
                override fun nowMillis(): Long = at
            }
            return try {
                SchedulerReducer.reduce(state, SchedulerIntent.SetLineMode(mode, on))
            } finally {
                SchedulerReducer.clock = before
            }
        }
        for (mode in LineMode.entries) {
            val written = SchedulerReducer.reduce(account(), SchedulerIntent.SetUserRules("- mode \"${mode.title}\" → \"gym\""))
            assertNull(written.categoryRuleError, mode.title)
            fun placed(state: SchedulerState) =
                UserRules.outputs(state, emptyList(), now, now + day, DynamicPeriods.MODE_AT_SCREEN).periods.map { Triple(it.kind, it.startMillis, it.endMillis) }
            val switchedOn = if (mode.onByDefault) written else on(written, mode, true, now - h)
            assertEquals(listOf(Triple("gym", now, now + day)), placed(switchedOn), mode.title)
            assertEquals(emptyList(), placed(on(switchedOn, mode, false, now - h / 2)), mode.title)
        }
        // Two of them at once, and with what the devices say.
        val rules = "- mode \"reading a book\" → \"gym\"\n- mode \"inactivity\" and \"gym\" → no \"Work\"\n- mode \"rest\" → \"no screen\""
        val state = SchedulerReducer.reduce(account(), SchedulerIntent.SetUserRules(rules))
        assertNull(state.categoryRuleError)
        val work = state.titleToTaskIds.getValue("Work").first()
        // The kinds of period there, and "no Work" where the task may not be.
        fun kinds(s: SchedulerState, mode: Int): Set<String> =
            UserRules.outputs(s, emptyList(), now, now + day, mode).periods.mapTo(HashSet()) { if (it.kind == PeriodKinds.noTaskKind(work) || work in it.without) "no Work" else it.kind }
        val both = on(on(state, LineMode.ReadingABook, true, now - 2 * h), LineMode.Inactivity, true, now - h)
        assertEquals(setOf("gym", "no Work"), kinds(both, DynamicPeriods.MODE_AT_SCREEN))
        assertEquals(setOf("gym", "no Work", PeriodKinds.NO_SCREEN), kinds(both, DynamicPeriods.MODE_AWAY))
        assertEquals(setOf("gym"), kinds(on(both, LineMode.Inactivity, false, now), DynamicPeriods.MODE_AT_SCREEN))
        // Where two of them cannot both be, the one switched on last is.
        val against = SchedulerReducer.reduce(account(), SchedulerIntent.SetUserRules("- mode \"reading a book\" → \"gym\"\n- mode \"inactivity\" → no \"gym\""))
        assertNull(against.categoryRuleError)
        assertEquals(setOf("gym"), kinds(on(on(against, LineMode.Inactivity, true, now - 2 * h), LineMode.ReadingABook, true, now - h), DynamicPeriods.MODE_AT_SCREEN) - PeriodKinds.noPeriodKind("gym"))
        assertTrue("gym" !in kinds(on(on(against, LineMode.ReadingABook, true, now - 2 * h), LineMode.Inactivity, true, now - h), DynamicPeriods.MODE_AT_SCREEN))
        // Which of the devices is unlocked is no rule's to read: said so, not ignored.
        for (device in listOf("computer", "phone")) {
            val why = UserRules.check(account(), "- \"$device\" → no \"Work\"")
            assertTrue(why != null && "\"$device\"" in why, "$why")
        }
    }

    /** `scheduler requirements.md`: a refused set of rules has *"an error message explaining the user where it goes wrong"*. */
    @Test
    fun a_refusal_says_which_rule_goes_wrong() {
        val fine = "- \"gym\" → no \"Work\" on [l + 1h, l + 2h]"
        for ((bad, reason) in listOf(
            "- \"gym\" → → \"Work\"" to "'→'",
            "- \"gym\" \"Work\"" to "arrow",
            "- \"gym\" → \"Work\" on [x, l + 1h]" to "x is not defined",
            "- \"gym\" → \"Swimming\"" to "\"Swimming\"",
            "- \"Work\" → \"gym\" 20%" to "100 %",
            "- mode \"asleep\" → no \"Work\"" to "\"rest\"",
            "- \"gym\" → \"Work\" and p(\"Work\") = 200%" to "no percentages",
            "- \"gym\" → p_Work = 1" to "p(\"A\")",
            "- \"gym\" → no p(\"Work\") = 1" to "'no'",
            "- \"gym\" → (\"Work\" where it is possible) or \"no screen\"" to "'or'",
            "- \"eye rest and moving\" → \"Work\"" to "needs the eyes",
            "- \"gym\" and \"Work\" allowed → no \"Work\"" to "\"allowed\"",
        )) {
            val why = assertNotNull(UserRules.check(account(), "$fine\n$bad"), "not refused: $bad")
            assertTrue(bad in why && reason in why, "$bad: $why")
            assertTrue(fine !in why, "the rule nothing is wrong with is told: $why")
        }
        // No line is found that satisfies them: the ones at fault, and no other.
        val torn = listOf("- no \"gym\" → \"Work\"", "- no \"gym\" → no \"Work\"")
        val why = assertNotNull(UserRules.check(account(), (listOf(fine) + torn).joinToString("\n")))
        assertTrue(torn.all { it in why } && fine !in why, why)
        val alone = assertNotNull(UserRules.check(account(), "$fine\n- no \"X\" → \"gym\" and no \"gym\""))
        assertTrue("this rule" in alone && fine !in alone, alone)
    }

    /** *"where it is possible, with a bigger priority than optimization goals"*: Work is all the goals would put there. */
    @Test
    fun where_it_is_possible_comes_before_what_the_goals_propose() {
        var state = SchedulerReducer.reduce(account(), SchedulerIntent.AddPeriodKind("stretch"))
        state = SchedulerReducer.reduce(state, SchedulerIntent.SetUserRules("- \"gym\" → \"stretch\" on [l + 1h, l + 3h] where it is possible\n- \"Work\" → no \"stretch\""))
        assertNull(state.categoryRuleError)
        val plan = planned(state)
        assertEquals(emptyList(), workIn(plan, now + 3 * h + 1, now + 5 * h - 1).map { "${it.startEpochMillis - now}..${it.endEpochMillis - now}" })
        assertTrue(workIn(plan, now, now + 2 * h).isNotEmpty())
    }

    /** The words the default rules alone are written with are refused by their name, not read in a rule that would not hold. */
    @Test
    fun the_words_of_the_default_rules_are_refused() {
        for ((word, rule) in listOf("allowed" to "- \"gym\" and \"Work\" allowed → no \"Read\"", "ignoring" to "- \"gym\" ignoring \"Work\" → no \"Read\"", "in turn" to "- in turn:\n  - no \"gym\" at p → \"gym\" at p")) {
            val why = UserRules.check(account(), rule)
            assertTrue(why != null && "\"$word\"" in why, "$why")
        }
        assertNull(UserRules.check(account(), "- \"gym\" → no \"Work\" // the only one allowed"))
    }

    @Test
    fun the_rules_are_an_undoable_setting_saved_and_loaded() {
        val state = SchedulerReducer.reduce(account(), SchedulerIntent.SetUserRules("- \"gym\" → no \"Work\""))
        val loaded = SchedulerStateCodec.decode(SchedulerStateCodec.encode(state))!!
        assertEquals(state.userRules, loaded.userRules)
        val undone = SchedulerReducer.reduce(state, SchedulerIntent.Undo)
        assertEquals("", undone.userRules)
        // A payload written before the rules existed loads with none.
        val old = SchedulerStateCodec.encode(account())
        assertTrue("userRules" !in old || "\"userRules\":\"\"" in old)
        assertEquals("", SchedulerStateCodec.decode(old.replace(",\"userRules\":\"\"", ""))!!.userRules)
    }

    /**
     * User 2026-12-09: *"a set of tasks must appear at least 15h in a specific time interval"* (`docs/user-rules.md`,
     * `TimeTotals`). Work and Read beside it: the plan gives Read the total the rule asks over the next day, which it
     * does not without the rule.
     */
    @Test
    fun a_total_of_time_is_what_the_plan_gives() {
        var base = account()
        val root = base.lists[base.rootListId]!!
        val empty = root.cellIds.first { base.cells[it]?.taskId == null }
        base = SchedulerReducer.reduce(base, SchedulerIntent.SetCellTitle(empty, "Read"))
        assertTrue(base.titleToTaskIds["Read"].orEmpty().isNotEmpty(), "Read is made")
        fun readIn(s: SchedulerState, from: Long, until: Long) =
            s.panels.filter { p -> s.tasks[p.taskId]?.title == "Read" && p.endEpochMillis > from && p.startEpochMillis < until }
                .sumOf { minOf(it.endEpochMillis, until) - maxOf(it.startEpochMillis, from) }
        val until = now + 12 * h
        val line = org.example.project.scheduler.domain.TimeTotals.lineOf(8 * h, listOf("Read"), now, until, TimeZone.UTC)
        val zone = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        val ruled = try {
            SchedulerReducer.reduce(base, SchedulerIntent.SetUserRules(line))
        } finally {
            java.util.TimeZone.setDefault(zone)
        }
        assertNull(ruled.categoryRuleError)
        val without = readIn(planned(base), now, until)
        val with = readIn(planned(ruled), now, until)
        assertTrue(without < 8 * h, "the test means something: Read had ${without / 60_000} min without the rule")
        assertTrue(with >= 8 * h, "Read has ${with / 60_000} min of the 480 the rule asks")
        // The search keeps it, nothing laid beside it: what the plan gives on its own counts, so no more than asked.
        assertTrue(with <= 9 * h, "Read has ${with / 60_000} min: more than the 480 asked and a run's rounding")
    }

    @Test
    fun the_spec_names_of_the_screen_elements_are_the_apps_kinds() {
        val state = account()
        assertEquals(org.example.project.scheduler.domain.PeriodKinds.BREAK_5MIN, UserRules.kindOfElement(state, "5min break"))
        assertEquals(org.example.project.scheduler.domain.PeriodKinds.BEFORE_BED, UserRules.kindOfElement(state, "1h before bed"))
        assertEquals("gym", UserRules.kindOfElement(state, "gym"))
        assertNull(UserRules.kindOfElement(state, "Swimming"))
    }

    /** User 2026-12-09: the user's goals are the score's. A goal against Read, put before the percentages, gives it less. */
    @Test
    fun a_goal_of_the_users_is_what_the_plan_minimizes() {
        var base = account()
        val root = base.lists[base.rootListId]!!
        val empty = root.cellIds.first { base.cells[it]?.taskId == null }
        base = SchedulerReducer.reduce(base, SchedulerIntent.SetCellTitle(empty, "Read"))
        fun readIn(s: SchedulerState) =
            s.panels.filter { p -> s.tasks[p.taskId]?.title == "Read" && p.endEpochMillis > now && p.startEpochMillis < now + 24 * h }
                .sumOf { minOf(it.endEpochMillis, now + 24 * h) - maxOf(it.startEpochMillis, now) }
        val against = SchedulerReducer.reduce(base, SchedulerIntent.SetUserRules("goals: minimize \"Read\" ≫ (PresenceRatios, MinimumTimes)"))
        assertNull(against.categoryRuleError)
        val toward = SchedulerReducer.reduce(base, SchedulerIntent.SetUserRules("goals: minimize no \"Read\" ≫ (PresenceRatios, MinimumTimes)"))
        assertNull(toward.categoryRuleError)
        val neutral = readIn(planned(base))
        val less = readIn(planned(against))
        val more = readIn(planned(toward))
        assertTrue(neutral > 0, "the test means something: Read is planned without a goal")
        assertTrue(less < neutral, "minimize Read: ${less / 60_000} min, ${neutral / 60_000} without the goal")
        assertTrue(more > neutral, "minimize no Read: ${more / 60_000} min, ${neutral / 60_000} without the goal")
    }

    @Test
    fun goals_are_refused_where_they_do_not_read() {
        val state = account()
        assertNotNull(UserRules.check(state, "goals: minimize \"Nope\" ≫ (PresenceRatios, MinimumTimes)"))
        assertNotNull(UserRules.check(state, "goals: (PresenceRatios, MinimumTimes"))
        assertNotNull(UserRules.check(state, "goals: PresenceRatios"))
        assertNotNull(UserRules.check(state, "goals: PresenceRatios ≫ minimize \"inactivity\" ≫ MinimumTimes"))
        assertNull(UserRules.check(state, "goals: minimize \"inactivity\" ≫ PresenceRatios ≫ MinimumTimes"))
        assertNull(UserRules.check(state, "goals: minimize periods with no \"task\" ≫ PresenceRatios ≫ MinimumTimes"))
    }

    /** What the goal form writes: one goals line, kept valid as goals are added and taken back. */
    @Test
    fun the_goal_form_writes_one_goals_line() {

        val first = G.lineWith(G.Goals(), listOf("Read"), maximize = false, tier = G.Tier.Before)
        assertEquals("goals: minimize \"Read\" ≫ (PresenceRatios, MinimumTimes)", first)
        val second = G.lineWith(G.parse(first), listOf("Gym", "Swim"), maximize = true, tier = G.Tier.With)
        assertEquals("goals: minimize \"Read\" ≫ (PresenceRatios, MinimumTimes, minimize no \"Gym\" or \"Swim\")", second)
        val third = G.lineWith(G.parse(second), listOf("TV"), maximize = false, tier = G.Tier.After)
        val goals = G.parse(third).goals
        assertEquals(listOf(1, 0, -1), goals.map { it.tier })
        assertEquals(listOf(false, true, false), goals.map { it.maximize })
        val withoutGym = G.lineWithout(G.parse(third), goals[1])!!
        assertEquals("goals: minimize \"Read\" ≫ (PresenceRatios, MinimumTimes) ≫ minimize \"TV\"", withoutGym)
        val back = G.lineWithout(G.parse(G.lineWithout(G.parse(withoutGym), G.parse(withoutGym).goals[1])!!), G.parse("goals: minimize \"Read\" ≫ (PresenceRatios, MinimumTimes)").goals[0])
        assertNull(back, "only the default order left: no goals line")
        assertEquals(1, G.parse("goals: MinimumTimes ≫ PresenceRatios").minimumTier)
    }

    /**
     * R96: *"If a result cannot be computed in reasonable time, the edit is refused and a pop-up tells the user that
     * something is wrong with the rules."* The work an edit's result may take is forced to nothing: the edit is refused
     * (the line as it was, the notice raised); with the real budget the same edit is taken; an account with no rules of
     * its own never pays the check.
     */
    @Test
    fun an_edit_whose_result_the_rules_cannot_compute_in_time_is_refused_with_a_notice() {
        val clock = SchedulerReducer.clock
        val budget = SchedulerReducer.editRulesWork
        SchedulerReducer.clock = object : org.example.project.time.AppClock { override fun nowMillis() = now }
        try {
            val ruled = SchedulerReducer.reduce(account(), SchedulerIntent.SetUserRules("- \"gym\" → \"no screen\" on [l + 1h, l + 2h]"))
            assertNull(ruled.categoryRuleError)
            val edit = SchedulerIntent.AddRestrictivePeriod("gym", now + 5 * h, now + 6 * h)

            SchedulerReducer.editRulesWork = 5L
            val refused = SchedulerReducer.reduce(ruled, edit)
            val told = assertNotNull(refused.categoryRuleError)
            assertTrue(told.startsWith(SchedulerReducer.EDIT_TOO_SLOW_MESSAGE), told)
            assertTrue("\n- \"gym\" → \"no screen\" on [l + 1h, l + 2h]" in told, "the notice does not say which rule: $told")
            assertEquals(ruled.panels, refused.panels, "a refused edit changed the line")
            assertEquals(ruled.histories, refused.histories, "a refused edit left a history unit")
            assertTrue(refused.editRefusal!!.shown!!.panels.size > ruled.panels.size, "the refusal shows the edit as made")

            // Without rules of its own the account takes it, whatever the budget.
            val plain = SchedulerReducer.reduce(account(), edit)
            assertNull(plain.categoryRuleError)
            assertTrue(plain.panels.size > account().panels.size)

            SchedulerReducer.editRulesWork = budget
            val taken = SchedulerReducer.reduce(ruled, edit)
            assertNull(taken.categoryRuleError)
            assertTrue(taken.panels.size > ruled.panels.size, "the edit was not taken with the real budget")
        } finally {
            SchedulerReducer.clock = clock
            SchedulerReducer.editRulesWork = budget
        }
    }

    /** *""eye-strain" ↔ "high eye-strain" or "light eye-strain""*, and what a rule cannot name (2026-12-30). */
    @Test
    fun a_rule_may_name_eye_strain_and_not_the_squeeze_blinks() {
        fun with(rules: String) = SchedulerReducer.reduce(account(), SchedulerIntent.SetUserRules(rules))
        assertNull(with("- \"gym\" → no \"eye-strain\" on [l, l + 1h]").categoryRuleError)
        val refused = with("- \"gym\" → \"15 squeeze-blinks\" on [l, l + 1h]").categoryRuleError
        assertTrue(refused != null && "over the day" in refused, "$refused")
    }

    /**
     * *"The project defines what "reasonable" is."* What the rules cost is a count: the same whenever it is
     * asked, and an answer kept from before is refused under the limit that refuses it computed.
     */
    @Test
    fun whether_the_rules_answer_in_reasonable_time_does_not_depend_on_what_was_asked_before() {
        val ruled = SchedulerReducer.reduce(account(), SchedulerIntent.SetUserRules("- \"gym\" → \"no screen\" on [l + 1h, l + 2h]"))
        assertNull(ruled.categoryRuleError)
        fun within(limit: Long, at: Long = now) =
            UserRules.computesWithin(ruled, listOf(UserRules.Item("gym", at + 5 * h, at + 6 * h, usersEdit = true)), at, at + 24 * h, DynamicPeriods.MODE_AT_SCREEN, limit)
        fun forget() = (1..10).forEach { within(Long.MAX_VALUE, now + it * 1_000L) }
        forget()
        val cost = (0L..100_000L).first { within(it) } // (a refused answer is not kept)
        assertTrue(cost > 1, "nothing was counted")
        assertEquals(listOf(false, true), listOf(within(cost - 1), within(cost)), "the answer kept")
        forget()
        assertEquals(listOf(false, true), listOf(within(cost - 1), within(cost)), "computed again")
    }
}
