package org.example.project

import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.GeneratedScript
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.ScriptInWords
import org.example.project.scheduler.domain.ScriptOfPlan
import org.example.project.scheduler.domain.ScriptWindows
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.ruleline.EditAction
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * `docs/scheduler/scheduler requirements.md`: *"The state of the line can be modified only by the user, the mode rules, the
 * "generated script" …"* and *"The generated script is changed only when the generator finds a new one or the user edits
 * it"* — **the user edits it**: the text they are shown ([ScriptInWords]) is the script in force, what they make of it is
 * done on the line ([SchedulerIntent.EditScript]) as far as the rules allow, and it stays until a generator plans again.
 */
class EditedScriptTest {
    private val HOUR = 3_600_000L
    private val MIN = 60_000L

    /** A Tuesday at 08:00 UTC. */
    private val start = 1_765_267_200_000L
    private var now = start

    private val clock = SchedulerReducer.clock
    private val horizon = SchedulerReducer.scheduleHorizonEndMillis
    private val breaks = SchedulerReducer.frozenScreenBreaks

    @BeforeTest
    fun seams() {
        SchedulerReducer.clock = object : AppClock { override fun nowMillis(): Long = now }
        SchedulerReducer.scheduleHorizonEndMillis = { it + 20 * HOUR }
        SchedulerReducer.frozenScreenBreaks = { anchoredRecord(start) } // the three breaks have just ended
    }

    @AfterTest
    fun restore() {
        SchedulerReducer.clock = clock
        SchedulerReducer.scheduleHorizonEndMillis = horizon
        SchedulerReducer.frozenScreenBreaks = breaks
    }

    private fun account(titles: List<String> = listOf("Read", "Write", "Walk")): SchedulerState {
        var s = SchedulerState.empty().copy(
            screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS,
            sleep = SleepSchedule(sleepDurationMinutes = 8 * 60),
        )
        for ((i, title) in titles.withIndex()) {
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[i], title))
        }
        return s
    }

    private fun planned(state: SchedulerState = account()): SchedulerState = SchedulerReducer.reduce(state, SchedulerIntent.RefreshSchedule(now))

    private fun SchedulerState.task(title: String): TaskId = tasks.values.single { it.title == title }.id

    private fun SchedulerState.text(): String = ScriptInWords.textOf(this, now)

    /** The user makes of the script's text what [change] does. */
    private fun SchedulerState.edited(shown: String = text(), change: (String) -> String): SchedulerState =
        SchedulerReducer.reduce(this, SchedulerIntent.EditScript(shown, change(shown), now))

    private fun SchedulerState.accepted(): SchedulerState = also { assertNull(it.editRefusal, "refused: ${it.editRefusal}") }

    private fun SchedulerState.refusal(): String {
        val refusal = assertNotNull(editRefusal, "the edit was taken:\n${text()}")
        assertEquals("Script not saved", refusal.warning)
        return refusal.why
    }

    private fun at(millis: Long) = ScriptInWords.instantText(millis, now)

    /** Where [title] runs from [from] to [to], in minutes from [start]. */
    private fun SchedulerState.runs(title: String, from: Long, to: Long): List<Pair<Long, Long>> =
        SchedulerDomain.planInForce(this, now).filter { it.taskId == task(title) && it.endMillis > from && it.startMillis < to }
            .map { maxOf(it.startMillis, from) to minOf(it.endMillis, to) }

    private fun SchedulerState.nobodyRuns(from: Long, to: Long) =
        SchedulerDomain.planInForce(this, now).filter { it.endMillis > from + 1000 && it.startMillis < to - 1000 }.let {
            assertEquals(emptyList(), it.map { r -> tasks[r.taskId]?.title to ((r.startMillis - start) / MIN to (r.endMillis - start) / MIN) })
        }

    /** The first line of [text] that puts [title] somewhere, as it is written, and its first stretch. */
    private fun firstPut(text: String, title: String): Pair<String, String> {
        val line = text.lines().first { it.trimStart().startsWith("put \"$title\" on ") }
        return line to Regex("""\([^\]]*\]""").find(line)!!.value
    }

    // ----- the text -----------------------------------------------------------------------------------

    @Test
    fun the_text_says_the_script_in_force_and_reads_back_into_it() {
        val s = planned()
        val text = s.text()
        val read = ScriptInWords.read(text, s, now)
        val waiting = ScriptInWords.linesOf(s.script.waiting, s.script.originMillis).map { it.said }
        assertEquals(waiting, read.takeLast(waiting.size).map { it.said }, text)
        // What it places is the plan ahead of the chip, to the second.
        val put = read.dropLast(waiting.size).map { it.does as ScriptInWords.Does.Edit }
        assertTrue(put.all { it.put })
        val said = put.flatMap { e -> e.ranges.map { Triple(e.kind, it.startEpochMillis, it.endEpochMillis) } }.sortedBy { it.second }
        val held = ScriptOfPlan.placements(s.panels, now)
        assertEquals(held.groupingBy { it.kind }.eachCount(), said.groupingBy { it.first }.eachCount(), text)
        for (p in held) {
            assertTrue(said.any { it.first == p.kind && abs(it.second - p.startMillis) < 1000 && abs(it.third - p.endMillis) < 1000 }, "$p is not in\n$text")
        }
        assertTrue("task:" !in text && "UserAction" !in text, "in the user's words: $text")
        assertSame(s, s.edited { it }, "a text left as it is changes nothing")
        assertSame(s, s.edited { "// mine\n" + it.replace("\n  put", "\nput") + "\n\n" }, "nor do comments and blanks")
    }

    @Test
    fun a_text_says_which_of_two_tasks_of_one_name_and_reads_any_title() {
        val odd = listOf("say \"hi\"; then, // go", "20s break", "a\\b")
        val s = planned(account(odd))
        val text = s.text()
        val kinds = ScriptInWords.read(text, s, now).mapNotNull { (it.does as? ScriptInWords.Does.Edit)?.kind }.toSet()
        assertTrue(odd.all { ScriptOfPlan.kindOfTask(s.task(it).value) in kinds }, text)
        assertSame(s, s.edited { it })
    }

    @Test
    fun before_any_generator_ran_the_script_is_only_the_instruction_to_run_it() {
        val s = account()
        assertTrue(s.script.isInitial)
        assertTrue("if the program starts, then run the generator once, as soon as possible." in s.text(), s.text())
        assertTrue("no rules generator has run yet" in s.edited { "" }.refusal())
    }

    // ----- what an edit does ---------------------------------------------------------------------------

    @Test
    fun a_task_put_where_another_one_is_takes_its_place() {
        val s = planned()
        val (line, where) = firstPut(s.text(), "Write")
        val range = (ScriptInWords.read("if the chip is at or after ${at(now)}, then ${line.trim().trimEnd(';', '.')}", s, now).single().does as ScriptInWords.Does.Edit).ranges.first()
        val e = s.edited { it.replace(line, line.replaceFirst(where, where) + "\n  put \"Walk\" on $where;") }.accepted()
        assertEquals(GeneratedScript.By.User, e.script.by)
        assertEquals(now, e.script.chipMillis)
        val from = range.startEpochMillis
        val to = range.endEpochMillis
        assertEquals(emptyList(), e.runs("Write", from + 1000, to - 1000))
        val walk = e.runs("Walk", from, to)
        assertTrue(walk.sumOf { it.second - it.first } >= to - from - 2000, "Walk has it: $walk")
        // *"The fewest older elements are changed."*
        val before = SchedulerDomain.planInForce(s, now).filter { it.startMillis >= to + 1000 }
        val after = SchedulerDomain.planInForce(e, now).filter { it.startMillis >= to + 1000 }
        assertEquals(before.map { it.taskId to it.startMillis }, after.map { it.taskId to it.startMillis }, "and what is after it stays")
        assertEquals(s.script.waiting, e.script.waiting)
        assertEquals(s.script.untilMillis, e.script.untilMillis)
        assertTrue("Edited by you" in e.text())
        assertSame(e, e.edited { it }, "its own text says it")
    }

    /** A run a break has come over goes on for as long as that took where the plan is laid again; not past where the user has just had it end. */
    @Test
    fun a_task_put_over_a_break_ends_where_the_user_wrote_it() {
        val s = planned(
            account(listOf("Read", "Walk")).let { SchedulerReducer.reduce(it, SchedulerIntent.SetTaskMinimumTime(it.task("Walk"), 60)) }
                .let { SchedulerReducer.reduce(it, SchedulerIntent.SetTaskMinimumTime(it.task("Read"), 5)) },
        )
        // A break in the middle of a run of the other task, which has more than its minimum.
        val rest = s.panels.filter { it.screenBreak && it.startEpochMillis > now }.sortedBy { it.startEpochMillis }
            .first { s.runs("Walk", it.startEpochMillis - 10 * MIN, it.endEpochMillis + 25 * MIN).isEmpty() }
        val from = rest.startEpochMillis / 1000 * 1000 - 10 * MIN
        val to = rest.endEpochMillis / 1000 * 1000 + 10 * MIN
        val line = s.text().lines().single { it.trimStart().startsWith("put \"Read\" on ") && "(${at(rest.endEpochMillis)}, " in it }
        val e = s.edited { it.replace(line, line + "\n  put \"Walk\" on (${at(from)}, ${at(to)}];") }.accepted()
        val walk = e.runs("Walk", from - 10 * MIN, to + 10 * MIN)
        assertTrue(walk.any { it.first < rest.startEpochMillis } && walk.any { it.second > rest.endEpochMillis }, "it is on both sides of the break: $walk")
        assertTrue(abs(walk.maxOf { it.second } - to) <= 1000, "it ends where they had it end: ${(walk.maxOf { it.second } - to) / 1000} s later")
    }

    @Test
    fun a_task_taken_off_leaves_its_place_empty_until_a_generator_plans_again() {
        val s = planned()
        val (line, where) = firstPut(s.text(), "Write")
        val range = (ScriptInWords.read("if the chip is at or after ${at(now)}, then put \"Write\" on $where", s, now).single().does as ScriptInWords.Does.Edit).ranges.first()
        val from = range.startEpochMillis
        val to = range.endEpochMillis
        val e = s.edited { it.replace(line, line.replaceFirst("$where U ", "").takeIf { l -> l != line }.orEmpty()) }.accepted()
        e.nobodyRuns(from, to)
        assertTrue(e.script.leftEmpty.isNotEmpty())

        // The instantaneous scheduler's repair and the generator going on with the plan leave it so, and so does a restart.
        val repaired = SchedulerReducer.reduce(e, SchedulerIntent.RepairSchedule(now + MIN).also { now += MIN })
        repaired.nobodyRuns(from, to)
        val extended = SchedulerReducer.reduce(repaired, SchedulerIntent.ExtendSchedule(now))
        extended.nobodyRuns(from, to)
        assertTrue(extended.script.untilMillis > e.script.untilMillis - 1 && extended.script.leftEmpty.isNotEmpty())
        val reopened = SchedulerStateCodec.decode(SchedulerStateCodec.encode(extended))!!
        assertEquals(extended.script, reopened.script)
        reopened.nobodyRuns(from, to)

        // A run from scratch is another plan.
        val anew = SchedulerReducer.reduce(e, SchedulerIntent.RefreshSchedule(now))
        assertEquals(emptyList(), anew.script.leftEmpty)
        assertTrue(anew.runs("Write", from, to).isNotEmpty() || anew.runs("Read", from, to).isNotEmpty() || anew.runs("Walk", from, to).isNotEmpty())
    }

    @Test
    fun what_the_user_changes_is_done_on_the_script_in_force_not_on_the_one_they_were_shown() {
        val s = planned()
        val shown = s.text()
        val (line, where) = firstPut(shown, "Write")
        now += MIN
        val since = SchedulerReducer.reduce(s, SchedulerIntent.ExtendSchedule(now)) // the generator published another since
        val e = SchedulerReducer.reduce(since, SchedulerIntent.EditScript(shown, shown.replace(line, "$line\n  put \"Walk\" on $where;"), now - MIN)).accepted()
        assertEquals(since.script.untilMillis, e.script.untilMillis, "what it placed since stays")
        assertTrue(e.runs("Walk", now, now + 20 * HOUR).size >= since.runs("Walk", now, now + 20 * HOUR).size)
    }

    // ----- what waits ----------------------------------------------------------------------------------

    @Test
    fun the_user_s_own_instruction_is_carried_by_every_later_script_and_done_once_when_the_chip_comes() {
        val when_ = start + 3 * HOUR
        val s = planned()
        val mine = "if the chip is at or after ${at(when_)}, then put \"Walk\" on (${at(when_)}, ${at(when_ + 30 * MIN)}]."
        val e = s.edited { "$it\n$mine\n" }.accepted()
        assertEquals(1, e.script.users.size)
        assertEquals(when_, e.script.nextUsersAtMillis())
        assertEquals(SchedulerDomain.planInForce(s, now), SchedulerDomain.planInForce(e, now), "nothing of it is done yet")
        assertTrue(e.text().trimEnd().endsWith(mine), e.text())
        assertSame(e, e.edited { it })

        now = start + 2 * HOUR
        val later = SchedulerReducer.reduce(e, SchedulerIntent.RefreshSchedule(now))
        assertEquals(when_, later.script.nextUsersAtMillis(), "a run from scratch keeps it")
        assertEquals(later.script, SchedulerStateCodec.decode(SchedulerStateCodec.encode(later))!!.script)
        assertSame(later, SchedulerReducer.reduce(later, SchedulerIntent.RunScript(now)), "it is not time")

        now = when_ + 20
        val done = SchedulerReducer.reduce(later, SchedulerIntent.RunScript(now))
        assertEquals(emptyList(), done.script.users, "done once")
        // The half hour is Walk's and the breaks'.
        val there = SchedulerDomain.planInForce(done, now).filter { it.startMillis < when_ + 30 * MIN }
        assertEquals(setOf(done.task("Walk")), there.map { it.taskId }.toSet(), done.text())
        assertTrue(done.runs("Walk", now, when_ + 30 * MIN).sumOf { it.second - it.first } >= 23 * MIN, done.text())
        assertEquals(later.script.waiting, done.script.waiting)
        assertTrue("Yours" !in done.text())
    }

    @Test
    fun an_instruction_of_the_user_s_may_answer_an_action_in_a_break() {
        val s = planned()
        val mine = "if the chip is on \"user action\" and is on \"5min break\", then from the chip, put \"Walk\" on (5min, 25min]."
        val e = s.edited { "$it\n$mine" }.accepted()
        val kind = ScriptOfPlan.BREAK_5MIN
        assertEquals(emptyList(), e.script.usersDue(now + HOUR), "no position of the chip does it")
        assertEquals(1, e.script.usersDue(now, actionIn = kind).size)
        val acted = SchedulerReducer.reduce(e, SchedulerIntent.RunScript(now + 1, actionIn = kind, actedAtMillis = now))
        val walk = acted.runs("Walk", now + 5 * MIN, now + 25 * MIN)
        assertTrue(walk.sumOf { it.second - it.first } >= 19 * MIN, "$walk")
        assertEquals(e.script.users, acted.script.users, "and again at the next action")
        assertTrue(e.script.runsAgainOnActionIn(kind), "beside what the generator's own instruction does")
    }

    @Test
    fun the_user_may_take_out_and_move_when_the_generator_runs() {
        val s = planned()
        val asks = s.text().lines().single { it.startsWith("if the chip is at or after") && it.endsWith("run the generator again.") }
        val never = s.edited { t -> t.replace(asks, "") }.accepted()
        assertNull(never.script.nextRunAtMillis(now))
        assertTrue(never.script.runsAgainOnEdit)
        val quiet = never.edited { t -> t.lines().filterNot { "the user edits" in it }.joinToString("\n") }.accepted()
        assertFalse(quiet.script.runsAgainOnEdit)
        val moved = s.edited { t -> t.replace(asks, "if the chip is at or after ${at(now + HOUR)}, then run the generator again.") }.accepted()
        assertNull(moved.script.nextRunAtMillis(now), "the user's own are done where they say")
        assertEquals(now + HOUR, moved.script.nextUsersAtMillis())
        now += HOUR
        val asked = SchedulerReducer.reduce(moved, SchedulerIntent.RunScript(now))
        assertEquals(now, asked.script.nextRunAtMillis(now), "then the generator is to run")
        assertEquals(emptyList(), asked.script.users)
        // "run it now".
        val atOnce = s.edited { t -> t.replace(asks, "if the chip is at or after ${at(now)}, then run the generator again.") }.accepted()
        assertEquals(now, atOnce.script.nextRunAtMillis(now))
    }

    @Test
    fun a_repair_of_an_edited_script_puts_back_nothing_the_user_took_out() {
        val s = planned()
        val quiet = s.edited { t ->
            t.replace("; run the generator again.", ".").lines().filterNot { it.startsWith("if") && "then run the generator again" in it }.joinToString("\n")
        }.accepted()
        assertEquals(1, quiet.script.waiting.size, "what the break does at an action: ${quiet.script.waiting}")
        assertTrue(quiet.script.waiting.none(quiet.script::asksForRun))
        now += 10 * MIN
        SchedulerReducer.frozenScreenBreaks = { anchoredRecord(now) } // the breaks moved: there is something to repair
        val repaired = SchedulerReducer.reduce(quiet, SchedulerIntent.RepairSchedule(now))
        assertTrue(repaired.panels != quiet.panels)
        assertEquals(quiet.script.waiting, repaired.script.waiting)
        assertEquals(quiet.script.reachMillis, repaired.script.reachMillis)
    }

    // ----- what is refused -----------------------------------------------------------------------------

    private fun refusedAdding(line: String, state: SchedulerState = planned()): String = state.edited { "$it\n$line\n" }.also {
        assertEquals(state.panels, it.panels, "nothing of a refused edit is written")
        assertEquals(state.script, it.script)
    }.refusal()

    @Test
    fun what_is_no_instruction_is_refused_with_its_line_and_why() {
        val s = planned()
        val n = s.text().lines().size + 1
        val from = at(now + HOUR)
        val to = at(now + 2 * HOUR)
        val always = "if the chip is at or after ${at(now)}, then"
        for ((line, why) in listOf(
            "hello" to "what to do is",
            "$always put \"Walk\" over ($from, $to]." to "\"on\" and an interval",
            "$always put \"Nobody\" on ($from, $to]." to "no task is named \"Nobody\"",
            "$always put Walk on ($from, $to]." to "between quotation marks",
            "$always put \"Walk\" on ($to, $from]." to "nothing is in",
            "$always put \"Walk\" on ($from, +∞)." to "up to an instant",
            "$always put \"Walk\" 50% on ($from, $to]." to "at 100 % only",
            "$always put \"sleep\" on ($from, $to]." to "your settings and the calendar do",
            "$always put \"5min break\" on ($from, $to]." to "only where a rule requires it",
            "$always take \"5min break\" off ($from, +∞)." to "only where a rule requires it",
            "$always put \"Walk\" on (${at(now - 2 * HOUR)}, ${at(now - HOUR)}]." to "left of the chip",
            "$always put \"Walk\" on ($to, ${at(now + 40 * HOUR)}]." to "the big scheduler has not come past",
            "if it rains, then run the generator again." to "does not know this condition",
            "if the chip is at or after $from, then" to "followed by what to do",
            "if the chip is at or after $from, then put \"Walk\" on (${at(now)}, $from]." to "left of the chip by then",
            "if the user edits what the rules, the constraints or the problems read, then take \"Walk\" off ($from, $to]." to "runs the generator, and nothing else",
            "if the chip is on \"user action\", then run the generator again." to "where the chip is on a break",
        )) {
            val refusal = refusedAdding(line, s)
            assertTrue(why in refusal, "$line: $refusal")
            assertTrue(refusal.startsWith("line $n:"), "$line: $refusal")
        }
        // A break the script places is not the user's to take out of it either.
        val without = s.edited { t -> t.lines().filterNot { it.trimStart().startsWith("put \"5min break\"") }.joinToString("\n") }
        assertTrue("\"5min break\" only where a rule requires it" in without.refusal(), without.refusal())
    }

    @Test
    fun a_task_put_where_the_user_or_a_rule_keeps_it_off_is_refused() {
        val base = account()
        val mine = SchedulerReducer.reduce(
            base,
            SchedulerIntent.AddTaskPanel(taskId = base.task("Read"), title = "Read", startEpochMillis = now + 2 * HOUR, endEpochMillis = now + 3 * HOUR, pins = PanelPins(existence = true)),
        )
        val s = planned(mine)
        val block = s.panels.single { SchedulerDomain.isUsersEdit(it) }
        val refusal = refusedAdding("if the chip is at or after ${at(now)}, then put \"Walk\" on (${at(now + 2 * HOUR + 10 * MIN)}, ${at(now + 2 * HOUR + 20 * MIN)}].", s)
        assertTrue("\"Walk\" cannot be on" in refusal, refusal)
        // Where a part of it may stand, that part is put.
        val part = s.edited { "$it\nif the chip is at or after ${at(now)}, then put \"Walk\" on (${at(now + 90 * MIN)}, ${at(now + 150 * MIN)}].\n" }.accepted()
        assertTrue(part.runs("Walk", now + 90 * MIN, now + 2 * HOUR).sumOf { it.second - it.first } >= 25 * MIN, "${part.runs("Walk", now + 90 * MIN, now + 2 * HOUR)}")
        assertEquals(block, part.panels.single { SchedulerDomain.isUsersEdit(it) }, "the user's own block is not the script's")
    }

    @Test
    fun with_the_automatic_schedule_off_no_script_is_in_force() {
        val s = planned().copy(automaticSchedule = false)
        assertTrue("the automatic schedule is off" in s.edited { "" }.refusal())
    }

    // ----- beside the generators ---------------------------------------------------------------------------

    @Test
    fun a_step_of_a_run_that_started_before_the_edit_is_not_published_over_it() {
        val s = planned()
        val step = SchedulerReducer.reduce(s, SchedulerIntent.ExtendSchedule(now + MIN))
        val (line, where) = firstPut(s.text(), "Write")
        val e = s.edited { it.replace(line, "$line\n  put \"Walk\" on $where;") }.accepted()
        assertSame(e, SchedulerReducer.reduce(e, SchedulerIntent.PublishPlanStep(s, step, now + MIN, 0L)))
        // One that started from it is.
        val next = SchedulerReducer.reduce(e, SchedulerIntent.ExtendSchedule(now + MIN))
        assertEquals(next.script, SchedulerReducer.reduce(e, SchedulerIntent.PublishPlanStep(e, next, now + MIN, 0L)).script)
    }

    @Test
    fun a_pull_of_other_rules_keeps_the_user_s_own_instructions() {
        val s = planned().edited { "$it\nif the chip is at or after ${at(now + HOUR)}, then run the generator again.\n" }.accepted()
        val pulled = account(listOf("Read", "Swim"))
        val kept = SchedulerDomain.withScriptOf(pulled, s, now)
        assertTrue(kept.script.isInitial, "the plan was for other rules")
        assertEquals(s.script.nextUsersAtMillis(), kept.script.nextUsersAtMillis())
        assertTrue("Yours" in ScriptInWords.textOf(kept, now))
        assertEquals(kept.script, SchedulerStateCodec.decode(SchedulerStateCodec.encode(kept))!!.script)
        assertEquals(s.script.nextUsersAtMillis(), SchedulerReducer.reduce(kept, SchedulerIntent.RefreshSchedule(now)).script.nextUsersAtMillis())
    }

    @Test
    fun a_script_stored_before_it_could_be_edited_reads_as_it_was() {
        val s = planned()
        val stored = SchedulerStateCodec.encode(s)
        val older = stored.replace(Regex(""","users":"[^"]*""""), "").replace(Regex(""","leftEmpty":\[[^\]]*]"""), "").replace(Regex(""","reach":\d+"""), "")
        assertEquals(s.script, SchedulerStateCodec.decode(older)!!.script)
    }

    // ----- the calendar windows open past the plan ------------------------------------------------------------

    /** What the calendar draws from [from] to [until], past the plan [this] holds, published as the script's. */
    private fun SchedulerState.shownFrom(from: Long, until: Long): SchedulerState {
        val front = SchedulerDomain.planFrontMillis(this, now)
        val drawn = SchedulerDomain.instantDisplayPlan(this, now, front, from, until, frozenBreaks = anchoredRecord(start))
        return SchedulerReducer.reduce(this, SchedulerIntent.PlaceInWindows(ScriptWindows(front, drawn)))
    }

    /**
     * *"$i_r = [now, now + 10s] U [c_{s0}, c_{e0} + 10s] U …$ (each open calendar window) … publishes a generated script so
     * that $i_r$ has a scheduler that is not obviously wrong"*: what an open window shows past the plan is the script's too.
     */
    @Test
    fun what_a_calendar_window_shows_past_the_plan_is_in_the_script_too() {
        val s = planned()
        val front = SchedulerDomain.planFrontMillis(s, now)
        val from = now + 2 * 24 * HOUR
        val open = s.shownFrom(from, from + 24 * HOUR)
        val text = open.text()
        assertTrue("in the calendar windows open there" in text, text)
        assertTrue(text.startsWith(s.text().substringBefore("\n\nif the chip is at or after") + "\n\nif the chip is at or after"), "beside what the plan places")
        val said = ScriptInWords.read(text, open, now).mapNotNull { it.does as? ScriptInWords.Does.Edit }.flatMap { e -> e.ranges.map { e.kind to it } }
        val drawn = open.script.windows!!.panels.filter { SchedulerDomain.isPlanRun(it) && it.startEpochMillis >= front && it.endEpochMillis <= from + 24 * HOUR }
        assertTrue(drawn.size > 10)
        for (p in drawn) {
            assertTrue(said.any { (kind, r) -> kind == ScriptOfPlan.kindOf(p) && r.startEpochMillis <= p.startEpochMillis && r.endEpochMillis >= p.endEpochMillis - 1000 }, "$p")
        }
        // The breaks too, which the calendar draws off the machine that executes the script's.
        val env = SchedulerDomain.breakEnvironment(open, now, from + 24 * HOUR, TimeZone.currentSystemDefault(), frozen = anchoredRecord(start))
        val breaks = SchedulerDomain.screenBreakPanels(open.screenBreaks, now, from + 24 * HOUR, env.periods, frozen = env.frozen).filter { it.startEpochMillis >= front }
        assertTrue(breaks.size > 12, "${breaks.size}")
        for (p in breaks) {
            assertTrue(said.any { (kind, r) -> kind == ScriptOfPlan.kindOf(p) && r.startEpochMillis == p.startEpochMillis && r.endEpochMillis == p.endEpochMillis }, "$p")
        }
        // The formal script says it as well.
        assertEquals(said.map { it.first }.toSet(), ScriptOfPlan.scriptOf(open, now).events.flatMap { e -> e.actions.filterIsInstance<EditAction>().flatMap { a -> a.ops.filter { it.action == "put" && !a.fromChip }.map { it.kind } } }.toSet())

        // It is laid again when the plan comes there: not the user's to change, and not what a run waits for.
        assertSame(open, open.edited { it })
        val far = text.substringAfter("in the calendar windows open there").lines().first { it.trimStart().startsWith("put \"Write\"") }
        assertTrue("the big scheduler has not come past" in open.edited { it.replace(far, "") }.refusal())
        assertTrue(open.script.sameInstructions(s.script) && open.script != s.script)

        // The scripts after it keep it until the window is laid again; it is this session's alone.
        val later = SchedulerReducer.reduce(open, SchedulerIntent.ExtendSchedule(now + MIN))
        assertSame(open.script.windows, later.script.windows)
        assertNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(open))!!.script.windows)
        val closed = SchedulerReducer.reduce(open, SchedulerIntent.PlaceInWindows(null))
        assertEquals(s.text(), closed.text())
        assertSame(closed, SchedulerReducer.reduce(closed, SchedulerIntent.PlaceInWindows(null)))
    }

    @Test
    fun a_window_laid_while_the_display_is_held_shows_at_once_and_stays_until_it_is_laid_again() {
        val s = planned()
        val vm = TaskSchedulerViewModel(initial = s, store = null, saveDispatcher = Dispatchers.Default)
        vm.holdDisplay(TaskSchedulerViewModel.HeldDisplay(s, null))
        val windows = ScriptWindows(now, s.panels)
        vm.dispatch(SchedulerIntent.PlaceInWindows(windows))
        assertSame(windows, vm.held.value!!.state.script.windows, "in the state shown")
        assertNull(vm.state.value.script.windows)
        vm.releaseDisplay()
        assertNull(vm.held.value)
        assertSame(windows, vm.state.value.script.windows)
    }

    @Test
    fun the_text_is_written_in_the_time_zone_of_the_device() {
        val s = planned()
        val paris = ScriptInWords.textOf(s, now, TimeZone.of("Europe/Paris"))
        assertTrue("if the chip is at or after 09:00, then" in paris, paris)
        assertEquals(
            ScriptInWords.read(ScriptInWords.textOf(s, now, TimeZone.UTC), s, now, TimeZone.UTC).map { it.said },
            ScriptInWords.read(paris, s, now, TimeZone.of("Europe/Paris")).map { it.said },
        )
    }
}
