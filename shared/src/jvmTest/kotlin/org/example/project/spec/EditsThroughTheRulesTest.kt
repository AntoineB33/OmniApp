package org.example.project.spec

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.time.AppClock

/**
 * `docs/scheduler/scheduler requirements.md`, on the user's edits and the rules they wrote:
 *
 * - *"Where edits contradict each other, **directly or through the rules**, the newer one wins. An older edit gives way
 *   only where, and as long as, it contradicts newer ones: when that contradiction disappears, it applies again."*
 *   (`EditOrderTest` holds the direct ones.)
 * - *"Edits from the user … win over what is on the line. The fewest older elements are changed."* — what is on the line
 *   behind the chip is the work done.
 * - *"When a change on the line is due to element rules triggered by a user edit and has no other reasons to be there,
 *   then when this reason disappears, the change is removed."* — behind the chip too, where no plan is made any more.
 *
 * And `docs/general/directed graph.md` (of the tasks of one category sub-list since 2026-12-28): *"a sibling of T that is not a descendant or an ascendant of T can't overlap with
 * T"*, for a block placed over work that was done.
 */
class EditsThroughTheRulesTest {
    private val day = 86_400_000L
    private val h = 3_600_000L
    private val m = 60_000L
    private val t0 = 1_900_800_000_000L / day * day
    private val now = t0 + 15 * h
    private val clock = SchedulerReducer.clock

    @BeforeTest
    fun atNow() {
        SchedulerReducer.clock = object : AppClock { override fun nowMillis() = now }
    }

    @AfterTest
    fun back() {
        SchedulerReducer.clock = clock
    }

    // ----- an account and its edits, in minutes from the chip --------------------------------------

    /** [names]: a task of the first level each; `"P/C"`: C in the sub-list of P. */
    private fun account(rules: String, vararg names: String): SchedulerState {
        var s = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = emptyList(), focusedWindow = HistoryWindow.Calendar)
        for (path in names) {
            var list = s.rootListId
            for (n in path.split("/")) {
                if (s.tasks.values.none { it.title == n }) s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[list]!!.cellIds.last(), n))
                val id = s.id(n)
                if (n != path.split("/").last()) {
                    if (s.tasks.getValue(id).childListId == null) s = SchedulerReducer.reduce(s, SchedulerIntent.AddSubTask(s.cells.values.first { it.taskId == id }.id))
                    list = s.tasks.getValue(id).childListId!!
                }
            }
        }
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddPeriodKind("quiet"))
        // Siblings keep each other out: each group is a category sub-list (user 2026-12-28).
        return org.example.project.scheduler.domain.SiblingsAsSubLists.of(s).rules(rules)
    }

    private fun SchedulerState.rules(text: String): SchedulerState =
        SchedulerReducer.reduce(this, SchedulerIntent.SetUserRules(text)).also { assertNull(it.categoryRuleError, "the rules are refused: $text") }

    private fun SchedulerState.id(name: String): TaskId = tasks.entries.first { it.value.title == name }.key

    /** Work done, as the line banks it. */
    private fun SchedulerState.done(name: String, from: Int, to: Int) =
        copy(tasks = tasks + (id(name) to tasks.getValue(id(name)).let { it.copy(record = it.record + TaskTimeRange(now + from * m, now + to * m)) }))

    private fun SchedulerState.add(name: String, from: Int, to: Int) =
        SchedulerReducer.reduce(this, SchedulerIntent.AddTaskPanel(id(name), name, now + from * m, now + to * m, PanelPins(existence = true)))

    private fun SchedulerState.period(kind: String, from: Int, to: Int) =
        SchedulerReducer.reduce(this, SchedulerIntent.AddRestrictivePeriod(kind, now + from * m, now + to * m))

    private fun SchedulerState.block(name: String): TaskPanel = panels.filter { it.title == name && SchedulerDomain.isUsersEdit(it) }.minBy { it.startEpochMillis }

    private fun SchedulerState.move(name: String, from: Int, to: Int, share: Boolean = false): SchedulerState =
        SchedulerReducer.reduce(this, SchedulerIntent.UpdateTaskPanel(block(name).id, block(name).taskId, name, now + from * m, now + to * m, PanelPins(existence = true), allowOverlap = share))

    private fun SchedulerState.remove(name: String) = SchedulerReducer.reduce(this, SchedulerIntent.RemoveTaskPanel(block(name).id))

    private fun SchedulerState.undo() = SchedulerReducer.reduce(this, SchedulerIntent.UndoAll)

    private fun SchedulerState.redo() = SchedulerReducer.reduce(this, SchedulerIntent.RedoAll)

    private fun spans(of: List<TaskTimeRange>) = SchedulerDomain.mergeOccupied(of).map { ((it.startEpochMillis - now) / m).toInt()..((it.endEpochMillis - now) / m).toInt() }

    /** Where the user's blocks called [name] stand. */
    private fun SchedulerState.edits(name: String) = spans(panels.filter { it.title == name && SchedulerDomain.isUsersEdit(it) }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) })

    /** Where the rules have put [name]. */
    private fun SchedulerState.laid(name: String) = spans(panels.filter { it.title == name && SchedulerDomain.isRuleLaid(it) }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) })

    private fun SchedulerState.work(name: String) = spans(tasks.getValue(id(name)).record)

    /** The calendar and the work, to compare two lines whatever the ids. */
    private fun SchedulerState.line(): String =
        (panels.map { "${it.title} ${SchedulerDomain.isRuleLaid(it)} ${spans(listOf(TaskTimeRange(it.startEpochMillis, it.endEpochMillis)))}" }.sorted() +
            tasks.values.filter { it.record.isNotEmpty() }.map { "${it.title}: ${spans(it.record)}" }.sorted()).joinToString("\n")

    // ----- ahead of the chip -----------------------------------------------------------------------

    /**
     * *"user edit 1: add A at 1 / user edit 2: remove A at 1 / Now the line only has a no A period"*, under `"A → B"`: B, which
     * only A brought, leaves with it.
     */
    @Test
    fun once_an_element_is_added_and_removed_the_line_only_has_its_removal() {
        // Ahead of the chip, what the rules ask is laid by the plan, whose own runs are not looked at here.
        fun SchedulerState.planned() =
            copy(panels = SchedulerDomain.fillSchedule(this, now, kotlinx.datetime.TimeZone.currentSystemDefault(), now + 150 * m).filter { !it.auto || SchedulerDomain.isRuleLaid(it) })
        val empty = SchedulerReducer.reduce(account("", "Read"), SchedulerIntent.AddPeriodKind("gym")).rules("- \"gym\" → \"quiet\"").planned()
        assertEquals("", empty.line())
        val added = empty.period("gym", 60, 120).planned()
        assertEquals(listOf(60..120), added.laid("quiet"))
        val removed = added.remove("gym").planned()
        assertEquals(listOf("no gym"), removed.panels.map { it.title })
        assertEquals(listOf(60..120), removed.edits("no gym"))
    }

    private val noReadAfterGym = "- \"gym\" → no \"Read\" on [r, r + 30min]"

    @Test
    fun an_older_block_gives_way_where_a_rule_says_the_newer_one_keeps_it_out() {
        val read = account(noReadAfterGym, "Read", "gym").add("Read", 180, 240)
        val both = read.add("gym", 120, 180)
        assertEquals(listOf(120..180), both.edits("gym"), "the newer edit is not where the user placed it")
        assertEquals(listOf(210..240), both.edits("Read"), "the older one gives way on the half hour after \"gym\", and only there")
        assertEquals(read.line(), both.undo().line())
        assertEquals(both.line(), both.undo().redo().line())
        assertEquals(listOf(180..240), both.move("gym", 60, 120).edits("Read"), "\"gym\" moved away: nothing contradicts \"Read\" any more")
        assertEquals(listOf(180..240), both.remove("gym").edits("Read"))
    }

    @Test
    fun an_older_block_gives_way_where_it_is_the_one_that_keeps_the_newer_out() {
        val both = account(noReadAfterGym, "Read", "gym").add("gym", 120, 180).add("Read", 180, 240)
        assertEquals(listOf(180..240), both.edits("Read"))
        assertEquals(listOf(120..150), both.edits("gym"), "\"gym\" may end half an hour before \"Read\", no later")
        assertEquals(listOf(120..180), both.move("Read", 300, 360).edits("gym"))
        assertEquals(listOf(120..180), both.remove("Read").edits("gym"))
        assertEquals(listOf(120..180), both.undo().edits("gym"))
    }

    /** *"An older edit gives way only where … it contradicts newer ones"*: of a block a rule reads both ends of, at the end that is too near. */
    @Test
    fun an_older_block_gives_way_at_the_one_end_that_is_too_near_a_newer_one() {
        // (ten minutes of "Read", and a rule that reaches much further)
        val s = account("- \"gym\" → no \"Read\" on [l - 150min, r + 150min]", "Read", "gym").add("gym", 600, 900).add("Read", 980, 990)
        assertEquals(listOf(980..990), s.edits("Read"))
        assertEquals(listOf(600..830), s.edits("gym"), "what is too near \"Read\", and the other end where it was")
        assertEquals(listOf(600..900), s.move("Read", 1_051, 1_061).edits("gym"), "far enough")
        assertEquals(listOf(670..900), s.move("Read", 510, 520).edits("gym"), "before it")
        assertEquals(emptyList(), s.move("Read", 740, 750).edits("gym"), "no minute of it is far enough")
        // In the middle of a block longer than the rule reaches, both ends of what is left.
        val near = account("- \"gym\" → no \"Read\" on [l - 60min, r + 60min]", "Read", "gym").add("gym", 600, 900).add("Read", 740, 750)
        assertEquals(listOf(600..680, 810..900), near.edits("gym"))
    }

    /** What the tree says of two blocks — which of them is there, or both on the width — is said once, by the calendar. */
    @Test
    fun two_blocks_that_share_the_width_are_there_together_for_the_rules_too() {
        val apart = account("- \"sport\" → no \"Music\" on [r, r + 30min]", "Read", "sport/yoga", "Music").add("Read", 120, 180).add("yoga", 240, 300)
        val both = apart.move("yoga", 120, 180, share = true)
        fun SchedulerState.stands() = listOf("Read", "yoga").map { edits(it) }
        assertEquals(listOf(listOf(120..180), listOf(120..180)), both.stands())
        val said = SchedulerReducer.reduce(both, SchedulerIntent.SetPanelPresence(mapOf(both.block("Read").id to 1.0)))
        assertEquals(listOf(listOf(120..180), listOf(120..180)), said.stands(), "a percentage moves nobody")
        assertEquals(listOf(120..150), said.add("Music", 180, 240).edits("yoga"), "and the rules still read \"sport\" where \"yoga\" is")
    }

    @Test
    fun blocks_that_contradict_nothing_stay_whole() {
        val s = account(noReadAfterGym, "Read", "gym", "Music").add("Read", 60, 120).add("gym", 120, 180).add("Music", 180, 240).add("Read", 240, 300)
        assertEquals(listOf(60..120, 240..300), s.edits("Read"), "before \"gym\" and an hour after it, the rule says nothing")
        assertEquals(listOf(120..180), s.edits("gym"))
        assertEquals(listOf(180..240), s.edits("Music"))
    }

    @Test
    fun what_a_newer_block_makes_the_rules_ask_for_takes_the_place_of_an_older_one() {
        // "shower" and "Read" are two tasks: they can't overlap.
        val rule = "- \"gym\" → \"shower\" on [r, r + 10min]"
        assertEquals(listOf(190..240), account(rule, "Read", "gym", "shower").add("Read", 180, 240).add("gym", 120, 180).edits("Read"))
        val newerRead = account(rule, "Read", "gym", "shower").add("gym", 120, 180).add("Read", 180, 240)
        assertEquals(listOf(180..240), newerRead.edits("Read"))
        assertEquals(listOf(120..170), newerRead.edits("gym"), "\"gym\" leaves its shower the ten minutes before \"Read\"")
        // A period the rules ask for, that turns the task away.
        val quiet = "- \"gym\" → \"quiet\" on [r, r + 30min]"
        assertEquals(listOf(210..240), account(quiet, "Read", "gym").add("Read", 180, 240).add("gym", 120, 180).edits("Read"))
        assertEquals(listOf(120..150), account(quiet, "Read", "gym").add("gym", 120, 180).add("Read", 180, 240).edits("gym"))
    }

    @Test
    fun an_edit_that_gave_way_applies_again_when_the_rule_is_no_longer_there() {
        val both = account(noReadAfterGym, "Read", "gym").add("Read", 180, 240).add("gym", 120, 180)
        val without = both.rules("")
        assertEquals(listOf(180..240), without.edits("Read"))
        assertEquals(both.line(), without.undo().line(), "one Ctrl+Z takes back the rule and what it changed")
        val shorter = both.rules("- \"gym\" → no \"Read\" on [r, r + 10min]")
        assertEquals(listOf(190..240), shorter.edits("Read"))
        // A rule written after the blocks holds on them as well: the older gives way.
        val late = account("", "Read", "gym").add("Read", 180, 240).add("gym", 120, 180).also { assertEquals(listOf(180..240), it.edits("Read")) }.rules(noReadAfterGym)
        assertEquals(listOf(210..240), late.edits("Read"))
        assertEquals(listOf(120..180), late.edits("gym"))
    }

    @Test
    fun a_task_whose_behaviour_in_a_period_changes_is_read_again() {
        fun SchedulerState.resilience(name: String, value: Double) = SchedulerReducer.reduce(this, SchedulerIntent.SetTaskResilience(id(name), "quiet", value))
        val s = account("", "Read").add("Read", 120, 240).period("quiet", 180, 300)
        assertEquals(listOf(120..180), s.edits("Read"), "\"quiet\" turns \"Read\" away, and is newer")
        val may = s.resilience("Read", 1.0)
        assertEquals(listOf(120..240), may.edits("Read"), "\"Read\" may be in \"quiet\" now: nothing contradicts it any more")
        assertEquals(s.line(), may.undo().line())
        assertEquals(s.line(), may.resilience("Read", 0.0).line())
    }

    /**
     * Each window has its own history (`docs/invariants/shortcuts.md`), so a step back need not be of the last edit: *"The line is
     * computed from all the user's edits"* left, whatever the order they were taken back in.
     */
    @Test
    fun a_step_back_in_one_window_is_read_with_the_edits_made_in_the_others() {
        fun SchedulerState.back(window: HistoryWindow) = SchedulerReducer.reduce(copy(focusedWindow = window), SchedulerIntent.Undo).copy(focusedWindow = focusedWindow)
        fun SchedulerState.forth(window: HistoryWindow) = SchedulerReducer.reduce(copy(focusedWindow = window), SchedulerIntent.Redo).copy(focusedWindow = focusedWindow)
        // The rule is the last edit: "Read" gave way in ITS step. "gym" taken back, nothing contradicts "Read".
        val late = account("", "Read", "gym").add("Read", 180, 240).add("gym", 120, 180).rules(noReadAfterGym)
        assertEquals(listOf(210..240), late.edits("Read"))
        val noGym = late.back(HistoryWindow.Calendar)
        assertEquals(emptyList(), noGym.edits("gym"))
        assertEquals(noReadAfterGym, noGym.userRules.trim())
        assertEquals(listOf(180..240), noGym.edits("Read"), "what \"Read\" gave way to is not there any more")
        assertEquals(late.line(), noGym.forth(HistoryWindow.Calendar).line())
        // The rule is the first: "Read" gave way in the step of "gym".
        val early = account("", "Read", "gym").rules(noReadAfterGym).add("Read", 180, 240).add("gym", 120, 180)
        assertEquals(listOf(210..240), early.edits("Read"))
        val noRule = early.back(HistoryWindow.Tree)
        assertEquals("", noRule.userRules.trim())
        assertEquals(listOf(180..240), noRule.edits("Read"), "the rule \"Read\" gave way through is not there any more")
        assertEquals(listOf(120..180), noRule.edits("gym"))
        assertEquals(early.line(), noRule.forth(HistoryWindow.Tree).line())
        // Both, in either order, then both again.
        for (first in listOf(HistoryWindow.Calendar, HistoryWindow.Tree)) {
            val second = if (first == HistoryWindow.Calendar) HistoryWindow.Tree else HistoryWindow.Calendar
            for (s in listOf(late, early)) {
                val neither = s.back(first).back(second)
                assertEquals(listOf(180..240), neither.edits("Read"))
                assertEquals(s.line(), neither.forth(first).forth(second).line())
                assertEquals(s.line(), neither.forth(second).forth(first).line())
            }
        }
    }

    // ----- behind it -------------------------------------------------------------------------------

    @Test
    fun the_work_done_gives_way_to_an_edit_made_behind_the_chip() {
        val read = account(noReadAfterGym, "Read", "gym").done("Read", -240, -180)
        val both = read.add("gym", -300, -240)
        assertEquals(listOf(-210..-180), both.work("Read"), "an edit wins over what is on the line, and only where it must")
        assertEquals(read.line(), both.undo().line())
        assertEquals(both.line(), both.undo().redo().line())
        assertEquals(listOf(-240..-180), both.move("gym", -400, -340).work("Read"), "\"gym\" moved away: the work is there again")
        assertEquals(listOf(-240..-180), both.remove("gym").work("Read"))
        // What was lived against a rule stays: no edit says anything of it.
        val lived = account(noReadAfterGym, "Read", "gym").done("gym", -300, -240).done("Read", -240, -180)
        assertEquals(listOf(-240..-180), lived.add("gym", -600, -540).work("Read"))
    }

    @Test
    fun what_the_rules_ask_for_because_of_an_edit_made_behind_the_chip_is_there_as_long_as_it_is() {
        val before = account("- \"gym\" → \"quiet\"\n- \"gym\" → \"shower\" on [r, r + 10min]", "gym", "shower", "Read").done("Read", -240, -180)
        val s = before.add("gym", -300, -240)
        assertEquals(listOf(-300..-240), s.laid("quiet"))
        assertEquals(listOf(-240..-230), s.laid("shower"))
        assertEquals(listOf(-230..-180), s.work("Read"), "\"shower\" and \"Read\" can't be there together")
        assertEquals(before.line(), s.undo().line())
        val moved = s.move("gym", -420, -360)
        assertEquals(listOf(-420..-360), moved.laid("quiet"))
        assertEquals(listOf(-360..-350), moved.laid("shower"))
        assertEquals(listOf(-240..-180), moved.work("Read"))
        val removed = s.remove("gym")
        assertEquals(emptyList(), removed.laid("quiet"))
        assertEquals(emptyList(), removed.laid("shower"))
        assertEquals(listOf(-240..-180), removed.work("Read"))
        assertEquals(s.line(), removed.undo().line())
        // One minute less of "gym": the rest of what it brings stays where it was.
        assertEquals(listOf(-299..-240), s.move("gym", -299, -240).laid("quiet"))
    }

    @Test
    fun a_block_across_the_chip_brings_behind_it_what_the_rules_ask_there() {
        val s = account("- \"gym\" → \"quiet\"", "gym").add("gym", -30, 60)
        assertEquals(listOf(-30..0), s.laid("quiet"), "ahead of the chip, the plan does it")
        assertEquals(emptyList(), account("- \"gym\" → \"quiet\"", "gym").add("gym", 30, 60).laid("quiet"))
    }

    @Test
    fun removing_what_a_rule_brought_makes_the_older_edit_that_brought_it_give_way() {
        val s = account("- \"gym\" → \"shower\" on [r, r + 10min]", "gym", "shower").add("gym", -300, -240)
        val without = SchedulerReducer.reduce(s, SchedulerIntent.RemoveTaskPanel(s.panels.first { SchedulerDomain.isRuleLaid(it) }.id))
        assertEquals(listOf(-240..-230), without.edits("no shower"))
        assertEquals(listOf(-300..-250), without.edits("gym"), "with no shower from -240 on, \"gym\" can end at -250 at the latest")
        assertEquals(listOf(-250..-240), without.laid("shower"))
        assertEquals(s.line(), without.undo().line())
    }

    @Test
    fun a_run_of_the_past_removed_takes_with_it_what_the_rules_put_there_for_it() {
        val s = account("- \"Read\" → \"quiet\"", "Read").done("Read", -240, -180)
        val laid = s.copy(panels = s.panels + SchedulerDomain.ruleLaidPanel(org.example.project.scheduler.domain.RestrictivePeriod(now - 240 * m, now - 180 * m, "quiet", "quiet"), SchedulerDomain.RULE_COMPANY_ID_PREFIX))
        val without = SchedulerReducer.reduce(laid, SchedulerIntent.RemoveRecordPeriod(s.id("Read"), now - 240 * m, now - 180 * m))
        assertEquals(emptyList(), without.work("Read"))
        assertEquals(emptyList(), without.laid("quiet"))
        assertEquals(laid.line(), without.undo().line())
        assertEquals(emptyList(), SchedulerReducer.reduce(laid, SchedulerIntent.RemovePastTasks(now)).laid("quiet"))
    }

    @Test
    fun what_the_rules_put_behind_the_chip_is_stored_and_is_no_edit_of_the_user() {
        val s = account("- \"gym\" → \"quiet\"\n- \"gym\" → \"shower\" on [r, r + 10min]", "gym", "shower").add("gym", -300, -240)
        assertEquals(s.line(), SchedulerStateCodec.decode(SchedulerStateCodec.encode(s))!!.line())
        for (p in s.panels.filter(SchedulerDomain::isRuleLaid)) assertTrue(!SchedulerDomain.isUserPlaced(p) && SchedulerDomain.isRegeneratedPanel(p), "$p")
        // What it leads to is no reason of its own to send anything: the edit is.
        val alone = s.copy(panels = s.panels.filterNot(SchedulerDomain::isRuleLaid))
        assertEquals(SchedulerStateCodec.syncFingerprint(alone), SchedulerStateCodec.syncFingerprint(s))
    }

    // ----- without any rule of the user's: a block over the work done --------------------------------

    @Test
    fun a_block_placed_over_the_work_of_another_task_takes_its_place() {
        val read = account("", "Read", "Music").done("Read", -240, -180)
        val both = read.add("Music", -210, -150)
        assertEquals(listOf(-240..-210), both.work("Read"), "two siblings can't overlap, and the edit wins over what is on the line")
        assertEquals(listOf(-210..-150), both.edits("Music"))
        assertEquals(read.line(), both.undo().line())
        assertEquals(both.line(), both.undo().redo().line())
        assertEquals(listOf(-240..-180), both.move("Music", 60, 120).work("Read"), "the block gone, nothing keeps the work out")
        assertEquals(listOf(-240..-180), both.remove("Music").work("Read"))
        assertEquals(listOf(-240..-200, -190..-180), read.add("Music", -200, -190).work("Read"))
        // Shift: the two share the width.
        assertEquals(listOf(-240..-180), read.add("Music", 60, 120).move("Music", -210, -150, share = true).work("Read"))
    }

    @Test
    fun a_block_over_the_work_of_its_own_task_says_it_once() {
        val s = account("", "Read").done("Read", -240, -180)
        val both = s.add("Read", -210, -150)
        assertEquals(listOf(-240..-210), both.work("Read"))
        assertEquals(listOf(-210..-150), both.edits("Read"))
        assertEquals(s.line(), both.undo().line())
    }

    @Test
    fun a_block_over_the_work_of_a_task_above_or_under_it_leaves_it() {
        val s = account("", "Trip/Pack", "Read").done("Pack", -240, -180)
        assertEquals(listOf(-240..-180), s.add("Trip", -240, -180).work("Pack"), "\"Trip\" needs one of its sub-tasks there")
        assertEquals(emptyList(), s.add("Read", -240, -180).work("Pack"))
    }

    @Test
    fun removing_a_task_somewhere_takes_away_the_work_of_what_needs_it() {
        val s = account("", "Trip/Pack", "Read").done("Pack", -240, -180).add("Trip", -240, -180)
        val without = s.remove("Trip")
        assertEquals(emptyList(), without.work("Pack"), "\"T needs one of its parents\": no \"Trip\" there, so no \"Pack\"")
        assertEquals(s.line(), without.undo().line())
    }

    @Test
    fun a_run_of_the_past_dragged_is_that_run() {
        val s = account("", "Read", "Music").done("Read", -240, -180)
        val pinned =
            SchedulerReducer.reduce(
                s,
                SchedulerIntent.PinRecordAsPanel(s.id("Read"), now - 240 * m, now - 180 * m, s.id("Read"), "Read", now - 230 * m, now - 170 * m, PanelPins(existence = true)),
            )
        assertEquals(listOf(-230..-170), pinned.edits("Read"))
        assertEquals(emptyList(), pinned.work("Read"))
        assertTrue(pinned.hiddenPanels.isEmpty(), "the run is moved, not covered: ${pinned.hiddenPanels}")
        assertEquals(s.line(), pinned.undo().line())
    }
}
